# Стек проекта

Всё, из чего собрано приложение. Почему выбрано именно это — в [TECH_ANALYSIS.md](TECH_ANALYSIS.md), файлы моделей и их ссылки — в [MODELS.md](MODELS.md).

При смене версии или добавлении библиотеки обновляем этот файл. Точные версии задают `scripts/versions.env`, `app/build.gradle.kts` и `build.gradle.kts`.

## Коротко

```
речь → tinyasr (текст) → Bergamot (перевод) → Piper (голос)
```

Три языка программирования: **Kotlin** — приложение, **Rust** — распознавание, **C++** — перевод. Распознавание, перевод и озвучка работают на телефоне без интернета.

## Движки

| Что делает | Чем | Версия | Язык | Лицензия |
|---|---|---|---|---|
| Речь в текст | [tinyasr](https://github.com/dkaraush/tinyasr) | коммит `39021c5` | Rust | GPL-3.0+ |
| Перевод | [Bergamot](https://github.com/niedev/bergamot-translator) на основе Marian | коммит `2389f47`, два наших патча для памяти в `native/patches` | C++ | MPL-2.0, Marian — MIT |
| Текст в голос | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), голоса Piper, внутри espeak-ng и ONNX Runtime | 1.13.8 | C++ | Apache-2.0, espeak-ng — GPL-3.0+ |

Обёртки для Android наши: `native/asr` (Rust, `jni` 0.21) и `native/mt` (C++).

## Модели

| Задача | Модель | Загрузка |
|---|---|---|
| Распознавание RU, EN, UK | `en-ru-uk` из tinyasr | 33,4 МБ |
| Определение языка | `tinylid` из tinyasr. Пока только в разделе «Проверки»: в разговоре язык выбирает кнопка | 3,9 МБ |
| Поиск начала и конца речи | Silero VAD | 1,9 МБ |
| Перевод EN→RU и RU→EN | Mozilla, base-memory | 49,2 МБ |
| Голос RU | Piper `denis`, обучен без `lessac` | 21,3 МБ |
| Голос EN | Piper `kristin` | 20,9 МБ |

Всего около 130 МБ, скачиваются один раз. Для других пар — свой набор, от 120 до 245 МБ. Украинский с английским переводят модели Mozilla (39,7 МБ), с русским — прямая модель OPUS-MT `zle-zle` (Apache-2.0), см. [MODELS.md](MODELS.md).

## Звонки

| Что делает | Чем | Версия | Лицензия | Состояние |
|---|---|---|---|---|
| Вход, контакты и вызов в Telegram | [TDLib](https://github.com/tdlib/td) | 1.8.73, коммит `61f2c63` | BSL-1.0 | проба |
| Шифрование внутри TDLib | OpenSSL | 3.5.10 | Apache-2.0 | проба |
| Звук звонка Telegram | [NTgCalls](https://github.com/pytgcalls/ntgcalls), внутри WebRTC | 4.0.0-rc04 | LGPL-3.0 | проба |
| Обычный звонок | [Shizuku API](https://github.com/RikkaApps/Shizuku-API) | 13.1.5 | MIT | проба отложена |

## Приложение

| Что | Чем | Версия |
|---|---|---|
| Язык | Kotlin | 2.2.21 |
| Интерфейс | Jetpack Compose, Material 3 | BOM 2025.12.00 |
| Шрифт | Geologica (OFL 1.1), три начертания с Google Fonts, лежит в приложении | v5 |
| Экран и состояние | AndroidX Activity, Lifecycle | 1.12.0, 2.10.0 |
| Фоновая работа | Kotlin Coroutines | 1.10.2 |
| Распаковка моделей | Apache Commons Compress | 1.28.0 |
| Хранение ключа Telegram и выбранного языка | SharedPreferences, закрытая память приложения | из Android |
| Тесты | JUnit, coroutines-test, org.json | 4.13.2, 1.10.2, 20250517 |

История разговоров не сохраняется. DataStore и Room стоят в планах, в приложении их пока нет.

## Требования к телефону

64-битный процессор (`arm64-v8a`), Android 9 или новее. `minSdk` 28, `targetSdk` 36, `compileSdk` 37 (его требует NTgCalls).

## Сборка

| Что | Чем | Версия |
|---|---|---|
| Сборка приложения | Gradle, Android Gradle Plugin | 8.14.9, 8.13.2 |
| Java | JDK 21 в GitHub, код под Java 17 | |
| Сборка C++ и Rust | Android NDK, CMake, Ninja, Cargo | NDK 28.2.13676358 |
| Проверка каждого изменения | GitHub Actions | Ubuntu 24.04 |
| Тексты лицензий в приложении | `scripts/collect-notices.sh`, запускать после смены библиотек | |
| Подготовка голосов | `scripts/convert-voice.py`, Python с onnx и onnxruntime | |
| Подпись APK | один общий ключ у владельца | [SIGNING.md](SIGNING.md) |

## Чего в проекте нет

Облачных API, аналитики, рекламы, Google ML Kit и других закрытых SDK.

## Лицензия

Всё приложение — GPL-3.0-or-later, этого требуют tinyasr и espeak-ng.
