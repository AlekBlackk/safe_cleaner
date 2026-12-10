![SafeClean — хранилище Android](.github/assets/safeclean-banner.png)

<p align="center">
  <strong>Посмотрите, чем занята память, и освободите место после проверки файлов.</strong>
</p>
<p align="center">
  <a href="#скриншоты">Скриншоты</a> ·
  <a href="#возможности">Возможности</a> ·
  <a href="#безопасность">Безопасность</a> ·
  <a href="#сборка">Сборка</a> ·
  <a href="#структура">Структура</a>
</p>

## Скриншоты

| Обзор | Память | Результаты |
| :---: | :---: | :---: |
| <a href=".github/assets/screenshot-overview.png"><img src=".github/assets/screenshot-overview.png" width="240" alt="Обзор хранилища и кнопка сканирования"></a> | <a href=".github/assets/screenshot-storage.png"><img src=".github/assets/screenshot-storage.png" width="240" alt="Использование памяти по категориям"></a> | <a href=".github/assets/screenshot-results.png"><img src=".github/assets/screenshot-results.png" width="240" alt="Результаты сканирования и группы файлов"></a> |

Снимки сделаны в SafeClean на эмуляторе Android с тестовыми данными. Нажмите на снимок, чтобы увеличить.

## Возможности

| Что нужно сделать | Что показывает SafeClean |
|---|---|
| **Понять, куда ушло место** | Свободное и занятое пространство, категории и список доступных файлов. |
| **Найти лишние копии** | Точные дубликаты по размеру и SHA-256, а также визуально похожие фотографии для ручного сравнения. |
| **Проверить файлы перед очисткой** | Предпросмотр фотографий и кадров видео. Важные файлы можно исключить из рекомендаций. |
| **Освободить место** | Корзина для поддерживаемых файлов, восстановление, безвозвратное удаление и журнал операций. |
| **Следить за хранилищем** | Фоновые проверки и уведомления, если включить их в настройках. |

## Безопасность

> [!IMPORTANT]
> Анализ выполняется на устройстве. Сканирование только читает файлы. Перед очисткой SafeClean показывает выбранные объекты и запрашивает подтверждение. При очистке по рекомендации приложение повторно проверяет наличие сохраняемой копии дубликата.

Доступ к папкам и медиа определяется разрешениями Android. Полная ручная проверка общего хранилища может запросить отдельный доступ. Операции с корзиной зависят от источника и выданных разрешений. Для системной корзины медиа нужен **Android 11 или новее**.

## Сборка

| Для сборки | Для запуска |
|---|---|
| JDK 17 и Android SDK Platform 35 | Android 8.0 (API 26) или новее |

Укажите путь к SDK через `ANDROID_HOME` или откройте проект в Android Studio, чтобы она создала `local.properties`. Gradle Wrapper загрузит нужную версию Gradle при первом запуске.

**Windows**

```powershell
.\gradlew.bat :app:assembleDebug
```

**Linux и macOS**

```bash
bash gradlew :app:assembleDebug
```

Отладочный APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

<details>
<summary><strong>Тесты и Android Lint</strong></summary>

**Windows**

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:lintDebug
```

**Linux и macOS**

```bash
bash gradlew :core:test :app:testDebugUnitTest :app:lintDebug
```

Инструментальные тесты находятся в [`app/src/androidTest`](app/src/androidTest). Проверки с изменением файлов запускаются на отдельном эмуляторе с синтетическими данными.

</details>

## Структура

| Модуль | Назначение |
|---|---|
| [`app/`](app) | Android-приложение на Kotlin и Jetpack Compose с Material 3. Доступ к хранилищу, локальная база Room и фоновые задачи WorkManager. |
| [`core/`](core) | Модели Kotlin/JVM, правила анализа и проверка плана очистки. |
| [`gradle/`](gradle) | Каталог версий зависимостей и Gradle Wrapper. |
