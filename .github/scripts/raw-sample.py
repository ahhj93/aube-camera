#!/usr/bin/env python3
"""Writes a small but valid RAW file, to try RAW+JPEG in the iPhone simulator, which has no camera.

    raw-sample.py <output.dng>
"""
import struct
import sys

WIDTH, HEIGHT = 640, 480

# Sensor data: a gradient seen through a red-green / green-blue filter.
pixels = bytearray()
for y in range(HEIGHT):
    for x in range(WIDTH):
        level = 400 + 3000 * x // WIDTH + 400 * y // HEIGHT
        gain = {(0, 0): 0.6, (1, 1): 0.7}.get((x % 2, y % 2), 1.0)
        pixels += struct.pack("<H", int(level * gain))

BYTE, ASCII, SHORT, LONG, RATIONAL, SRATIONAL = 1, 2, 3, 4, 5, 10
FORMATS = {BYTE: "B", SHORT: "H", LONG: "I", RATIONAL: "II", SRATIONAL: "ii"}
XYZ_TO_CAMERA = [0.8, -0.2, -0.1, -0.4, 1.2, 0.2, -0.1, 0.2, 0.6]

tags = [
    (254, LONG, [0]), (256, LONG, [WIDTH]), (257, LONG, [HEIGHT]), (258, SHORT, [16]), (259, SHORT, [1]),
    (262, SHORT, [32803]),  # color filter array
    (271, ASCII, b"Aube\0"), (272, ASCII, b"Simulator\0"),
    (273, LONG, [0]),  # position of the pixels, filled in below
    (274, SHORT, [1]), (277, SHORT, [1]), (278, LONG, [HEIGHT]), (279, LONG, [len(pixels)]), (284, SHORT, [1]),
    (33421, SHORT, [2, 2]), (33422, BYTE, [0, 1, 1, 2]),
    (50706, BYTE, [1, 4, 0, 0]), (50707, BYTE, [1, 1, 0, 0]), (50708, ASCII, b"Aube Simulator\0"),
    (50714, SHORT, [0]), (50717, SHORT, [4095]),
    (50721, SRATIONAL, [n for v in XYZ_TO_CAMERA for n in (round(v * 10000), 10000)]),
    (50728, RATIONAL, [6, 10, 1, 1, 7, 10]), (50778, SHORT, [21]),
]


def encode(kind, values):
    if kind == ASCII:
        return values, len(values)
    unit = FORMATS[kind]
    return struct.pack("<" + unit[0] * len(values), *values), len(values) // len(unit)


directory = 8
extra = directory + 2 + 12 * len(tags) + 4
size = extra + sum(len(d) + len(d) % 2 for d, _ in (encode(k, v) for _, k, v in tags) if len(d) > 4)
entries, blob = b"", b""
for tag, kind, values in tags:
    data, count = encode(kind, [size] if tag == 273 else values)
    if len(data) > 4:
        field = struct.pack("<I", extra + len(blob))
        blob += data + b"\0" * (len(data) % 2)
    else:
        field = data.ljust(4, b"\0")
    entries += struct.pack("<HHI", tag, kind, count) + field

with open(sys.argv[1], "wb") as f:
    f.write(struct.pack("<2sHI", b"II", 42, directory) + struct.pack("<H", len(tags)) + entries + struct.pack("<I", 0) + blob + pixels)
