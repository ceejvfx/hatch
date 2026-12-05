#!/usr/bin/env python3
"""Builds the desktop-test ZIP: mixed STORED / DEFLATED files,
a few MB total, one file clearly larger than the others.
Also keeps the original files so the result can be compared byte for byte.
"""
import os
import random
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ORIG = os.path.join(HERE, "originals")
ZIP_PATH = os.path.join(HERE, "test.zip")

random.seed(20261205)

files = [
    # (name inside zip, size, zip method)
    ("notes.txt", 2_500, zipfile.ZIP_DEFLATED),
    ("data/stored_blob.bin", 700_000, zipfile.ZIP_STORED),
    ("data/medium.bin", 500_000, zipfile.ZIP_DEFLATED),
    ("empty.txt", 0, zipfile.ZIP_DEFLATED),
    ("big_file.bin", 3_000_000, zipfile.ZIP_DEFLATED),
    ("readme_small.txt", 900, zipfile.ZIP_STORED),
]

os.makedirs(ORIG, exist_ok=True)

def content_for(size, kind):
    if size == 0:
        return b""
    if kind == "text":
        words = ("space extract test file for checking bytes "
                 "the quick brown fox jumps over the lazy dog ")
        text = (words * (size // len(words) + 1))[:size]
        return text.encode()
    # binary: a repeating pattern block + a random block, so DEFLATE
    # has something to compress but the data is not trivial.
    pattern = bytes(range(256)) * 64
    rand = random.randbytes(65536)
    out = bytearray()
    while len(out) < size:
        out += pattern if (len(out) // 65536) % 2 == 0 else rand
    return bytes(out[:size])

with zipfile.ZipFile(ZIP_PATH, "w") as z:
    # explicit directory entry too
    z.writestr("data/", "")
    for name, size, method in files:
        kind = "text" if name.endswith(".txt") else "bin"
        data = content_for(size, kind)
        orig_path = os.path.join(ORIG, name)
        os.makedirs(os.path.dirname(orig_path), exist_ok=True)
        with open(orig_path, "wb") as f:
            f.write(data)
        z.writestr(name, data, compress_type=method)

print("Wrote", ZIP_PATH, os.path.getsize(ZIP_PATH), "bytes")
for name, size, _ in files:
    print("  ", name, size)

# Corrupted variant: flip one byte inside the STORED file's data.
# Its check value will no longer match, so extraction must stop there
# and leave the rest of the archive untouched.
import struct
CORRUPT_PATH = os.path.join(HERE, "test_corrupt.zip")
with zipfile.ZipFile(ZIP_PATH) as z:
    info = z.getinfo("data/stored_blob.bin")
    header_offset = info.header_offset
with open(ZIP_PATH, "rb") as f:
    raw = bytearray(f.read())
name_len, extra_len = struct.unpack_from("<HH", raw, header_offset + 26)
data_start = header_offset + 30 + name_len + extra_len
raw[data_start + 100] ^= 0xFF
with open(CORRUPT_PATH, "wb") as f:
    f.write(raw)
print("Wrote", CORRUPT_PATH, "(byte flipped at data offset", data_start + 100, ")")
