#!/usr/bin/env python3
"""Рисует демо-фото бланка анализов (для проверки OCR без настоящего бланка)."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parent.parent
lines = [l for l in (root / "src/main/resources/datasets/lab_blanks/blank1.txt").read_text().splitlines() if not l.startswith("#")]
font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 30)
bold = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 34)
img = Image.new("RGB", (1300, 120 + 56 * len(lines)), "#fbfaf6")
d = ImageDraw.Draw(img)
cols = [60, 520, 760, 1010]
y = 50
for i, line in enumerate(lines):
    parts = line.split()
    if i < 2:
        d.text((60, y), line, fill="#1b1b1b", font=bold if i == 0 else font)
    else:
        # колонки: название (может быть из нескольких слов), значение, единица, референс
        ref = " ".join(parts[-3:]) if len(parts) >= 4 and parts[-2] == "-" else parts[-1]
        rest = parts[:-3] if parts[-2:-1] == ["-"] else parts[:-1]
        unit, value, name = rest[-1], rest[-2], " ".join(rest[:-2])
        for x, t in zip(cols, [name, value, unit, ref]):
            d.text((x, y), t, fill="#1b1b1b", font=font)
        if i == 2:
            d.line((60, y + 44, 1240, y + 44), fill="#999", width=2)
    y += 56
img = img.rotate(-1.2, expand=True, fillcolor="#e9e6dd")
img.save(root / "src/main/resources/static/samples/blank-demo.png", optimize=True)
print(img.size)
