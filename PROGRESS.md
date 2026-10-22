# PROGRESS — CC Watchdog

Журнал шагов. Новая запись — сверху. Формат: дата, этап, что сделано, проверки, следующий шаг.

## Текущее состояние
- Этап 0 — **готов** (каркас, UI без адаптера, сборка зелёная).
- Следующий шаг: **Этап 1** — транспорт Bluetooth Classic/SPP (+ BLE-разведка), выбор сопряжённого устройства, очередь команд, ELM-парсер с тестами, журнал обмена и его экспорт (SAF), fake transport.
- Ждём от пользователя: версия Android на Teyes, модель VIECAR, тест APK на магнитоле.

## Журнал

### 2026-10-22 — Этап 0: каркас
- Gradle: AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, compileSdk/targetSdk 35, minSdk 24. Wrapper 8.11.1.
- Пакеты `com.ccwatchdog`: domain (SupportStatus, интерфейсы репозиториев), obd.transport (ObdTransport, BluetoothPermissions), obd.elm (AdapterProtocol), vehicle (VehicleDiagnosticProtocol), presentation (тема, компоненты, 8 экранов).
- UI: тёмная «ночная приборная панель», IBM Plex Sans/Condensed (кириллица), rail на широких экранах, нижняя панель + «Ещё» на телефоне. Экран «Связь» реально читает Bluetooth/разрешения.
- Дизайн-контекст: PRODUCT.md, DESIGN.md.
- Проверки: `./gradlew assembleDebug testDebugUnitTest lintDebug` — OK. Скриншоты Robolectric (Teyes 833×500dp, планшет, телефон) просмотрены.
- Не проверено: запуск на реальном Teyes.

### 2026-10-22 — Этап 0: среда
- Установлены JDK 17 (Temurin) `C:\Users\Izmaylov\dev\jdk-17.0.20.1+1`, Gradle 8.11.1, Android SDK `%LOCALAPPDATA%\Android\Sdk`.
- Создан скилл `.claude/skills/cc-watchdog`, ТЗ скопировано в `docs/TZ.md`, git init.
