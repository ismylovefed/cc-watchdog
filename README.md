# CC Watchdog

Локальное Android-приложение: бортовой монитор и честная диагностика VW Passat CC 2013 (1.8 TSI CDAB Stage 1, DSG DQ200) через адаптер VIECAR на Teyes CC3 2K. Офлайн, без аккаунтов и облака.

Требования — [docs/TZ.md](docs/TZ.md). Ход работ — [PROGRESS.md](PROGRESS.md).

## Сборка APK (Windows)

Нужны JDK 17 и Android SDK (platform 35, build-tools 35.0.0). Путь к SDK — в `local.properties` (`sdk.dir=...`).

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.
Скриншоты экранов (Robolectric, без устройства): `app/build/screenshots/`.

## Установка на Teyes CC3 2K

1. Скопировать `app-debug.apk` на флешку, открыть файловым менеджером магнитолы, разрешить установку из неизвестных источников.
2. Или по ADB: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
3. После запуска: «Связь» → «Выдать разрешения».

## Что реально проверено

| Функция | Статус |
|---|---|
| Сборка debug APK, unit-тесты, lint | проверено (локально) |
| Запуск на Teyes CC3 2K | **не проверено** |
| Подключение к VIECAR | **не реализовано** (этап 1) |
| OBD-II, ошибки, логи, VAG, кодирование, DSG | не реализовано |

## Известные ограничения

- Версия Android на Teyes неизвестна → minSdk 24, поддержаны разрешения Bluetooth до и после Android 12.
- Транспорт VIECAR (Bluetooth Classic/SPP или BLE) не определён.
- Экраны кроме «Связь» — заглушки с честными состояниями «нет данных».

## Открытые вопросы (ТЗ §19)

1. Точная модель VIECAR (корпус/упаковка).
2. Транспорт адаптера (SPP/BLE).
3. Версия Android на Teyes (Настройки → Об устройстве).
4. Доступность VAG-протоколов через VIECAR.
5. Набор блоков Passat, доступных через адаптер.
6. Доступные параметры DSG.
7. Каталог кодировок — только подтверждённые функции.

## Сбор диагностического журнала

Появится на этапе 1 (экспорт журнала обмена с экрана «Связь»).
