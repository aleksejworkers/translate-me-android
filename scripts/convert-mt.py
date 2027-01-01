#!/usr/bin/env python3
"""Turns a translation model of OPUS-MT into the files the app downloads. Not needed to build the app.

Usage: convert-mt.py MODEL_DIR OUT_DIR
MODEL_DIR holds config.json, vocab.json, source.spm, target.spm and pytorch_model.bin from
huggingface.co/Helsinki-NLP/opus-mt-tc-big-zle-zle. OUT_DIR gets model.bin.gz and vocab.spm.gz for Bergamot:
int8 weights, and one vocabulary for both sides instead of two, which saves memory.
Needs: pip install numpy sentencepiece protobuf
"""
import gzip
import json
import pathlib
import pickle
import struct
import sys
import zipfile

import numpy as np
from sentencepiece import sentencepiece_model_pb2

FLOAT32, INTGEMM8, INT8 = 0x404, 0x4101, 0x101  # marian::Type
LANGUAGES = (">>ukr<<", ">>rus<<")
DTYPES = {"FloatStorage": np.float32, "HalfStorage": np.float16, "LongStorage": np.int64}
USER_DEFINED, UNUSED = 4, 5  # sentencepiece piece types

OPTIONS = """bert-train-type-embeddings: true
bert-type-vocab-size: 2
dec-cell: ssru
dec-cell-base-depth: 2
dec-cell-high-depth: 1
dec-depth: {decoder_layers}
dim-emb: {d_model}
dim-rnn: 1024
dim-vocabs:
  - {vocabulary}
  - {vocabulary}
enc-cell: gru
enc-cell-depth: 1
enc-depth: {encoder_layers}
enc-type: bidirectional
factors-combine: sum
factors-dim-emb: 0
input-types: []
layer-normalization: false
lemma-dependency: ""
lemma-dim-emb: 0
output-omit-bias: false
right-left: false
skip: false
tied-embeddings: false
tied-embeddings-all: true
tied-embeddings-src: false
transformer-aan-activation: swish
transformer-aan-depth: 2
transformer-aan-nogate: false
transformer-decoder-autoreg: self-attention
transformer-decoder-dim-ffn: 0
transformer-decoder-ffn-depth: 0
transformer-dim-aan: 2048
transformer-dim-ffn: {encoder_ffn_dim}
transformer-ffn-activation: {activation_function}
transformer-ffn-depth: 2
transformer-guided-alignment-layer: last
transformer-heads: {encoder_attention_heads}
transformer-no-affine: false
transformer-no-bias: false
transformer-no-projection: false
transformer-pool: false
transformer-postprocess: dan
transformer-postprocess-emb: d
transformer-postprocess-top: ""
transformer-preprocess: ""
transformer-rnn-projection: false
transformer-tied-layers: []
transformer-train-position-embeddings: false
type: transformer
ulr: false
ulr-dim-emb: 0
ulr-trainable-transformation: false
version: v1.12.0
"""


class Unpickler(pickle.Unpickler):
    """Reads a torch checkpoint without torch and allows nothing but tensors."""

    def find_class(self, module, name):
        if module == "torch" and name in DTYPES:
            return name
        if (module, name) == ("torch._utils", "_rebuild_tensor_v2"):
            return lambda storage, offset, size, stride, *_: (storage, offset, size, stride)
        if (module, name) == ("collections", "OrderedDict"):
            return dict
        raise pickle.UnpicklingError(f"{module}.{name}")

    def persistent_load(self, pid):
        return pid[1], pid[2]


def load_weights(path):
    weights = {}
    with zipfile.ZipFile(path) as archive:
        index = next(n for n in archive.namelist() if n.endswith("/data.pkl"))
        for name, ((kind, key), offset, size, stride) in Unpickler(archive.open(index)).load().items():
            data = np.frombuffer(archive.read(index.replace("data.pkl", f"data/{key}")), DTYPES[kind])[offset:]
            weights[name] = np.lib.stride_tricks.as_strided(data, size, [s * data.itemsize for s in stride])
    return weights


def read_pieces(path):
    pieces = sentencepiece_model_pb2.ModelProto()
    pieces.ParseFromString(path.read_bytes())
    return pieces


def shared_vocabulary(source, target, ids):
    """The source pieces, then the language tokens, then the pieces that only the output may have."""
    for token in LANGUAGES:
        source.pieces.add(piece="▁" + token, score=0, type=USER_DEFINED)
        ids["▁" + token] = ids[token]
    known = {p.piece for p in source.pieces}
    for p in target.pieces:
        if p.piece in ids and p.piece not in known:
            source.pieces.add(piece=p.piece, score=p.score, type=UNUSED)
    while len(source.pieces) % 8:  # the engine works on blocks of 8
        source.pieces.add(piece=f"▁unused{len(source.pieces)}", score=-100, type=UNUSED)
    return source


def padded(data):
    return data + b"\0" * (-len(data) % 256)


class Writer:
    """The binary format of Marian: headers, names, shapes, then the data."""

    def __init__(self):
        self.items = []

    def floats(self, name, values):
        values = np.asarray(values, np.float32).reshape(1, -1)
        self.items.append((name, FLOAT32, values.shape, padded(values.tobytes())))

    def int8(self, name, values, shape):
        scale = 127 / np.abs(values).max()
        data = np.rint(values * scale).clip(-127, 127).astype(np.int8).tobytes()
        self.items.append((name, INTGEMM8, shape, padded(data + struct.pack("<f", scale))))

    def text(self, name, value):
        data = value.encode() + b"\0"
        self.items.append((name, INT8, (len(data),), data))

    def result(self):
        head = struct.pack("<QQ", 1, len(self.items))
        head += b"".join(struct.pack("<4Q", len(n) + 1, t, len(s), len(d)) for n, t, s, d in self.items)
        head += b"".join(n.encode() + b"\0" for n, *_ in self.items)
        head += b"".join(struct.pack(f"<{len(s)}i", *s) for _, _, s, _ in self.items)
        gap = 256 - (len(head) + 8) % 256
        return head + struct.pack("<Q", gap) + b"\0" * gap + b"".join(d for *_, d in self.items)


def convert(source_dir):
    config = json.loads((source_dir / "config.json").read_text())
    ids = json.loads((source_dir / "vocab.json").read_text())
    weights = {k: v.astype(np.float32) for k, v in load_weights(source_dir / "pytorch_model.bin").items()}
    target = read_pieces(source_dir / "target.spm")
    vocabulary = shared_vocabulary(read_pieces(source_dir / "source.spm"), target, ids)
    writable = {p.piece for p in target.pieces}
    out = Writer()

    embeddings = weights["model.shared.weight"]
    rows = [ids.get(p.piece) for p in vocabulary.pieces]
    table = np.stack([embeddings[ids["<unk>"] if row is None else row] for row in rows])
    out.int8("Wemb", table, table.shape)
    bias = weights["final_logits_bias"][0]
    out.floats("decoder_ff_logit_out_b", [
        bias[row] if row is not None and p.piece in writable else -1e4 for row, p in zip(rows, vocabulary.pieces)
    ])

    def linear(name, number, key):
        weight = weights[key + ".weight"]  # the file wants the matrix transposed, as torch keeps it
        out.int8(f"{name}_W{number}", weight, weight.T.shape)
        out.floats(f"{name}_b{number}", weights[key + ".bias"])

    def norm(name, key):
        out.floats(name + "_ln_scale", weights[key + ".weight"])
        out.floats(name + "_ln_bias", weights[key + ".bias"])

    for side in ("encoder", "decoder"):
        for i in range(config[side + "_layers"]):
            key, name = f"model.{side}.layers.{i}", f"{side}_l{i + 1}"
            for theirs, ours in (("self_attn", "self"), ("encoder_attn", "context"))[: 1 if side == "encoder" else 2]:
                for part in "qkv":
                    linear(f"{name}_{ours}", part, f"{key}.{theirs}.{part}_proj")
                linear(f"{name}_{ours}", "o", f"{key}.{theirs}.out_proj")
                norm(f"{name}_{ours}_Wo", f"{key}.{theirs}_layer_norm")
            linear(name + "_ffn", "1", key + ".fc1")
            linear(name + "_ffn", "2", key + ".fc2")
            norm(name + "_ffn_ffn", key + ".final_layer_norm")

    out.text("special:model.yml", OPTIONS.format(vocabulary=len(rows), **config))
    return out.result(), vocabulary.SerializeToString()


def main():
    source_dir, out_dir = map(pathlib.Path, sys.argv[1:])
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, data in zip(("model.bin", "vocab.spm"), convert(source_dir)):
        (out_dir / f"{name}.gz").write_bytes(gzip.compress(data, mtime=0))


if __name__ == "__main__":
    main()
