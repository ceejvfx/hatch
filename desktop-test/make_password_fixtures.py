#!/usr/bin/env python3
"""Builds password ZIP fixtures independently of the Java code:
traditional ZipCrypto and WinZip AES (AE-2), so the desktop proof
cross-checks the app's decryptors against a second implementation.
AES block encryption is delegated to the openssl command."""
import binascii, hashlib, hmac, os, struct, subprocess, sys, zlib

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
PASSWORD = b"hatch-test-123"
FILES = [("hello.txt", b"Hello from a password ZIP.\n" * 40),
         ("folder/data.bin", bytes(range(256)) * 20)]

CRC_TABLE = []
for i in range(256):
    c = i
    for _ in range(8):
        c = 0xEDB88320 ^ (c >> 1) if c & 1 else c >> 1
    CRC_TABLE.append(c)

def crc32_update(crc, b):
    return CRC_TABLE[(crc ^ b) & 0xFF] ^ (crc >> 8)

class ZipCrypto:
    def __init__(self, pw):
        self.k0, self.k1, self.k2 = 0x12345678, 0x23456789, 0x34567890
        for b in pw:
            self.update(b)
    def update(self, plain):
        self.k0 = crc32_update(self.k0, plain)
        self.k1 = (self.k1 + (self.k0 & 0xFF)) & 0xFFFFFFFF
        self.k1 = (self.k1 * 134775813 + 1) & 0xFFFFFFFF
        self.k2 = crc32_update(self.k2, (self.k1 >> 24) & 0xFF)
    def encrypt(self, data):
        out = bytearray()
        for plain in data:
            temp = self.k2 | 2
            out.append(plain ^ (((temp * (temp ^ 1)) >> 8) & 0xFF))
            self.update(plain)
        return bytes(out)

def aes_ctr_crypt(key, data):
    blocks = (len(data) + 15) // 16
    counters = b"".join((i + 1).to_bytes(16, "little") for i in range(blocks))
    bits = len(key) * 8
    proc = subprocess.run(
        ["openssl", "enc", f"-aes-{bits}-ecb", "-K", key.hex(), "-nopad"],
        input=counters, capture_output=True, check=True)
    stream = proc.stdout
    return bytes(a ^ b for a, b in zip(data, stream))

def build_zip(path, kind):
    # kind: "zipcrypto" | "aes256" (deflated) | "aes128" (stored)
    entries = []
    body = bytearray()
    for name, data in FILES:
        crc = binascii.crc32(data) & 0xFFFFFFFF
        if kind == "aes128":
            method, actual, payload_plain = 99, 0, data
        elif kind == "aes256":
            method, actual = 99, 8
            comp = zlib.compressobj(9, zlib.DEFLATED, -15)
            payload_plain = comp.compress(data) + comp.flush()
        else:
            method, actual = 8, 8
            comp = zlib.compressobj(9, zlib.DEFLATED, -15)
            payload_plain = comp.compress(data) + comp.flush()
        name_b = name.encode()
        if kind == "zipcrypto":
            zc = ZipCrypto(PASSWORD)
            header = bytes(range(1, 12)) + bytes([(crc >> 24) & 0xFF])
            payload = zc.encrypt(header + payload_plain)
            extra = b""
            central_crc = crc
        else:
            strength = 1 if kind == "aes128" else 3
            key_len = 16 if strength == 1 else 32
            salt = bytes(range(1, (8 if strength == 1 else 16) + 1))
            dk = hashlib.pbkdf2_hmac("sha1", PASSWORD, salt, 1000, key_len * 2 + 2)
            enc_key, mac_key, verify = dk[:key_len], dk[key_len:2*key_len], dk[2*key_len:]
            cipher = aes_ctr_crypt(enc_key, payload_plain)
            auth = hmac.new(mac_key, cipher, hashlib.sha1).digest()[:10]
            payload = salt + verify + cipher + auth
            extra = struct.pack("<HHH2sBH", 0x9901, 7, 2, b"AE", strength, actual)
            central_crc = 0  # AE-2
        offset = len(body)
        flags = 0x1
        ver = 20 if kind == "zipcrypto" else 51
        body += struct.pack("<IHHHHHIIIHH", 0x04034B50, ver, flags, method,
                            0, 0x21, central_crc, len(payload), len(data),
                            len(name_b), len(extra))
        body += name_b + extra + payload
        entries.append((name_b, flags, method, central_crc, len(payload),
                        len(data), extra, offset, ver))
    cd_start = len(body)
    for name_b, flags, method, crc, comp_size, size, extra, offset, ver in entries:
        body += struct.pack("<IHHHHHHIIIHHHHHII", 0x02014B50, 51, ver, flags,
                            method, 0, 0x21, crc, comp_size, size,
                            len(name_b), len(extra), 0, 0, 0, 0, offset)
        body += name_b + extra
    cd_size = len(body) - cd_start
    body += struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, len(entries),
                        len(entries), cd_size, cd_start, 0)
    with open(path, "wb") as f:
        f.write(body)

build_zip(os.path.join(OUT, "zipcrypto.zip"), "zipcrypto")
build_zip(os.path.join(OUT, "aes256.zip"), "aes256")
build_zip(os.path.join(OUT, "aes128_stored.zip"), "aes128")
print("password fixtures written to", OUT)
