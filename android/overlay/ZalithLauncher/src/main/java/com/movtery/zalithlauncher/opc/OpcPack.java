/*
 * Our Place Craft for Android (fork of Zalith Launcher 2, GPL-3.0).
 * Downloads the encrypted "Our Place Craft: Adventure" pack, decrypts it with the
 * player's access code (same format as the PC launcher, packcrypt "OPCP1"),
 * applies pack-extra and turns it into a MultiMC-style archive that the stock
 * Zalith modpack importer can install (Minecraft 1.21.1 + NeoForge 21.1.264).
 */
package com.movtery.zalithlauncher.opc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public final class OpcPack {
    private OpcPack() {}

    public static final String MC_VERSION = "1.21.1";
    public static final String NEOFORGE_VERSION = "21.1.264";
    public static final String VERSION_NAME = "Our Place Craft Adventure";

    static String packBase = "https://github.com/ARJAYz/our-place-craft/releases/latest/download/";
    static String extraBase = "https://raw.githubusercontent.com/ARJAYz/our-place-craft/launcher/";

    /** Progress callback: stage text, done bytes, total bytes (total <= 0 = unknown). */
    public interface Progress {
        void update(String stage, long done, long total);
    }

    public static final class BadCodeException extends IOException {
        public BadCodeException() { super("Неверный код доступа"); }
    }

    // ---------------------------------------------------------------- crypto

    private static final byte[] MAGIC = "OPCP1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int CHUNK = 1 << 20;
    private static final int ITERS = 200000;

    private static SecretKeySpec deriveKey(String code, byte[] salt) throws GeneralSecurityException {
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] key = f.generateSecret(new PBEKeySpec(code.toCharArray(), salt, ITERS, 256)).getEncoded();
        return new SecretKeySpec(key, "AES");
    }

    private static byte[] nonce(long i) {
        byte[] n = new byte[12];
        for (int k = 0; k < 8; k++) n[4 + k] = (byte) (i >>> (56 - 8 * k));
        return n;
    }

    private static byte[] open(SecretKeySpec key, long idx, byte[] ct, int len, byte aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce(idx)));
            c.updateAAD(new byte[]{aad});
            return c.doFinal(ct, 0, len);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** Decrypts an OPCP1 stream (same as packcrypt.Decrypt in the PC launcher). */
    public static void decrypt(InputStream src, OutputStream dst, String code, Progress p, long total)
            throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(src, 1 << 16));
        byte[] hdr = new byte[MAGIC.length + 16];
        try {
            in.readFully(hdr);
        } catch (EOFException e) {
            throw new IOException("Файл сборки повреждён");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (hdr[i] != MAGIC[i]) throw new IOException("Файл сборки повреждён");
        }
        byte[] salt = new byte[16];
        System.arraycopy(hdr, MAGIC.length, salt, 0, 16);
        SecretKeySpec key;
        try {
            key = deriveKey(code, salt);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        byte[] buf = new byte[CHUNK + 64];
        long idx = 0, done = hdr.length;
        while (true) {
            int sz;
            try {
                sz = in.readInt();
            } catch (EOFException e) {
                throw new IOException("Файл сборки скачан не полностью");
            }
            if (sz < 16 || sz > buf.length) throw new IOException("Файл сборки повреждён");
            in.readFully(buf, 0, sz);
            boolean last = false;
            byte[] pt = open(key, idx, buf, sz, (byte) 0);
            if (pt == null) {
                pt = open(key, idx, buf, sz, (byte) 1);
                last = true;
            }
            if (pt == null) {
                if (idx == 0) throw new BadCodeException();
                throw new IOException("Файл сборки повреждён");
            }
            dst.write(pt);
            done += 4 + sz;
            if (p != null) p.update("Расшифровка сборки", done, total);
            if (last) return;
            idx++;
        }
    }

    // ---------------------------------------------------------------- servers

    public static final class Server {
        public final String id, name, address;
        Server(String id, String name, String address) {
            this.id = id; this.name = name; this.address = address;
        }
    }

    /** Opens the sealed server list with the access code. Throws BadCodeException on a wrong code. */
    public static List<Server> openServers(String code) throws IOException {
        byte[] raw = Base64.getDecoder().decode(OpcSealed.SERVERS);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        decrypt(new java.io.ByteArrayInputStream(raw), out, code.trim(), null, 0);
        List<Server> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(out.toString("UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new Server(o.optString("id"), o.optString("name"), o.optString("address")));
            }
        } catch (org.json.JSONException e) {
            throw new IOException("Список серверов повреждён");
        }
        return list;
    }

    public static String adventureAddress(List<Server> servers) {
        for (Server s : servers) if ("adventure".equals(s.id)) return s.address;
        return "";
    }

    // ---------------------------------------------------------------- network

    private static HttpURLConnection get(String url) throws IOException {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "OurPlaceCraft-Android");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Сервер вернул перенаправление без адреса");
                url = new URL(new URL(url), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("Ошибка загрузки (" + code + "): " + url);
            }
            return c;
        }
        throw new IOException("Слишком много перенаправлений");
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection c = get(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out, null, null, 0);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** Version string of the latest published pack, or "" when offline. */
    public static String latestPackVersion() {
        try {
            return new JSONObject(getText(packBase + "pack.json")).optString("version");
        } catch (Exception e) {
            return "";
        }
    }

    private static void copy(InputStream in, OutputStream out, MessageDigest md, Progress p, long total)
            throws IOException {
        byte[] b = new byte[1 << 16];
        long done = 0;
        int n;
        while ((n = in.read(b)) > 0) {
            out.write(b, 0, n);
            if (md != null) md.update(b, 0, n);
            done += n;
            if (p != null) p.update("Загрузка", done, total);
        }
    }

    /** Downloads pack.bin and decrypts it into packZip. */
    public static void downloadPack(String code, File packZip, Progress p) throws IOException {
        File tmp = new File(packZip.getPath() + ".part");
        HttpURLConnection c = get(packBase + "pack.bin");
        long total = c.getContentLengthLong();
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
            decrypt(in, out, code.trim(), (s, d, t) -> {
                if (p != null) p.update("Загрузка сборки", d, total);
            }, total);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            c.disconnect();
        }
        packZip.delete();
        if (!tmp.renameTo(packZip)) throw new IOException("Не удалось сохранить сборку");
    }

    // ---------------------------------------------------------------- pack-extra

    static final class Extra {
        final List<String[]> files = new ArrayList<>(); // path, file, sha1, size
        final List<String> remove = new ArrayList<>();
        String version = "";
    }

    static Extra fetchExtra() throws IOException {
        Extra x = new Extra();
        try {
            JSONObject o = new JSONObject(getText(extraBase + "pack-extra.json"));
            x.version = o.optString("version");
            JSONArray f = o.optJSONArray("files");
            if (f != null) for (int i = 0; i < f.length(); i++) {
                JSONObject e = f.getJSONObject(i);
                x.files.add(new String[]{e.optString("path"), e.optString("file"),
                        e.optString("sha1").toLowerCase(Locale.ROOT), String.valueOf(e.optLong("size"))});
            }
            JSONArray r = o.optJSONArray("remove");
            if (r != null) for (int i = 0; i < r.length(); i++) x.remove.add(r.getString(i));
        } catch (org.json.JSONException e) {
            throw new IOException("pack-extra.json повреждён");
        }
        return x;
    }

    private static String sha1(File f) {
        if (!f.isFile()) return "";
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            return hex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    /** mods/ glob match (only '*' and '?'), case-insensitive, like path.Match in the PC launcher. */
    static boolean globMatch(String glob, String name) {
        String g = glob.toLowerCase(Locale.ROOT), s = name.toLowerCase(Locale.ROOT);
        StringBuilder re = new StringBuilder();
        for (char ch : g.toCharArray()) {
            if (ch == '*') re.append("[^/]*");
            else if (ch == '?') re.append("[^/]");
            else re.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
        }
        return s.matches(re.toString());
    }

    static boolean safeRel(String rel) {
        if (rel == null || rel.isEmpty() || rel.startsWith("/") || rel.contains("\\")) return false;
        for (String part : rel.split("/")) if (part.equals("..") || part.isEmpty()) return false;
        return true;
    }

    static boolean removedByExtra(Extra x, String rel) {
        if (!rel.startsWith("mods/") || rel.indexOf('/', 5) >= 0) return false;
        for (String g : x.remove) {
            if (!g.startsWith("mods/") || g.indexOf('/', 5) >= 0) continue;
            if (globMatch(g, rel)) return true;
        }
        return false;
    }

    /** Applies pack-extra to a game folder: removes mods by glob, downloads changed files. */
    public static int applyExtra(File game, Extra x, Progress p) throws IOException {
        File mods = new File(game, "mods");
        File[] list = mods.listFiles();
        if (list != null) for (File f : list) {
            if (f.isFile() && removedByExtra(x, "mods/" + f.getName())) f.delete();
        }
        long total = 0, done = 0;
        for (String[] f : x.files) total += Long.parseLong(f[3]);
        int written = 0;
        for (String[] f : x.files) {
            String rel = f[0], file = f[1], want = f[2];
            if (!safeRel(rel) || file.isEmpty() || file.contains("/") || file.contains("\\")) continue;
            File target = new File(game, rel);
            if (!want.equals(sha1(target))) {
                File tmp = new File(target.getPath() + ".part");
                target.getParentFile().mkdirs();
                HttpURLConnection c = get(extraBase + "pack-extra/" + file);
                String got;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    MessageDigest md = MessageDigest.getInstance("SHA-1");
                    copy(in, out, md, null, 0);
                    got = hex(md.digest());
                } catch (GeneralSecurityException e) {
                    throw new IOException(e);
                } finally {
                    c.disconnect();
                }
                if (!got.equals(want)) {
                    tmp.delete();
                    throw new IOException("Дополнение " + file + " скачалось с ошибкой. Подождите пару минут и повторите.");
                }
                target.delete();
                if (!tmp.renameTo(target)) throw new IOException("Не удалось записать " + rel);
                written++;
            }
            done += Long.parseLong(f[3]);
            if (p != null) p.update("Дополнения к сборке", done, total);
        }
        return written;
    }

    // ---------------------------------------------------------------- install / update

    private static final String MANIFEST = ".opc-pack-files.txt";

    private static String entryName(String n) {
        n = n.replace('\\', '/');
        while (n.startsWith("./")) n = n.substring(2);
        return n;
    }

    /**
     * Builds a MultiMC-format archive (mmc-pack.json + instance.cfg + .minecraft/...)
     * from the decrypted pack and pack-extra, ready for the Zalith modpack importer.
     */
    public static void buildMmcZip(File packZip, File outZip, String serverAddress, Progress p)
            throws IOException {
        File work = new File(outZip.getParentFile(), "opc-build");
        deleteTree(work);
        File mc = new File(work, ".minecraft");
        mc.mkdirs();
        Set<String> files = extractPack(packZip, mc, p);
        Extra x = fetchExtra();
        applyExtra(mc, x, p);
        for (String[] f : x.files) if (safeRel(f[0])) files.add(f[0]);
        writeManifest(mc, files);

        String mmcPack = "{\"formatVersion\":1,\"components\":["
                + "{\"uid\":\"net.minecraft\",\"version\":\"" + MC_VERSION + "\",\"important\":true},"
                + "{\"uid\":\"net.neoforged\",\"version\":\"" + NEOFORGE_VERSION + "\"}]}";
        StringBuilder cfg = new StringBuilder();
        cfg.append("InstanceType=OneSix\n");
        cfg.append("name=").append(VERSION_NAME).append('\n');
        cfg.append("IntendedVersion=").append(MC_VERSION).append('\n');
        if (serverAddress != null && !serverAddress.isEmpty()) {
            cfg.append("JoinServerOnLaunch=true\n");
            cfg.append("JoinServerOnLaunchAddress=").append(serverAddress).append('\n');
        }
        try (FileOutputStream o = new FileOutputStream(new File(work, "mmc-pack.json"))) {
            o.write(mmcPack.getBytes(StandardCharsets.UTF_8));
        }
        try (FileOutputStream o = new FileOutputStream(new File(work, "instance.cfg"))) {
            o.write(cfg.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (p != null) p.update("Подготовка установки", 0, 0);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(outZip))) {
            z.setLevel(0);
            zipTree(z, work, "");
        }
        deleteTree(work);
    }

    /** Updates an already installed pack in place (gameDir = the version's isolated folder). */
    public static void updateInto(File packZip, File gameDir, Progress p) throws IOException {
        Set<String> old = readManifest(gameDir);
        Set<String> now = extractPack(packZip, gameDir, p);
        Extra x = fetchExtra();
        for (String[] f : x.files) if (safeRel(f[0])) now.add(f[0]);
        for (String rel : old) {
            // remove pack files that are no longer part of the pack (mods only, never configs/saves)
            if (rel.startsWith("mods/") && !now.contains(rel) && safeRel(rel)) new File(gameDir, rel).delete();
        }
        applyExtra(gameDir, x, p);
        writeManifest(gameDir, now);
    }

    private static Set<String> extractPack(File packZip, File dest, Progress p) throws IOException {
        Set<String> files = new HashSet<>();
        try (ZipFile zip = new ZipFile(packZip)) {
            long total = 0, done = 0;
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                total += Math.max(0, e.nextElement().getSize());
            }
            byte[] b = new byte[1 << 16];
            for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry en = e.nextElement();
                String rel = entryName(en.getName());
                if (en.isDirectory() || !safeRel(rel)) continue;
                File out = new File(dest, rel);
                out.getParentFile().mkdirs();
                try (InputStream in = zip.getInputStream(en); OutputStream o = new FileOutputStream(out)) {
                    int n;
                    while ((n = in.read(b)) > 0) o.write(b, 0, n);
                }
                files.add(rel);
                done += Math.max(0, en.getSize());
                if (p != null) p.update("Распаковка сборки", done, total);
            }
        }
        return files;
    }

    private static void writeManifest(File game, Set<String> files) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String f : files) sb.append(f).append('\n');
        try (FileOutputStream o = new FileOutputStream(new File(game, MANIFEST))) {
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Set<String> readManifest(File game) {
        Set<String> s = new HashSet<>();
        File f = new File(game, MANIFEST);
        if (!f.isFile()) return s;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out, null, null, 0);
            for (String l : out.toString("UTF-8").split("\n")) if (!l.trim().isEmpty()) s.add(l.trim());
        } catch (IOException ignored) {
        }
        return s;
    }

    private static void zipTree(ZipOutputStream z, File dir, String prefix) throws IOException {
        File[] list = dir.listFiles();
        if (list == null) return;
        byte[] b = new byte[1 << 16];
        for (File f : list) {
            String name = prefix + f.getName();
            if (f.isDirectory()) {
                zipTree(z, f, name + "/");
                continue;
            }
            z.putNextEntry(new ZipEntry(name));
            try (InputStream in = new FileInputStream(f)) {
                int n;
                while ((n = in.read(b)) > 0) z.write(b, 0, n);
            }
            z.closeEntry();
        }
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteTree(c);
        f.delete();
    }
}
