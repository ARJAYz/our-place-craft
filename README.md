# Our Place Craft для Android

Лаунчер «Our Place Craft» для Android. Основан на [Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2) (GPL-3.0): ветка содержит только наши изменения (`android/overlay`, `android/apply.sh`), а GitHub Actions накладывает их на исходники Zalith (коммит указан в `.github/workflows/android.yml`) и собирает APK.

Что добавлено:
- стартовый экран Our Place Craft: код доступа, установка и обновление сборки «Our Place Craft: Adventure» (Minecraft 1.21.1 + NeoForge 21.1.264), дополнения к сборке (pack-extra), автоподключение к серверу;
- своё название, иконка и идентификатор приложения (`com.ourplacecraft.launcher`), чтобы ставиться рядом с оригинальным Zalith.

Готовый APK: релиз `android` в этом репозитории. Лицензия: GPL-3.0 (см. LICENSE).
