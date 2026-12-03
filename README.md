# SafeClean

Локальный Android-менеджер хранилища. Описание продукта и критерии приёмки находятся в [ТЗ](docs/ТЗ.md), текущий статус — в [журнале разработки](docs/ПРОГРЕСС.md).

## Устройство проекта

| Каталог | Ответственность |
|---|---|
| `core/src/main/kotlin/ru/safeclean/core` | Kotlin/JVM. Модель объектов и рекомендаций, классификация, защита копий и проверка плана очистки. |
| `core/src/test` | Быстрые тесты правил на синтетических объектах. |
| `app/src/main/kotlin/ru/safeclean/app` | Точка входа Android и сборка зависимостей. |
| `app/src/main/kotlin/ru/safeclean/storage` | SAF, MediaStore, статистика, чтение содержимого и выполнение разрешённых системой операций. |
| `app/src/main/kotlin/ru/safeclean/persistence` | Room, история операций, исключения и версия локальных правил. |
| `app/src/main/kotlin/ru/safeclean/background` | Планирование проверок и системные уведомления. |
| `app/src/main/kotlin/ru/safeclean/ui` | В `theme` — семантические токены, в `components` — общие элементы, в `screens` — экраны и их состояние. |
| `app/src/main/res` | Локализованные строки, ресурсы приложения и иконки. |
| `app/src/androidTest` | Интеграционные тесты провайдеров, Room и сценариев Compose. |
| `docs/superpowers/plans` | Планы реализации и проверок. |

Зависимость направлена от `app` к `core`. Типы Android, включая `Uri`, остаются в адаптерах. UI получает результаты через ViewModel. Физическое изменение файлов выполняется только через исполнитель подтверждённых операций. [Архитектура](docs/ARCHITECTURE.md) · [Защита файлов](docs/SECURITY.md) · [Дизайн](docs/DESIGN.md)

## Сборка и проверка

Требуются JDK 17 и Android SDK Platform 35. Укажите путь к SDK через `ANDROID_HOME` или локальный файл `local.properties`. Gradle Wrapper загрузит закреплённую версию Gradle.

```powershell
.\gradlew.bat :core:test :app:lintDebug :app:assembleDebug
```

Отладочный APK появится в `app/build/outputs/apk/debug/app-debug.apk`. Минимальная версия устройства — Android 8.0. Системная корзина доступна с Android 11 при поддерживаемом медиаисточнике и выданных разрешениях. Сценарии изменения файлов используют отдельный виртуальный телефон. [Тестовый набор](docs/qa/fixture.md)
