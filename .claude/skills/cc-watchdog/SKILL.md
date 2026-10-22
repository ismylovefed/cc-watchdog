---
name: cc-watchdog
description: Работа над Android-приложением CC Watchdog (бортовой монитор/диагностика VW Passat CC 2013, 1.8 TSI CDAB, DSG DQ200, Teyes CC3 2K, адаптер VIECAR). Использовать при любой задаче в C:\Watchdog — продолжение этапов, OBD/ELM, Bluetooth, UI, Room, экспорт, VAG.
---

# CC Watchdog — правила работы

## Старт любой сессии
1. Прочитать `PROGRESS.md` (корень репо) — там текущий этап, последний шаг и следующий шаг.
2. ТЗ: `docs/TZ.md` (читать нужный раздел, не целиком). План этапов — раздел 18.
3. Продолжать с «Следующий шаг» из `PROGRESS.md`.

## Режим
- Экономия токенов: коротко, без лишних рассуждений и пересказов.
- Не уверен — спросить пользователя, не придумывать.
- После каждого завершённого блока — дописать запись в `PROGRESS.md` (что сделано, проверки, что дальше) и коммит.

## Среда (Windows)
- JDK 17: `C:\Users\Izmaylov\dev\jdk-17.0.20.1+1` (JAVA_HOME в User env).
- Android SDK: `%LOCALAPPDATA%\Android\Sdk` (platform 35, build-tools 35.0.0, platform-tools).
- Сборка: `./gradlew.bat assembleDebug testDebugUnitTest lintDebug` из корня.
- APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Стек и архитектура
Kotlin, Compose + Material 3, Coroutines/Flow, Room, DataStore, штатный Android Bluetooth. Без сетевых/облачных/аналитических библиотек.
Пакеты `com.ccwatchdog.*`: `presentation`, `domain`, `data`, `obd.transport`, `obd.elm`, `obd.protocol`, `vag`, `vehicle`, `logging`.

## Жёсткие правила безопасности (из ТЗ)
- Не выдумывать PID, адреса блоков, кодировки, адаптации. Нет данных → интерфейс/заглушка + статус `UNVERIFIED`.
- Статусы: `SUPPORTED`, `UNVERIFIED`, `UNSUPPORTED`, `ERROR`; после обрыва записи — `UNKNOWN_AFTER_WRITE`.
- Все команды — через одну очередь, с тайм-аутом, ограниченными повторами, отменой.
- Нет ответа ≠ 0 ≠ «не поддерживается». Устаревшие значения помечать.
- Запись/стирание DTC — только с явным подтверждением, отчётом до и перечитыванием после. Никаких записей при первичном подключении.
- Запрещено: security access, ABS/ESP/airbag/иммобилайзер/руль/тормоза, базовые установки DSG в v1.
- Не заявлять поддержку VIECAR/функции без проверки на реальном Teyes.

## Мост Telegram (логи из машины) — основной канал
- Бот @watchdogccbot; пишет и получает только владелец (id в `.secrets/tg_owner_id.txt`, ключ — `.secrets/tg_token.txt`, оба вне git).
- `python -I tools/tg_bridge.py watch` в фоне (run_in_background) — без токенов, будит при новом сообщении; затем разбор `logs/inbox/`, ответ `send --file`/`send --text`, APK — `doc PATH подпись --name x.apk`, и снова `watch`.
- ВК-мост (`tools/vk_bridge.py`) больше не используется: ВК не пропускает APK. Ключи в чат не выводить.

## UI
Русский, ландшафт основной, тёмная тема, крупные зоны нажатия (≥56dp), адаптивно: Teyes 2K (горизонталь), планшет, телефон (портрет). Для дизайна — скилл `impeccable`.
