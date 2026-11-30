"""Cuts the two faces out of tools/faces/faces.jpg (closed eyes on the left, open on the right) into the
bubble images and the launcher icon: each face's outline found from its dark ring, outside made clear."""
from pathlib import Path
from PIL import Image, ImageDraw

here = Path(__file__).parent
res = here.parent / "app/src/main/res"
src = Image.open(here / "faces/faces.jpg").convert("RGB")
w = src.width
# Dark pixels (the outline and features) as a black-on-white mask, to find each face's edges.
dark = src.convert("L").point(lambda v: 255 if v < 67 else 0)

def face(x0, x1):
    l, t, r, b = dark.crop((x0, 0, x1, src.height)).getbbox()
    l, r = l + x0, r - 1 + x0
    b -= 1
    cx, cy, rad = (l + r) / 2, (t + b) / 2, max(r - l, b - t) / 2
    box = (round(cx - rad), round(cy - rad), round(cx + rad) + 1, round(cy + rad) + 1)
    im = src.crop(box).convert("RGBA")
    # Draw the edge 4x larger, then shrink: a smooth circle.
    s = im.width * 4
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, s - 1, s - 1), fill=255)
    im.putalpha(mask.resize(im.size, Image.LANCZOS))
    return im

closed, opened = face(0, w // 2), face(w // 2, w)

def save(im, size, path, pad=0.0):
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    inner = round(size * (1 - 2 * pad))
    out.alpha_composite(im.resize((inner, inner), Image.LANCZOS), ((size - inner) // 2, (size - inner) // 2))
    path.parent.mkdir(parents=True, exist_ok=True)
    out.save(path, optimize=True)

save(closed, 192, res / "drawable/bubble.png")
save(opened, 192, res / "drawable/bubble_awake.png")
save(closed, 512, res / "mipmap-xxxhdpi/ic_launcher.png", pad=0.04)
save(closed, 512, here / "faces/closed.png")
save(opened, 512, here / "faces/open.png")
print(closed.size, opened.size)
