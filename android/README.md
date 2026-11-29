# Приложение «Мединский курс» для Android

Обёртка над игрой: открывает https://sukrievmusa-hash.github.io/madinah-arabic-game/madinah_arabic_game.html
внутри приложения. Игра обновляется сама — новый APK нужен, только если меняется само приложение.

Что умеет: кнопка «назад» (выход из занятия, на главной — закрыть), сохранение файла прогресса
в «Загрузки», выбор файла для восстановления, полноэкранное видео, работа без интернета
после первого запуска (через service worker игры).

Сборка (нужны JDK 17+, Android SDK 34, Gradle 8.9+):

    export ANDROID_HOME=/путь/к/sdk
    export MK_KEYSTORE=/путь/medinskiy-kurs.jks MK_STORE_PASS=пароль
    gradle assembleRelease
    cp app/build/outputs/apk/release/app-release.apk ../app/medinskiy-kurs.apk

Ключ подписи (medinskiy-kurs.jks) в репозиторий НЕ кладётся. Обновление приложения можно
поставить поверх старого, только если оно подписано тем же ключом — храните его.
При изменениях поднимайте versionCode в app/build.gradle.
