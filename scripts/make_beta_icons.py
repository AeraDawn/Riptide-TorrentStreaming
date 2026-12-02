"""Makes the beta app's icons: the normal icons with a "B" badge in the top-right corner.

Run from the repo root: python3 scripts/make_beta_icons.py
Writes app/src/beta/res/** (overrides for the beta build) and desktop/icons/beta/icon.{png,ico}.
"""
import os
from PIL import Image, ImageDraw, ImageFont

FONT = "/usr/share/fonts/truetype/google-fonts/Poppins-Bold.ttf"
AMBER = (255, 176, 32, 255)
INK = (24, 24, 32, 255)


def badge(im, cx, cy, r, mono=False):
    """Draws the badge on [im] (RGBA) centred at (cx, cy) with radius r, in [im]'s own pixels."""
    s = 4  # supersample for smooth edges
    layer = Image.new("RGBA", (im.width * s, im.height * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    ring = r * 0.16
    fill = (255, 255, 255, 255) if mono else AMBER
    if not mono:
        d.ellipse([(cx - r - ring) * s, (cy - r - ring) * s, (cx + r + ring) * s, (cy + r + ring) * s], fill=(255, 255, 255, 255))
    d.ellipse([(cx - r) * s, (cy - r) * s, (cx + r) * s, (cy + r) * s], fill=fill)
    font = ImageFont.truetype(FONT, int(r * 1.45 * s))
    text_fill = (0, 0, 0, 0) if mono else INK
    bbox = d.textbbox((0, 0), "B", font=font)
    w, h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    pos = (cx * s - w / 2 - bbox[0], cy * s - h / 2 - bbox[1])
    if mono:
        # Monochrome icons are a single-colour mask: cut the letter out of the disc.
        mask = Image.new("L", layer.size, 0)
        ImageDraw.Draw(mask).text(pos, "B", font=font, fill=255)
        layer.putalpha(Image.eval(layer.getchannel("A"), lambda a: a).point(lambda a: a))
        cut = Image.composite(Image.new("RGBA", layer.size, (0, 0, 0, 0)), layer, mask)
        layer = cut
    else:
        d.text(pos, "B", font=font, fill=text_fill)
    layer = layer.resize(im.size, Image.LANCZOS)
    if mono:
        # Clear what's under the badge first so the cut-out letter shows as a gap.
        hole = Image.new("L", im.size, 0)
        ImageDraw.Draw(hole).ellipse([cx - r - 2, cy - r - 2, cx + r + 2, cy + r + 2], fill=255)
        im = Image.composite(Image.new("RGBA", im.size, (0, 0, 0, 0)), im, hole)
    return Image.alpha_composite(im, layer)


def adaptive(path, out, mono=False):
    # Adaptive-icon layers are 108dp with the visible area in the middle 72dp (66dp safe circle).
    im = Image.open(path).convert("RGBA")
    n = im.width
    r = n * 0.085
    out_im = badge(im, n * 0.662, n * 0.338, r, mono)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    out_im.save(out)


def legacy(path, out):
    # Full-bleed old-style icons: the badge sits in the top-right corner.
    im = Image.open(path).convert("RGBA")
    n = im.width
    out_im = badge(im, n * 0.76, n * 0.24, n * 0.14)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    out_im.save(out)


for dens in ["mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"]:
    src = f"app/src/main/res/mipmap-{dens}"
    dst = f"app/src/beta/res/mipmap-{dens}"
    adaptive(f"{src}/ic_launcher_glyph.png", f"{dst}/ic_launcher_glyph.png")
    adaptive(f"{src}/ic_launcher_monochrome.png", f"{dst}/ic_launcher_monochrome.png", mono=True)
    for n in ["ic_launcher", "ic_launcher_round"]:
        if os.path.exists(f"{src}/{n}.png"):
            legacy(f"{src}/{n}.png", f"{dst}/{n}.png")

os.makedirs("desktop/icons/beta", exist_ok=True)
desk = Image.open("desktop/icons/icon.png").convert("RGBA")
desk_b = badge(desk, desk.width * 0.76, desk.height * 0.24, desk.width * 0.15)
desk_b.save("desktop/icons/beta/icon.png")
desk_b.save("desktop/icons/beta/icon.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
print("beta icons written")

# The Windows window/taskbar icon, loaded at run time.
win = Image.open("desktop/src/main/resources/icon.png").convert("RGBA")
badge(win, win.width * 0.76, win.height * 0.24, win.width * 0.15).save("desktop/src/main/resources/icon-beta.png")
print("window icon written")
