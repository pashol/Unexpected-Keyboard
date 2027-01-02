#!/usr/bin/env python3

# This script generates assets/noto_emoji_3d.ttf from Google's Noto 3D Emoji.
#
# The upstream font stores its images in an 'sbix' table, which is supported
# since Android 17 QPR1. This converts one strike to the CBDT format, which is
# supported by every Android version, and reduces the number of colors to keep
# the size of the app reasonable.
#
# Requires: pip install fonttools pillow imagequant
# Usage: python gen_emoji_font.py [path to Noto-3D-128.ttf]

import hashlib
import io
import os
import sys
import urllib.request

import imagequant
from fontTools.ttLib import TTFont, newTable
from fontTools.ttLib.tables import E_B_L_C_ as eblc
from fontTools.ttLib.tables.BitmapGlyphMetrics import SmallGlyphMetrics
from fontTools.ttLib.tables.C_B_D_T_ import cbdt_bitmap_format_17
from PIL import Image

VERSION = "v2026-09-24-unicode18_0"
URL = ("https://media.githubusercontent.com/media/googlefonts/noto-emoji/"
       + VERSION + "/3D/fonts/Noto-3D-128.ttf")
SHA256 = "6f4312a7c02d0c9de88095ee65e320ffe9316d2d8d56e4c515e7181fca5ed439"
OUTPUT = "assets/noto_emoji_3d.ttf"

PPEM = 82 # Images are 96x96 pixels
MAX_COLORS = 128

def source_font():
    if len(sys.argv) > 1:
        with open(sys.argv[1], "rb") as f:
            data = f.read()
    else:
        print(f"Downloading {URL}")
        with urllib.request.urlopen(URL) as r:
            data = r.read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        sys.exit("Unexpected checksum for the source font")
    return TTFont(io.BytesIO(data))

def reduce_png(data):
    image = Image.open(io.BytesIO(data)).convert("RGBA")
    reduced = imagequant.quantize_pil_image(
            image, dithering_level=1.0, max_colors=MAX_COLORS)
    out = io.BytesIO()
    reduced.save(out, "PNG", optimize=True)
    return image.size, out.getvalue()

def line_metrics(ascender, descender, width):
    m = eblc.SbitLineMetrics()
    for field in ("caretSlopeNumerator", "caretSlopeDenominator", "caretOffset",
                  "minOriginSB", "minAdvanceSB", "maxBeforeBL", "minAfterBL",
                  "pad1", "pad2"):
        setattr(m, field, 0)
    m.ascender, m.descender, m.widthMax = ascender, descender, width
    return m

def convert(font):
    scale = PPEM / font["head"].unitsPerEm
    order = font.getGlyphOrder()
    images = font["sbix"].strikes[PPEM].glyphs
    bitmaps = {}
    runs = [] # Consecutive glyphs that have an image
    previous = None
    for index, name in enumerate(order):
        image = images.get(name)
        if image is None or not image.graphicType:
            continue
        (width, height), png = reduce_png(image.imageData)
        # 'sbix' offsets are relative to the bounding box of the outline.
        bottom = round(font["glyf"][name].yMin * scale) + image.originOffsetY
        advance = round(font["hmtx"][name][0] * scale)
        metrics = SmallGlyphMetrics()
        metrics.width, metrics.height = width, height
        metrics.BearingX = (advance - width) // 2
        metrics.BearingY = bottom + height
        metrics.Advance = advance
        bitmap = cbdt_bitmap_format_17(b"", font)
        bitmap.metrics, bitmap.imageData = metrics, png
        # Parsing is lazy, there is nothing left to parse.
        del bitmap.data
        bitmaps[name] = bitmap
        if previous != index - 1:
            runs.append([])
        runs[-1].append(name)
        previous = index

    strike = eblc.Strike()
    size = strike.bitmapSizeTable
    size.colorRef = 0
    size.startGlyphIndex = font.getGlyphID(runs[0][0])
    size.endGlyphIndex = font.getGlyphID(runs[-1][-1])
    size.ppemX = size.ppemY = PPEM
    size.bitDepth, size.flags = 32, 1
    hhea = font["hhea"]
    size.hori = line_metrics(round(hhea.ascent * scale),
                             round(hhea.descent * scale),
                             round(hhea.advanceWidthMax * scale))
    size.vert = line_metrics(0, 0, 0)
    for names in runs:
        table = eblc.eblc_index_sub_table_1(b"", font)
        del table.data
        table.indexFormat, table.imageFormat = 1, 17
        table.firstGlyphIndex = font.getGlyphID(names[0])
        table.lastGlyphIndex = font.getGlyphID(names[-1])
        table.names = names
        strike.indexSubTables.append(table)

    font["CBLC"] = newTable("CBLC")
    font["CBLC"].version, font["CBLC"].strikes = 3.0, [strike]
    font["CBDT"] = newTable("CBDT")
    font["CBDT"].version, font["CBDT"].strikeData = 3.0, [bitmaps]
    # Android ignores the bitmaps if the font has outlines.
    for tag in ("sbix", "glyf", "loca"):
        del font[tag]
    return len(bitmaps)

font = source_font()
count = convert(font)
font.recalcTimestamp = False
font.save(OUTPUT)
print(f"Generated {OUTPUT}: {count} glyphs, {os.path.getsize(OUTPUT)} bytes")
