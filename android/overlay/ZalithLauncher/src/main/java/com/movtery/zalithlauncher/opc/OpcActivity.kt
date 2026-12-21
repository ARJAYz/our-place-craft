/*
 * Our Place Craft for Android (fork of Zalith Launcher 2, GPL-3.0).
 * Start screen: access code -> install / update "Our Place Craft: Adventure" -> play.
 * Installation is handed to the stock Zalith modpack importer (MultiMC archive),
 * updates are applied in place to the installed version folder.
 */
package com.movtery.zalithlauncher.opc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.movtery.zalithlauncher.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.game.path.getVersionsHome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class OpcActivity : ComponentActivity() {

    private var code by mutableStateOf("")
    private var status by mutableStateOf("")
    private var error by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var progress by mutableFloatStateOf(-1f)
    private var installedVersion by mutableStateOf("")
    private var latestVersion by mutableStateOf("")

    private val prefs by lazy { getSharedPreferences("opc", Context.MODE_PRIVATE) }

    private fun versionDir(): File = File(getVersionsHome(), OpcPack.VERSION_NAME)
    private fun isInstalled(): Boolean = File(versionDir(), "${OpcPack.VERSION_NAME}.json").isFile

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        code = prefs.getString("code", "") ?: ""
        installedVersion = if (isInstalled()) prefs.getString("packVersion", "") ?: "" else ""
        lifecycleScope.launch {
            latestVersion = withContext(Dispatchers.IO) { OpcPack.latestPackVersion() }
        }
        setContent { OpcTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        if (!busy) installedVersion = if (isInstalled()) prefs.getString("packVersion", "") ?: "" else ""
    }

    private fun openLauncher() {
        val i = Intent().apply {
            component = ComponentName(packageName, "com.movtery.zalithlauncher.ui.activities.SplashActivity")
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        startActivity(i)
    }

    private fun installOrUpdate() {
        val c = code.trim()
        if (c.isEmpty()) {
            error = "Введите код доступа"
            return
        }
        error = ""
        busy = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            try {
                val work = File(getExternalFilesDir(null) ?: filesDir, "opc")
                withContext(Dispatchers.IO) {
                    work.mkdirs()
                    status = "Проверка кода доступа…"
                    progress = -1f
                    val servers = OpcPack.openServers(c)
                    prefs.edit().putString("code", c).apply()
                    val address = OpcPack.adventureAddress(servers)
                    val packZip = File(work, "pack.zip")
                    val cb = OpcPack.Progress { stage, done, total ->
                        status = stage
                        progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f
                    }
                    OpcPack.downloadPack(c, packZip, cb)
                    val version = OpcPack.latestPackVersion()
                    if (isInstalled()) {
                        OpcPack.updateInto(packZip, versionDir(), cb)
                        packZip.delete()
                        prefs.edit().putString("packVersion", version).apply()
                        status = "Сборка обновлена"
                    } else {
                        val mmc = File(work, "our-place-craft-mmc.zip")
                        OpcPack.buildMmcZip(packZip, mmc, address, cb)
                        packZip.delete()
                        prefs.edit().putString("packVersion", version).apply()
                        status = "Установка Minecraft и NeoForge…"
                        withContext(Dispatchers.Main) { startImport(mmc) }
                    }
                    installedVersion = version
                }
            } catch (e: OpcPack.BadCodeException) {
                error = "Неверный код доступа"
                status = ""
            } catch (e: Exception) {
                error = e.message ?: e.toString()
                status = ""
            } finally {
                busy = false
                progress = -1f
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    /** Hands the MultiMC archive to the stock Zalith importer (installs MC 1.21.1 + NeoForge). */
    private fun startImport(zip: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", zip)
        val i = Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(packageName, "com.movtery.activity.ImportModpackActivity")
            setDataAndType(uri, "application/zip")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(i)
    }

    @Composable
    private fun Screen() {
        val gold = Color(0xFFF2B33D)
        Box(Modifier.fillMaxSize().background(Color(0xFF151A3A))) {
            Image(
                painter = painterResource(R.drawable.opc_bg),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.horizontalGradient(listOf(Color(0xCC0E1230), Color(0x880E1230), Color(0x330E1230))))
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("OUR PLACE CRAFT", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text("ADVENTURE", color = gold, fontSize = 34.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(6.dp))
                Text("Minecraft 1.21.1 · NeoForge ${OpcPack.NEOFORGE_VERSION}", color = Color(0xFFCFD3F5), fontSize = 13.sp)
                Spacer(Modifier.height(20.dp))

                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text("Код доступа") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    val info = when {
                        installedVersion.isNotEmpty() && latestVersion.isNotEmpty() && installedVersion != latestVersion ->
                            "Установлена версия $installedVersion, доступна $latestVersion"
                        installedVersion.isNotEmpty() -> "Сборка установлена ($installedVersion)"
                        isInstalled() -> "Сборка установлена"
                        else -> "Сборка ещё не установлена. Нужно около 3 ГБ свободного места."
                    }
                    Text(info, color = Color(0xFFE6E8FF), fontSize = 14.sp)
                    if (status.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(status, color = Color.White, fontSize = 14.sp)
                    }
                    if (busy) {
                        Spacer(Modifier.height(6.dp))
                        if (progress >= 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (error.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = Color(0xFFFF8A80), fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { installOrUpdate() },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color(0xFF2A1A05)),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (isInstalled()) "Обновить сборку" else "Установить сборку", fontWeight = FontWeight.Bold) }
                        Button(
                            onClick = { openLauncher() },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3FA34D)),
                            modifier = Modifier.weight(1f)
                        ) { Text("Играть", fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { openLauncher() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Настройки лаунчера, аккаунт и версии", color = Color.White)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Перед первой игрой войдите в лаунчере под своим ником (офлайн-аккаунт) " +
                                "и выберите версию «${OpcPack.VERSION_NAME}». Игра сама подключится к серверу.",
                        color = Color(0xFFB9BDE0), fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun OpcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFF2B33D),
            onPrimary = Color(0xFF2A1A05),
            surface = Color(0xFF1C2147),
            onSurface = Color.White,
        ),
        content = content
    )
}
