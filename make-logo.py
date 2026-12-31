#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Render the plugin's original geometric cloud-download icon to PNG."""
from pathlib import Path
from struct import pack
from zlib import compress, crc32

SIZE = 256
BACKGROUND = (15, 31, 47, 255)
MINT = (98, 230, 193, 255)
WHITE = (248, 251, 255, 255)
CLEAR = (0, 0, 0, 0)


def rounded(x, y, left, top, right, bottom, radius):
    """Test a rounded rectangle using the distance from its inner rectangle."""
    cx = max(left + radius, min(x, right - radius))
    cy = max(top + radius, min(y, bottom - radius))
    return (x - cx) ** 2 + (y - cy) ** 2 <= radius ** 2


def pixel(x, y):
    """Paint the tray, arrow, and merged circles that form the cloud."""
    if not rounded(x, y, 8, 8, 248, 248, 49):
        return CLEAR
    if rounded(x, y, 84, 187, 172, 198, 5):
        return MINT
    if (121 <= x <= 135 and 113 <= y <= 153) or (148 <= y <= 175 and abs(x - 128) <= 175 - y):
        return WHITE
    if (115 <= x <= 141 and 107 <= y <= 157) or (142 <= y <= 181 and abs(x - 128) <= 181 - y):
        return BACKGROUND
    if (any((x - cx) ** 2 + (y - cy) ** 2 <= r ** 2 for cx, cy, r in
            ((76, 124, 27), (117, 104, 38), (159, 112, 27), (184, 130, 21)))
            or (76 <= x <= 184 and 127 <= y <= 151)):
        return MINT
    return BACKGROUND


def chunk(name, payload):
    """Encode one PNG chunk with its length and CRC."""
    return pack('!I', len(payload)) + name + payload + pack('!I', crc32(name + payload))


def main():
    """Use four subpixels for smooth edges and write a metadata-free RGBA PNG."""
    rows = bytearray()
    for y in range(SIZE):
        rows.append(0)
        for x in range(SIZE):
            samples = [pixel(x + dx, y + dy) for dy in (0.25, 0.75) for dx in (0.25, 0.75)]
            solid = [p for p in samples if p[3]]
            rows.extend((*[sum(p[c] for p in solid) // len(solid) for c in range(3)], len(solid) * 255 // 4)
                        if solid else CLEAR)
    result = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', pack('!IIBBBBB', SIZE, SIZE, 8, 6, 0, 0, 0))
    result += chunk(b'IDAT', compress(rows, 9)) + chunk(b'IEND', b'')
    output = Path(__file__).resolve().parent / 'assets' / 'logo.png'
    output.parent.mkdir(exist_ok=True)
    output.write_bytes(result)


if __name__ == '__main__':
    main()