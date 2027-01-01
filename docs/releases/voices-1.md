Voices and one translation model for the app, not an app. Translate-me downloads them by itself.

Piper voices from [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices) (commit `8d2c956a41f53fda9e69322732b123196795ab29`), converted for sherpa-onnx and quantized to int8 with [`scripts/convert-voice.py`](https://github.com/aleksejworkers/translate-me-android/blob/main/scripts/convert-voice.py). These are the retrained versions that do not descend from the research-only Lessac recordings.

| Voice | Own recordings | Base voice |
|---|---|---|
| `ru_RU-denis` | CC0, [OHF-Voice](https://github.com/OHF-Voice/voice-datasets) | [rdh](https://github.com/r-dh/dutch-vl-tts), CC0 |
| `de_DE-thorsten` | CC0, [Thorsten-Voice](https://github.com/thorstenMueller/Thorsten-Voice) | rdh, CC0 |
| `pl_PL-gosia` | CC0, OHF-Voice | reader 92, Cori Samuel, of [Hi-Fi TTS](https://www.openslr.org/109/), CC BY 4.0 |
| `uk_UA-ukrainian_tts`, speaker Tetiana | CC0, OHF-Voice | none, trained from scratch |
| `uk_UA-lada`, used only by early builds | Apache-2.0, [LADA](https://github.com/egorsmkv/ukrainian-tts-datasets/tree/main/lada) | the same reader 92, CC BY 4.0 |

Every archive keeps its `MODEL_CARD`. The folder `espeak-ng-data` belongs to [espeak-ng](https://github.com/espeak-ng/espeak-ng), GPL-3.0-or-later.

The voice Tetiana comes with `stress.bin`, a list of stressed vowels made from the English and the Ukrainian Wiktionary with [`scripts/build-stress.py`](https://github.com/aleksejworkers/translate-me-android/blob/main/scripts/build-stress.py). The list is under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), its authors are the contributors of Wiktionary.

**Translation between Russian and Ukrainian:** `mt-ru-uk-model.bin.gz` and `mt-ru-uk-vocab.spm.gz` are [opus-mt-tc-big-zle-zle](https://huggingface.co/Helsinki-NLP/opus-mt-tc-big-zle-zle) (commit `232f0333f53361753a59630d34c74120095fdf72`) by the Language Technology Research Group at the University of Helsinki, [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0). Changed with [`scripts/convert-mt.py`](https://github.com/aleksejworkers/translate-me-android/blob/main/scripts/convert-mt.py): int8 weights, one vocabulary for both sides.
