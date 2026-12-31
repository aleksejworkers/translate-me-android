#!/usr/bin/env python3
"""Turns a Piper voice into the archive the app downloads. Not needed to build the app.

Usage: convert-voice.py VOICE_DIR ESPEAK_DATA_DIR OUT_DIR [SPEAKER STRESS_FILE GAIN]
SPEAKER is a name from a voice with several people. A voice that reads letters, not sounds, gets stress.bin
from build-stress.py instead of the espeak data. GAIN makes a quiet voice as loud as the others.
VOICE_DIR holds NAME.onnx, NAME.onnx.json and MODEL_CARD from huggingface.co/rhasspy/piper-voices.
Needs: pip install onnx onnxruntime
"""
import json
import pathlib
import shutil
import sys
import tarfile
import tempfile

import numpy as np
import onnx
from onnx import helper, numpy_helper
from onnxruntime.quantization import QuantType, quantize_dynamic

# What sherpa-onnx passes by default: noise, length, noise of the durations.
SHERPA_SCALES = (0.667, 1.0, 0.8)

STRESS_LICENSE = """stress.bin is a list of stressed vowels of Ukrainian words, made from Wiktionary by scripts/build-stress.py of
https://github.com/aleksejworkers/translate-me-android
Sources: the English Wiktionary (en.wiktionary.org), extracted by kaikki.org, and the Ukrainian Wiktionary
(uk.wiktionary.org), extracted by vacuum-in/accentuk-api. Authors: the contributors of Wiktionary.
Changes: only the position of the stress is kept, and unclear words are left out.
Licence of the sources and of stress.bin: CC BY-SA 4.0, https://creativecommons.org/licenses/by-sa/4.0/
"""


def prepend(graph, nodes, constants):
    graph.initializer.extend(numpy_helper.from_array(np.asarray(v), k) for k, v in constants.items())
    old = list(graph.node)
    del graph.node[:]
    graph.node.extend(nodes + old)


def rename_uses(graph, name, new):
    for node in graph.node:
        node.input[:] = [new if i == name else i for i in node.input]


def set_defaults(graph, inference):
    """The voice has its own best settings; sherpa-onnx knows only one set for all."""
    wanted = (inference["noise_scale"], inference["length_scale"], inference["noise_w"])
    rename_uses(graph, "scales", "app_scales")
    factor = np.array([w / s for w, s in zip(wanted, SHERPA_SCALES)], np.float32)
    prepend(graph, [helper.make_node("Mul", ["scales", "app_factor"], ["app_scales"])], {"app_factor": factor})


def keep_speaker(graph, speaker_id):
    """The app always asks for speaker 0, so the chosen one becomes a part of the model."""
    graph.initializer.append(numpy_helper.from_array(np.array([speaker_id], np.int64), "sid"))
    graph.input.remove(next(i for i in graph.input if i.name == "sid"))


def louder(graph, gain):
    out = graph.output[0].name
    for node in graph.node:
        node.output[:] = ["app_quiet" if o == out else o for o in node.output]
    graph.initializer.extend(numpy_helper.from_array(np.float32(v), k) for k, v in {"app_gain": gain, "app_min": -1, "app_max": 1}.items())
    graph.node.extend([helper.make_node("Mul", ["app_quiet", "app_gain"], ["app_loud"]), helper.make_node("Clip", ["app_loud", "app_min", "app_max"], [out])])


def merge_clusters(graph, config):
    """New voices know a diphthong as one sound, sherpa-onnx 1.13 sends two: [a, pad, b, pad] -> [ab, pad]."""
    ids = config["phoneme_id_map"]
    clusters = [(ids[a][0], ids[b][0], ids[a + b][0]) for a, b in config.get("vowel_clusters", []) if a + b in ids]
    if not clusters:
        return
    rename_uses(graph, "input", "app_input")
    rename_uses(graph, "input_lengths", "app_lengths")
    n = helper.make_node
    constants = {
        "app_flat": np.array([-1], np.int64), "app_zero": np.array([0], np.int64), "app_one": np.array([1], np.int64),
        "app_two": np.array([2], np.int64), "app_end": np.array([2**62], np.int64), "app_m1": np.array([-1], np.int64),
        "app_m2": np.array([-2], np.int64), "app_pad": np.zeros(2, np.int64), "app_f1": np.zeros(1, bool), "app_f2": np.zeros(2, bool),
    }
    nodes = [
        n("Reshape", ["input", "app_flat"], ["app_x"]),
        n("Slice", ["app_x", "app_two", "app_end"], ["app_tail"]),
        n("Concat", ["app_tail", "app_pad"], ["app_next"], axis=0),
    ]
    out, hits = "app_x", None
    for k, (a, b, merged) in enumerate(clusters):
        constants |= {f"app_a{k}": np.int64(a), f"app_b{k}": np.int64(b), f"app_c{k}": np.int64(merged)}
        nodes += [
            n("Equal", ["app_x", f"app_a{k}"], [f"app_ea{k}"]),
            n("Equal", ["app_next", f"app_b{k}"], [f"app_eb{k}"]),
            n("And", [f"app_ea{k}", f"app_eb{k}"], [f"app_hit{k}"]),
            n("Where", [f"app_hit{k}", f"app_c{k}", out], [f"app_out{k}"]),
        ]
        out = f"app_out{k}"
        if hits is None:
            hits = f"app_hit{k}"
        else:
            nodes.append(n("Or", [hits, f"app_hit{k}"], [f"app_any{k}"]))
            hits = f"app_any{k}"
    nodes += [
        n("Slice", [hits, "app_zero", "app_m1"], ["app_h1"]),
        n("Slice", [hits, "app_zero", "app_m2"], ["app_h2"]),
        n("Concat", ["app_f1", "app_h1"], ["app_d1"], axis=0),
        n("Concat", ["app_f2", "app_h2"], ["app_d2"], axis=0),
        n("Or", ["app_d1", "app_d2"], ["app_drop"]),
        n("Not", ["app_drop"], ["app_keep"]),
        n("Compress", [out, "app_keep"], ["app_merged"], axis=0),
        n("Unsqueeze", ["app_merged", "app_zero"], ["app_input"]),
        n("Shape", ["app_merged"], ["app_lengths"]),
    ]
    prepend(graph, nodes, constants)


def main():
    voice_dir, espeak, out_dir = map(pathlib.Path, sys.argv[1:4])
    source = next(voice_dir.glob("*.onnx"))
    config = json.loads((voice_dir / f"{source.name}.json").read_text(encoding="utf-8"))
    speaker = sys.argv[4] if len(sys.argv) > 4 else None
    letters = config["phoneme_type"] == "text"
    top = f"vits-piper-{source.stem}{'-' + speaker if speaker else ''}-int8"
    with tempfile.TemporaryDirectory() as temp:
        work = pathlib.Path(temp) / top
        work.mkdir()
        model = onnx.load(source)
        if speaker:
            keep_speaker(model.graph, config["speaker_id_map"][speaker])
        if len(sys.argv) > 6:
            louder(model.graph, float(sys.argv[6]))
        merge_clusters(model.graph, config)
        set_defaults(model.graph, config["inference"])
        meta = {
            "model_type": "vits", "comment": "piper", "language": config["language"]["name_english"], "voice": config["espeak"]["voice"],
            "version": 1, "has_espeak": int(not letters), "has_g2pw": 0, "n_speakers": 1 if speaker else config["num_speakers"], "sample_rate": config["audio"]["sample_rate"],
        }
        if letters:
            meta |= {"frontend": "characters", "add_blank": 1, "use_eos_bos": 1, "blank_id": 0, "bos_id": 1, "eos_id": 2}
        helper.set_model_props(model, {k: str(v) for k, v in meta.items()})
        onnx.checker.check_model(model)
        full = pathlib.Path(temp) / "full.onnx"
        onnx.save(model, full)
        quantize_dynamic(full, work / source.name, weight_type=QuantType.QUInt8)
        # sherpa-onnx exits on tokens longer than one character.
        tokens = [f"{s} {i[0]}\n" for s, i in config["phoneme_id_map"].items() if len(s) == 1 and s != "\n"]
        (work / "tokens.txt").write_text("".join(tokens), encoding="utf-8")
        shutil.copy(voice_dir / f"{source.name}.json", work)
        card = (voice_dir / "MODEL_CARD").read_text(encoding="utf-8").rstrip()
        (work / "MODEL_CARD").write_text(
            card + "\n\n## Changes\n\nConverted for sherpa-onnx and quantized to int8 by scripts/convert-voice.py of"
            " https://github.com/aleksejworkers/translate-me-android\n", encoding="utf-8")
        if letters:
            shutil.copy(sys.argv[5], work / "stress.bin")
            (work / "STRESS_LICENSE").write_text(STRESS_LICENSE, encoding="utf-8")
        else:
            shutil.copytree(espeak, work / "espeak-ng-data")
        out_dir.mkdir(parents=True, exist_ok=True)

        def clean(entry):
            entry.uid = entry.gid = entry.mtime = 0
            entry.uname = entry.gname = ""
            entry.mode = 0o755 if entry.isdir() else 0o644
            return entry

        with tarfile.open(out_dir / f"{top}.tar.bz2", "w:bz2") as tar:
            tar.add(work, top, filter=clean)


main()
