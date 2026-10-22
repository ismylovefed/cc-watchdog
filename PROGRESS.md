# PROGRESS — CC Watchdog

Журнал шагов. Новая запись — сверху. Формат: дата, этап, что сделано, проверки, следующий шаг.

## Текущее состояние
- Этап 1 — **ГОТОВ, подтверждён на Teyes + VIECAR (BLE FFF0/FFF1/FFF2)**. Осталось: проверить исправленный экспорт.
- Следующий шаг: **Этап 2** — обнаружение поддерживаемых PID (0100/0120/0140…), чтение 3–5 параметров, приборная панель, статус устаревания, профили опроса; определить, какие блоки отвечают на 0100 (ATH1).
- Факты о VIECAR: BLE, ELM327 v1.5 клон, CAN 11/500 (протокол 6), на ATZ мусорный байт 0xFF. Подробно — README.
- Отложено: foreground-сервис для удержания связи в фоне; автопереподключение.
- Ждём от пользователя: версия Android на Teyes, модель VIECAR, журнал подключения.

## Журнал

### 2026-10-22 — Этап 1c: подтверждение на машине, исправление экспорта
- На Teyes: BLE-подключение к Viecar, GATT FFF0 (notify FFF1, write FFF2), ATZ…ATDPN OK, ATRV 11.9V (двигатель заглушен), 0100 → два ответа (41 00 BE 1F A8 13; 41 00 98 18 80 01), протокол AUTO ISO 15765-4 CAN 11/500 (A6).
- Баг: «Экспорт» ронял приложение (вероятно, нет DocumentsUI для SAF). Заменено на «В Загрузки» (MediaStore) и «Отправить…» (FileProvider), все вызовы startActivity защищены.
- Добавлен CrashRecorder: текст сбоя сохраняется и показывается в журнале после перезапуска.
- Проверки: assembleDebug, testDebugUnitTest (52), lintDebug — OK.

### 2026-10-22 — Этап 1b: BLE для VIECAR
- Тест пользователя: VIECAR не виден в списке сопряжённых; Torque видит его через «BLE SCAN» → адаптер BLE.
- Журнал ELM327 Identifier: ELM327 v1.5, ISO 15765-4 CAN 11/500, ATRV 14.4V, на ATZ байт 0xFF.
- Добавлено: GattSelector (+тесты), BleGattTransport (connectGatt, повтор при 133, CCCD, запись по 20 байт), BleScanner, поиск BLE и запоминание адаптера на экране «Связь».
- Парсер: отбрасывает не-ASCII мусор. Тест с реальными ответами VIECAR.
- Проверки: assembleDebug, testDebugUnitTest (51), lintDebug — OK. На устройстве не проверено.

### 2026-10-22 — Этап 1: подключение адаптера
- `obd/elm`: ElmResponseParser (echo, CR/LF, NUL/управляющие символы, SEARCHING, NO DATA, ?, ошибки шины), ElmChannel (одна очередь, тайм-аут, повторы только при тайм-ауте, отмена, отброс запоздавших данных, Disconnected), ElmAdapterProtocol (безопасная инициализация, документирована в коде).
- `obd/transport`: BluetoothSppTransport (secure → insecure RFCOMM), BondedDevices (тип Classic/BLE/Dual).
- `obd/AdapterSession` в `WatchdogApp`: состояние чек-листа, наблюдение за разрывом, переподключение, отказ BLE-only.
- `logging/ExchangeLog`: кольцевой буфер, маскировка MAC, экспорт TXT через SAF.
- UI «Связь»: список сопряжённых, Подключить/Отключить/Переподключить, живой чек-лист, журнал; метка состояния в шапке и на Главной.
- Тесты (fake transport): нормальное подключение, ошибка сокета, молчание, неверные данные, частичный ответ, NO_ECU, разрыв во время чтения/инициализации/после READY, переподключение, только безопасные команды. Всего 44, все проходят.
- Проверки: `./gradlew assembleDebug testDebugUnitTest lintDebug` — OK.
- Не проверено: реальный VIECAR на Teyes.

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
