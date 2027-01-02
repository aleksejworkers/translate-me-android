# Translate-me

**English** | [Русский](README.ru.md) | [Українська](README.uk.md)

An Android app that helps two people without a common language talk to each other, face to face or in a Telegram call. Speech recognition, translation and the voice all run on the phone. No root, no cloud translation API, no paid SIP gateway.

The use case that started it: a Russian speaker has to call an English-speaking client, a clinic or a landlord. The other person answers in ordinary Telegram and installs nothing.

It translates phrase by phrase: you speak, the app translates, the other side hears a synthesized voice. It is not simultaneous interpreting.

> **Early stage.** The offline translator works on a real phone, and a real 7-minute conversation over Telegram went well. The delay has not been measured in full. The first release is [0.1.0](https://github.com/aleksejworkers/translate-me-android/releases/tag/v0.1.0); every pair in it includes Russian.

## How it works

```
microphone or call → tinyasr (speech to text) → Bergamot (translation) → Piper (voice) → speaker or call
```

- **[tinyasr](https://github.com/dkaraush/tinyasr)**: a new, compact speech recognition engine written in Rust. Its models are [published under Telegram's Hugging Face account](https://huggingface.co/TelegramMessenger/TinyASR). One 33 MB file covers Russian, English and Ukrainian.
- **[Bergamot](https://github.com/niedev/bergamot-translator)** with Mozilla's models: the technology behind offline translation in Firefox. Between Russian and Ukrainian it runs a direct model from the University of Helsinki, [OPUS-MT](https://huggingface.co/Helsinki-NLP/opus-mt-tc-big-zle-zle).
- **[Piper](https://github.com/k2-fsa/sherpa-onnx)** voices, run by sherpa-onnx.
- **[TDLib](https://github.com/tdlib/td)** and **[NTgCalls](https://github.com/pytgcalls/ntgcalls)**: signing in to Telegram and the sound of the call.

The models are downloaded once and only for the chosen pair: from 120 MB (Ukrainian and English) to 245 MB (Russian and Ukrainian), 131 MB for Russian and English. Every file is checked against a SHA-256 built into the app. After that, translation works offline; a call itself needs the internet, of course.

## Status

**Works, confirmed on a phone** (moto g75 5G, Android 16)
- Russian ↔ English translation of speech and typed text, with spoken output
- Outgoing Telegram calls: real conversations translated both ways, Russian ↔ English, the longest one 7 minutes. Not tried yet: other phones
- A call goes on while the app is in the background: phrases were translated with the app minimized
- A Telegram call with Ukrainian: phrases are translated both ways, the voice starts about 1–2 s after the phrase
- Hryvnias and dollars are translated correctly into English and from Ukrainian into Russian
- Choosing your own language: a translation and a call with Ukrainian as the owner's language and Russian on the other side. Other new pairs are not tried yet
- The new look of the app, in the dark theme
- German, Polish and Ukrainian load and speak on the phone; how good the translation is has not been checked with native speakers

**Implemented, not yet confirmed on a phone or in real use**

| Feature | What has been checked so far |
|---|---|
| Calls that go on with the screen off; the Speak and Hang up buttons in the notification | The service, its buttons and its shutdown under Robolectric (simulated Android 15) |
| Quality of German and Polish, translated through English | Real models under QEMU; synthetic speech: 6 of 8 test phrases recognized correctly in each language |
| Pairs without Russian (not in 0.1.0) | Unit tests, the screen under Robolectric, phrases on a computer for some of the pairs |
| The menu in Ukrainian, German and Polish | The screen under Robolectric; not proofread by native speakers |
| Leaving out the echo of the app's own voice when the other phone is nearby | Unit tests, a simulated room: about 8 of 10 echoes found, no mistake in 600 samples of other speech |
| Spoken times and numbers turned into digits before translation | Unit tests, real models under QEMU |

**Experiment**
- Ordinary cellular calls through [Shizuku](https://github.com/RikkaApps/Shizuku-API) (ADB shell rights, no root). There is only a probe that measures whether the phone allows it. It has never been run in a real call.

**Not there yet:** incoming calls, automatic language detection in a conversation, conversation history, iOS.

### Measurements and known problems

- On the phone above, translating a phrase from Russian to English took 57–175 ms and recognition about 0.5 s. A voice takes about 3 s to load the first time.
- Of 26 everyday Russian phrases, 21 were translated well into English and 5 were not. For example, "перенести запись" (move the appointment) became "move the recording". The app can translate a phrase back, so you can see what the other person will understand.
- Going through English loses meaning: the Polish "wolny termin" (a free slot) came out in Russian as "a free date", in the romantic sense. Ukrainian had the same problem, so now Russian and Ukrainian are translated directly. Pairs without Russian and English also go through English: the German "Die Wohnung ist noch frei" (still available) became "free of charge" in Ukrainian.
- The recognizer often gets the hour wrong in times spoken as words ("quarter to five"). The app marks such phrases.
- In the first call the engines were loading during the conversation, which added pauses of up to 3 s. They now load while the phone rings; this has not been tried in a real call yet.
- For German or Polish four translation models are loaded at once: about 400 MB of memory, 510 MB at the peak, measured under QEMU.

These are small samples made by hand, not a benchmark.

## Privacy

- Speech, text and translations are not sent to any translation service. The app has no analytics and no server of its own.
- Conversations are kept in memory only. The app log holds timings and errors, never what was said.
- In a call, sound goes through Telegram as in any Telegram call.
- Telegram calls need your own `api_id` from [my.telegram.org](https://my.telegram.org). It is stored only on the phone. Telegram [watches accounts that use unofficial clients](https://core.telegram.org/api/obtaining_api_id), so keep that in mind before signing in.

This project is not affiliated with Telegram.

## Repository

```
app/src/main/java/app/translateme/
  engine/        engine interfaces and their wrappers
  pipeline/      the conversation, end of a phrase, times and numbers, translation and the choice of models for a pair
  telegram/      sign-in, contacts and calls
  call/          the Shizuku probe
  audio/         microphone and speaker
  models/        model list, download and verification
  ui/            Compose screens
  log/           log file without any speech
app/src/main/assets/models.json   addresses, sizes and SHA-256 of the models
app/src/test/                     unit tests
native/asr/      Rust: JNI over tinyasr
native/mt/       C++: JNI over Bergamot and a command-line check
native/patches/  two patches that halve the memory of Bergamot
scripts/         pinned versions, sources, native builds
docs/            design documents (in Russian)
LOG.md           development log, failures included (in Russian)
```

## Build and test

You need Linux x86-64, JDK 21, `ANDROID_HOME` pointing to an Android SDK, and network access. CI does the same on Ubuntu 24.04.

**Unit tests only.** No NDK, Rust or phone needed:

```bash
sdkmanager "platforms;android-37.0"
scripts/fetch-native.sh
./gradlew testDebugUnitTest
```

**The whole app.** You also need Rust, CMake, Ninja, gperf, Perl and a C++ compiler:

```bash
sdkmanager "ndk;28.2.13676358"
rustup target add aarch64-linux-android
scripts/build-native.sh       # recognition and translation
scripts/build-telegram.sh     # TDLib, only for the Call tab
./gradlew lintDebug assembleRelease
adb install app/build/outputs/apk/release/app-release.apk
```

On a GitHub runner the native part takes about 45 minutes the first time and is cached afterwards. The phone must be 64-bit ARM with Android 9 or newer.

**On the phone:** open the app, download the models, then choose Menu → Checks → Check. The app speaks a phrase to itself, recognizes, translates and voices it, and shows the time of every step.

## Roadmap

1. Test Telegram calls with more people and phones, measure the delay and fix what comes up.
2. Shorten the pause between a phrase and its translation in calls, and test long calls in the background.
3. Have native speakers check German, Polish and Ukrainian; add ready translations for common phrases the models get wrong.
4. Check the new language pairs on a phone and release 0.2.0; translate the main documents into English.

The full plan is in [docs/ROADMAP.md](docs/ROADMAP.md) (in Russian).

## Contributing

Ideas, bug reports and pull requests are welcome. Especially useful now: tests on other phones, native German, Polish and Ukrainian speakers, and examples of bad translations. Please remove personal data from logs and examples.

Before sending a pull request, run `./gradlew testDebugUnitTest lintDebug`. Cloud APIs, analytics, closed SDKs and models with non-commercial or unknown licences are not accepted.

## Author

Made by **AP build studio**, maintained by [@aleksejworkers](https://github.com/aleksejworkers). The best way to get in touch is a GitHub issue. The code is written with [Claude Code](https://claude.com/claude-code), directed and tested on the phone by the author.

## License

[GPL-3.0-or-later](LICENSE). It is required by espeak-ng inside the voice engine and by the pinned version of tinyasr. All components are listed in [docs/STACK.md](docs/STACK.md), models and their licences in [docs/MODELS.md](docs/MODELS.md). The app shows all licence texts under About.
