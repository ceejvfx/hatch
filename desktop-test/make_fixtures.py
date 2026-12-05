#!/usr/bin/env python3
"""Builds the fixtures for the new-feature desktop proofs:

  fixtures/test_stored.7z  - py7zr, Copy (stored) compression
  fixtures/test_lzma2.7z   - py7zr, default LZMA2 compression
  fixtures/test4.rar       - hand-built RAR 4: one stored file, one
                             folder, one file with method 0x33
  fixtures/test5.rar       - hand-built RAR 5: one stored file, one
                             file with compression method 3
  fixtures/queue_a.zip     - plain ZIPs for the queue proof
  fixtures/queue_b.zip
  fixtures/expected.txt    - name=sha256 lines for the payloads

The payload files are the same across the archives so one set of
hashes covers all of them.
"""
import hashlib
import os
import random
import struct
import sys
import zipfile
import zlib

sys.path.insert(0, "/tmp/py7zr_env")
import py7zr  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "fixtures")
SRC = os.path.join(FIX, "src")
os.makedirs(os.path.join(SRC, "data"), exist_ok=True)
os.makedirs(os.path.join(SRC, "notes"), exist_ok=True)

PAYLOADS = {
    "hello.txt": ("Hello from a stored archive.\n" * 40).encode(),
    "data/blob.bin": random.Random(1234).randbytes(100_000),
    "empty.txt": b"",
    "notes/readme.md": ("# Notes\nSome reading material.\n" * 25).encode(),
}
for name, data in PAYLOADS.items():
    with open(os.path.join(SRC, name), "wb") as f:
        f.write(data)

# ---------------------------------------------------------------- 7z
stored = os.path.join(FIX, "test_stored.7z")
with py7zr.SevenZipFile(stored, "w",
                        filters=[{"id": py7zr.FILTER_COPY}]) as z:
    for name in PAYLOADS:
        z.write(os.path.join(SRC, name), name)

lzma = os.path.join(FIX, "test_lzma2.7z")
with py7zr.SevenZipFile(lzma, "w") as z:
    for name in PAYLOADS:
        z.write(os.path.join(SRC, name), name)

# ------------------------------------- 7z with a plain (raw) header
# py7zr packs its header with LZMA2, which exercises the encoded-
# header path. These two hand-built files cover the plain-header
# path exactly per 7zFormat.txt: stored (Copy) folders with
# substreams, an empty file and a folder entry; and one LZMA2
# folder whose entries must list as not supported.
def u64(v):
    if v < 0x80:
        return bytes([v])
    for extra in range(1, 9):
        high = v >> (8 * extra)
        if high < (1 << (7 - extra)) or extra == 8:
            first = (0xFF if extra == 8
                     else ((0xFF << (8 - extra)) & 0xFF) | high)
            return bytes([first]) + \
                (v & ((1 << (8 * extra)) - 1)).to_bytes(extra, "little")
    raise ValueError(v)


def boolvec(bits):
    out = bytearray((len(bits) + 7) // 8)
    for i, b in enumerate(bits):
        if b:
            out[i // 8] |= 1 << (7 - (i % 8))
    return bytes(out)


def crc(b):
    return zlib.crc32(b) & 0xFFFFFFFF


def files_info(names, empty_stream, empty_file):
    body = u64(len(names))
    if any(empty_stream):
        v = boolvec(empty_stream)
        body += b"\x0e" + u64(len(v)) + v                # kEmptyStream
        v = boolvec(empty_file)
        body += b"\x0f" + u64(len(v)) + v                # kEmptyFile
    names_blob = b"\x00" + b"".join(                     # kName, inline
        n.encode("utf-16-le") + b"\x00\x00" for n in names)
    body += b"\x11" + u64(len(names_blob)) + names_blob
    return b"\x05" + u64(len(body)) + body + b"\x00"     # kFilesInfo


def build_7z(path, folders, names, empty_stream, empty_file):
    """folders: list of (coder_id_bytes, props, [payload parts])."""
    packed = b""
    pack_sizes = []
    unpack_sizes = []
    folder_blobs = b""
    sub_nums = []
    sub_sizes = []
    sub_crc_folders = []
    sub_crcs = []
    folder_crcs = []
    for coder, props, parts in folders:
        data = b"".join(parts)
        packed += data
        pack_sizes.append(len(data))
        unpack_sizes.append(len(data))
        folder_crcs.append(crc(data))
        flag = len(coder) | (0x20 if props is not None else 0)
        fb = u64(1) + bytes([flag]) + coder
        if props is not None:
            fb += u64(len(props)) + props
        folder_blobs += fb
        sub_nums.append(len(parts))
        if len(parts) > 1:
            sub_sizes.extend(len(p) for p in parts[:-1])
            sub_crc_folders.append(1)
            sub_crcs.extend(crc(p) for p in parts)
        else:
            sub_crc_folders.append(0)
    pack_info = b"\x06" + u64(0) + u64(len(folders)) + b"\x09" \
        + b"".join(u64(s) for s in pack_sizes) + b"\x00"
    unpack_info = b"\x07" + b"\x0b" + u64(len(folders)) + b"\x00" \
        + folder_blobs + b"\x0c" \
        + b"".join(u64(s) for s in unpack_sizes) \
        + b"\x0a\x01" + b"".join(struct.pack("<I", c) for c in folder_crcs) \
        + b"\x00"
    sub_info = b"\x08" + b"\x0d" \
        + b"".join(u64(n) for n in sub_nums) \
        + b"\x09" + b"".join(u64(s) for s in sub_sizes) \
        + b"\x0a" + boolvec(sub_crc_folders) \
        + b"".join(struct.pack("<I", c) for c in sub_crcs) \
        + b"\x00"
    header = b"\x01\x04" + pack_info + unpack_info + sub_info + b"\x00" \
        + files_info(names, empty_stream, empty_file) + b"\x00"
    next_crc = crc(header)
    start_header = struct.pack("<Q", len(packed)) \
        + struct.pack("<Q", len(header)) + struct.pack("<I", next_crc)
    start_crc = crc(start_header)
    sig_header = b"7z\xbc\xaf\x27\x1c" + bytes([0, 4]) \
        + struct.pack("<I", start_crc) + start_header
    with open(path, "wb") as f:
        f.write(sig_header + packed + header)


hello = PAYLOADS["hello.txt"]
blob = PAYLOADS["data/blob.bin"]
readme = PAYLOADS["notes/readme.md"]
build_7z(os.path.join(FIX, "test_plain.7z"),
         [(b"\x00", None, [blob, hello]),       # Copy folder, 2 files
          (b"\x00", None, [readme])],           # Copy folder, 1 file
         ["data", "data/blob.bin", "empty.txt", "hello.txt",
          "notes/readme.md"],
         [1, 0, 1, 0, 0], [0, 1])
build_7z(os.path.join(FIX, "test_plain_lzma.7z"),
         [(b"\x21", b"\x00", [blob, hello, readme])],  # one LZMA2 folder
         ["data/blob.bin", "hello.txt", "notes/readme.md"],
         [0, 0, 0], [])

# ------------------------------------------------------------- RAR 4
def rar4_header(htype, flags, body):
    head_size = 7 + len(body)
    crc = zlib.crc32(bytes([htype]) + struct.pack("<HH", flags, head_size)
                     + body) & 0xFFFF
    return struct.pack("<HBHH", crc, htype, flags, head_size) + body


def rar4_file(name, method, data, unpack_size, file_crc, directory=False):
    name_b = name.encode()
    flags = 0x8000 | (0x00E0 if directory else 0)
    body = struct.pack("<II", len(data), unpack_size)
    body += bytes([2])                       # host OS (Unix-ish)
    body += struct.pack("<I", file_crc)
    body += struct.pack("<I", 0)             # file time
    body += bytes([20, method])              # unp version, method
    body += struct.pack("<H", len(name_b))
    body += struct.pack("<I", 0x20 if directory else 0x80)  # attr
    body += name_b
    return rar4_header(0x74, flags, body) + data


hello = PAYLOADS["hello.txt"]
rar4 = b""
rar4 += bytes.fromhex("526172211A0700")  # RAR 4 signature
rar4 += rar4_header(0x73, 0x0000, b"")   # main header
rar4 += rar4_file("hello.txt", 0x30, hello, len(hello),
                  zlib.crc32(hello) & 0xFFFFFFFF)
rar4 += rar4_file("data", 0x30, b"", 0, 0, directory=True)
rar4 += rar4_file("data/packed.bin", 0x33, bytes(range(32)), 5000,
                  0xDEADBEEF)
rar4 += rar4_header(0x7B, 0x0000, b"")   # end of archive
with open(os.path.join(FIX, "test4.rar"), "wb") as f:
    f.write(rar4)

# ------------------------------------------------------------- RAR 5
def vint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def rar5_header(htype, hflags, body, data=b""):
    rest = vint(htype) + vint(hflags)
    if hflags & 0x02:
        rest += vint(len(data))
    rest += body
    size_field = vint(len(rest))
    crc = zlib.crc32(size_field + rest) & 0xFFFFFFFF
    return struct.pack("<I", crc) + size_field + rest + data


def rar5_file(name, method, data, unpack_size, file_crc):
    name_b = name.encode()
    comp = vint(method << 7)               # version 0, not solid
    body = vint(0x04)                      # file flags: CRC present
    body += vint(unpack_size)
    body += vint(0)                        # attributes
    body += struct.pack("<I", file_crc)
    body += comp                           # compression info
    body += vint(0)                        # host OS
    body += vint(len(name_b)) + name_b
    return rar5_header(2, 0x02, body, data)


rar5 = b""
rar5 += bytes.fromhex("526172211A070100")  # RAR 5 signature
rar5 += rar5_header(1, 0x00, vint(0))      # main header (archive flags)
rar5 += rar5_file("hello.txt", 0, hello, len(hello),
                  zlib.crc32(hello) & 0xFFFFFFFF)
rar5 += rar5_file("song.mp3", 3, bytes(range(24)), 9999, 0x12345678)
rar5 += rar5_header(5, 0x00, b"")          # end of archive
with open(os.path.join(FIX, "test5.rar"), "wb") as f:
    f.write(rar5)

# ------------------------------------------------------------ queues
for tag, seed in (("queue_a", 11), ("queue_b", 22)):
    path = os.path.join(FIX, tag + ".zip")
    rnd = random.Random(seed)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(tag + "/one.bin", rnd.randbytes(120_000))
        z.writestr(tag + "/two.txt", ("queue " + tag + "\n") * 300)

# ------------------------------------------------------------ hashes
with open(os.path.join(FIX, "expected.txt"), "w") as f:
    for name, data in PAYLOADS.items():
        f.write("%s=%s\n" % (name, hashlib.sha256(data).hexdigest()))

print("fixtures written to", FIX)
for name in sorted(os.listdir(FIX)):
    p = os.path.join(FIX, name)
    if os.path.isfile(p):
        print(" ", name, os.path.getsize(p), "bytes")
