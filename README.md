# Echo для ПК

Простой музыкальный плеер для Windows: поиск треков на YouTube, очередь, избранное, плейлисты и «Моя волна». Без рекламы и аккаунтов. Версия для Android живёт в отдельном репозитории [echo-player](https://github.com/PrlChupa/echo-player).

## Что умеет

- Поиск: сначала YouTube Music, а если он недоступен в регионе — обычный YouTube. Клик по треку играет его, а остальная выдача становится очередью.
- Плеер внизу окна: пауза, следующий/предыдущий, перемотка.
- «Моя волна» (первая вкладка): бесконечный поток похожих треков от избранного и того, что ты дослушиваешь. Догружается сама, когда в очереди остаётся 3 трека. Пропущенное в первые 30 секунд больше не предлагается.
- Избранное: сердце в плеере или «В избранное» в меню трека (⋯ или правый клик).
- Плейлисты: вкладка «Моё» → «Новый плейлист», треки добавляются из меню трека или кнопкой «+» в плеере. Внутри плейлиста — слушать, перемешать, переименовать, удалить, убрать трек.

Библиотека хранится в `%APPDATA%\Echo\library.json`.

## Как устроено

- Kotlin + Compose for Desktop, звук — VLC через [vlcj](https://github.com/caprica/vlcj).
- Поиск и ссылки на аудио — библиотека [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).

```
shared/src/main/kotlin/dev/echo/player/data/
    YouTube.kt — поиск, подборки, ссылки на аудио; Library.kt — избранное, история, плейлисты;
    Wave.kt — «Моя волна»; OkHttpDownloader.kt
desktop/src/main/kotlin/dev/echo/desktop/
    Main.kt — окно; App.kt — вкладки и диалоги; Player.kt — плеер на VLC;
    WaveScreen.kt, SearchScreen.kt, MineScreen.kt, PlayerBar.kt, TrackRow.kt, Dialogs.kt, Theme.kt
```

## Запуск

Нужны JDK 21 и VLC 3 (64-bit):

```powershell
winget install VideoLAN.VLC
```

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
.\gradlew.bat :desktop:run
```

Установщик для Windows (`.msi`): `.\gradlew.bat :desktop:packageMsi`, файл появится в `desktop/build/compose/binaries/main/msi/`.

## Тесты

```powershell
.\gradlew.bat :shared:test :desktop:test
```

Прокликивают окно (избранное, плейлисты, волна), играют живой трек без звука и проверяют поиск на живом YouTube.
