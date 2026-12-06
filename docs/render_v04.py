#!/usr/bin/env python3
"""Render preview screenshot museApp v0.4 (tema kaca / glassmorphism).

Menggambar 4 layar dari kode UI (bukan tangkapan HP):
  01-chat-list.png   ChatListScreen.kt
  02-chat.png        ChatScreen.kt
  03-group-chat.png  GroupChatScreen.kt
  04-create-group.png CreateGroupScreen.kt

Palet persis dari ui/theme/Theme.kt (GlassColors) + ui/components/Glass.kt:
  dasar #0E1621, semburat biru #2B5278 / ungu #4A2B6B / teal #1B4A5A,
  panel kaca putih 7% (0x12) / kuat 12% (0x1F), bingkai putih 12%,
  teks putih, teks sekunder #A8BACB, aksen #64B5EF,
  bubble user #2B5278 (alpha 0xE6), bubble Muse putih 10% (0x1A).

Jalankan: python3 docs/render_v04.py  (dari root repo)
"""
import math
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFont

W, H = 1080, 1920
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "screnshot")

BASE = (14, 22, 33)
WHITE = (255, 255, 255)
SECONDARY = (168, 186, 203)
ACCENT = (100, 181, 239)
GLOW_BLUE = (43, 82, 120)
GLOW_PURPLE = (74, 43, 107)
GLOW_TEAL = (27, 74, 90)
BUBBLE_USER = (43, 82, 120)
AVATAR_COLORS = [
    (78, 155, 216), (76, 175, 80), (233, 30, 99), (255, 152, 0),
    (156, 39, 176), (0, 188, 212), (139, 195, 74), (244, 67, 54),
]

FDIR = "/usr/share/fonts/truetype/dejavu"


def font(size, bold=False):
    return ImageFont.truetype(
        os.path.join(FDIR, "DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf"), size
    )


def radial_glow(diameter, color, max_alpha):
    """Gambar radial gradient kecil -> di-resize halus saat ditempel."""
    s = 256
    yy, xx = np.mgrid[0:s, 0:s]
    cx = cy = s / 2
    d = np.sqrt((xx - cx) ** 2 + (yy - cy) ** 2) / (s / 2)
    a = np.clip(1 - d, 0, 1) ** 2 * max_alpha
    img = np.zeros((s, s, 4), dtype=np.uint8)
    img[..., 0], img[..., 1], img[..., 2] = color
    img[..., 3] = (a * 255).astype(np.uint8)
    return Image.fromarray(img, "RGBA").resize((diameter, diameter), Image.BICUBIC)


def base_canvas():
    img = Image.new("RGBA", (W, H), BASE + (255,))
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    for (cx, cy, r, color, alpha) in [
        (int(W * 0.12), int(H * 0.06), int(W * 0.75), GLOW_BLUE, 0.55),
        (int(W * 0.95), int(H * 0.42), int(W * 0.60), GLOW_PURPLE, 0.45),
        (int(W * 0.25), int(H * 0.95), int(W * 0.70), GLOW_TEAL, 0.40),
    ]:
        g = radial_glow(r * 2, color, alpha)
        layer.alpha_composite(g, (cx - r, cy - r))
    img.alpha_composite(layer)
    return img


def glass(draw_img, box, radius=36, strong=False, border=True):
    """Panel kaca: isi putih translusen + bingkai tipis + highlight atas."""
    x0, y0, x1, y1 = box
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    fill = (255, 255, 255, 31 if strong else 18)
    d.rounded_rectangle(box, radius=radius, fill=fill)
    if border:
        d.rounded_rectangle(box, radius=radius, outline=(255, 255, 255, 31), width=2)
    # highlight: garis terang tipis di tepi atas panel
    d.line([(x0 + radius, y0 + 1), (x1 - radius, y0 + 1)],
           fill=(255, 255, 255, 48), width=2)
    draw_img.alpha_composite(overlay)


def text(d, xy, s, f, color=WHITE):
    d.text(xy, s, font=f, fill=color + (255,))


def wrap(d, s, f, max_w):
    """Bungkus teks per kata; hormati \n manual."""
    out = []
    for para in s.split("\n"):
        line, cur = "", ""
        for word in para.split(" "):
            trial = (cur + " " + word).strip()
            if d.textlength(trial, font=f) <= max_w:
                cur = trial
            else:
                if cur:
                    out.append(cur)
                cur = word
        if cur:
            out.append(cur)
    return out


def text_block(d, x, y, s, f, max_w, color=WHITE, lh=None):
    lh = lh or int(f.size * 1.45)
    lines = wrap(d, s, f, max_w)
    for ln in lines:
        text(d, (x, y), ln, f, color)
        y += lh
    return y


def avatar(d, cx, cy, r, color, initials, fsize=44):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color + (255,))
    f = font(fsize, bold=True)
    tw = d.textlength(initials, font=f)
    th = f.size
    d.text((cx - tw / 2, cy - th / 2 - 4), initials, font=f, fill=WHITE + (255,))


def status_bar(d):
    text(d, (48, 26), "22:16", font(40, bold=True))
    text(d, (828, 30), "5G", font(36, bold=True))
    # sinyal: 4 bar
    for i, h in enumerate([12, 20, 28, 36]):
        x = 900 + i * 14
        d.rectangle([x, 66 - h, x + 9, 66], fill=WHITE + (255,))
    text(d, (972, 30), "64%", font(36, bold=True))


def person_icon(d, cx, cy, r=34):
    d.ellipse([cx - 16, cy - r + 6, cx + 16, cy - 2], outline=WHITE + (255,), width=4)
    d.arc([cx - r, cy - 6, cx + r, cy + r + 14], start=200, end=340,
          fill=WHITE + (255,), width=4)


def back_arrow(d, x, y, s=34):
    d.line([(x, y + s // 2), (x + s, y + s // 2)], fill=WHITE + (255,), width=6)
    d.line([(x, y + s // 2), (x + 16, y + 4)], fill=WHITE + (255,), width=6)
    d.line([(x, y + s // 2), (x + 16, y + s - 4)], fill=WHITE + (255,), width=6)


def send_arrow(d, cx, cy, color=BASE):
    d.polygon([(cx - 12, cy - 16), (cx - 12, cy + 16), (cx + 16, cy)],
              fill=color + (255,))


def user_bubble(img, d, x_right, y, s, f, max_w=760):
    lines = wrap(d, s, f, max_w - 56)
    lh = int(f.size * 1.45)
    bw = max(d.textlength(ln, font=f) for ln in lines) + 56
    bh = len(lines) * lh + 36
    x0 = x_right - bw
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(overlay)
    od.rounded_rectangle([x0, y, x_right, y + bh], radius=34,
                         fill=BUBBLE_USER + (230,))
    od.rounded_rectangle([x0, y, x_right, y + bh], radius=34,
                         outline=(255, 255, 255, 31), width=2)
    img.alpha_composite(overlay)
    yy = y + 18
    for ln in lines:
        text(d, (x0 + 28, yy), ln, f)
        yy += lh
    return y + bh


def muse_bubble(img, d, x_left, y, s, f, max_w=820, cursor=False):
    lines = wrap(d, s, f, max_w - 56)
    lh = int(f.size * 1.45)
    bw = max(d.textlength(ln, font=f) for ln in lines) + 56
    bh = len(lines) * lh + 36
    overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(overlay)
    od.rounded_rectangle([x_left, y, x_left + bw, y + bh], radius=34,
                         fill=(255, 255, 255, 26))
    od.rounded_rectangle([x_left, y, x_left + bw, y + bh], radius=34,
                         outline=(255, 255, 255, 31), width=2)
    img.alpha_composite(overlay)
    yy = y + 18
    for i, ln in enumerate(lines):
        text(d, (x_left + 28, yy), ln, f)
        if cursor and i == len(lines) - 1:
            tw = d.textlength(ln, font=f)
            d.rectangle([x_left + 28 + tw + 8, yy + 4,
                         x_left + 28 + tw + 16, yy + f.size],
                        fill=WHITE + (255,))
        yy += lh
    return y + bh


def topbar_glass(img, d, y0=64, y1=196):
    glass(img, [0, y0, W, y1], radius=0, strong=True)


def input_bar(img, d, y0=1708, y1=1816):
    glass(img, [0, y0, W, H], radius=0, strong=True)
    # tombol + (chat baru)
    d.text((48, y0 + 26), "+", font=font(64), fill=WHITE + (255,))
    # tombol klip (lampiran foto/video/file — baru di v0.4): bentuk klip kertas
    d.rounded_rectangle([130, y0 + 32, 166, y0 + 78], radius=16,
                        outline=WHITE + (255,), width=5)
    d.line([(148, y0 + 46), (148, y0 + 66)], fill=WHITE + (255,), width=5)
    # kolom teks kaca
    glass(img, [196, y0 + 22, 906, y1 - 22], radius=40)
    text(d, (232, y0 + 36), "Tulis pesan…", font(38), SECONDARY)
    # tombol kirim
    d.ellipse([930, y0 + 24, 1014, y1 - 24], fill=ACCENT + (255,))
    send_arrow(d, 972, (y0 + y1) // 2)


# ---------------------------------------------------------------- 01: daftar
def screen_chat_list():
    img = base_canvas()
    d = ImageDraw.Draw(img)
    status_bar(d)
    topbar_glass(img, d)
    d = ImageDraw.Draw(img)
    text(d, (48, 112), "museApp", font(62, bold=True))
    person_icon(d, 984, 150)
    # kolom pencarian kaca
    glass(img, [36, 224, 1044, 312], radius=44)
    d = ImageDraw.Draw(img)
    d.ellipse([76, 252, 108, 284], outline=SECONDARY + (255,), width=4)
    d.line([(102, 278), (118, 294)], fill=SECONDARY + (255,), width=4)
    text(d, (136, 246), "Cari Obrolan", font(40), SECONDARY)

    rows = [
        ("amane", AVATAR_COLORS[0], "M", "Sisa token: 99% • Exp 08 Des 21:40",
         "Rencana belajar Kotlin"),
        ("museku", AVATAR_COLORS[1], "M", "Sisa token: 87% • Exp 08 Des 19:02",
         "Resep ayam geprek"),
        ("kamu-ai", AVATAR_COLORS[3], "K", "Sisa token: — • Exp 07 Des 18:20", None),
    ]
    y = 352
    for name, color, init, sub, last in rows:
        avatar(d, 104, y + 56, 56, color, init, 52)
        text(d, (192, y), name, font(46, bold=True))
        text(d, (192, y + 62), sub, font(36), SECONDARY)
        if last:
            text(d, (192, y + 110), last, font(36), SECONDARY)
        y += 216
    text(d, (48, y + 24), "Grup Muse", font(44, bold=True))
    y += 116
    avatar(d, 104, y + 56, 56, ACCENT, "TR", 44)
    text(d, (192, y), "Tim Riset", font(46, bold=True))
    text(d, (192, y + 62), "amane, museku • 2 Muse", font(36), SECONDARY)
    # FAB kaca-biru
    d.ellipse([882, 1552, 992, 1662], fill=ACCENT + (255,))
    d.text((922, 1572), "+", font=font(72, bold=True), fill=BASE + (255,))
    return img


# ---------------------------------------------------------------- 02: chat 1:1
def screen_chat():
    img = base_canvas()
    d = ImageDraw.Draw(img)
    status_bar(d)
    topbar_glass(img, d)
    d = ImageDraw.Draw(img)
    back_arrow(d, 48, 128)
    avatar(d, 164, 150, 44, AVATAR_COLORS[0], "M", 44)
    text(d, (228, 108), "amane", font(44, bold=True))
    text(d, (228, 162), "Sisa token: 99% • Exp 08 Des 21:40", font(32), SECONDARY)

    y = 236
    y = user_bubble(img, d, 1032, y,
                    "Buatkan rencana belajar Kotlin selama 2 minggu, 1 jam per hari.",
                    font(40)) + 28
    y = muse_bubble(img, d, 48, y,
                    "Siap! Ini rencana 2 minggu, 1 jam/hari:\n"
                    "Minggu 1 — Dasar\n"
                    "• Hari 1-2: variabel, tipe data, fungsi\n"
                    "• Hari 3-4: class, object, null safety\n"
                    "• Hari 5-7: collection & lambda\n"
                    "Minggu 2 — Android\n"
                    "• Hari 8-10: Compose dasar & state\n"
                    "• Hari 11-12: ViewModel & Room\n"
                    "• Hari 13-14: proyek mini — aplikasi catatan",
                    font(40)) + 28
    y = user_bubble(img, d, 1032, y, "Lanjutkan ke contoh proyek mininya.",
                    font(40)) + 28
    y = muse_bubble(img, d, 48, y,
                    "Proyek mini: aplikasi catatan dengan Room…",
                    font(40), cursor=True) + 28
    input_bar(img, d)
    return img


# ---------------------------------------------------------------- 03: grup
def screen_group():
    img = base_canvas()
    d = ImageDraw.Draw(img)
    status_bar(d)
    topbar_glass(img, d)
    d = ImageDraw.Draw(img)
    back_arrow(d, 48, 128)
    avatar(d, 164, 150, 44, ACCENT, "TR", 40)
    text(d, (228, 108), "Tim Riset", font(44, bold=True))
    text(d, (228, 162), "amane, museku", font(32), SECONDARY)

    y = 236
    y = user_bubble(img, d, 1032, y,
                    "Bandingkan cara belajar Kotlin vs Python untuk pemula.",
                    font(40)) + 36
    # balasan amane
    avatar(d, 92, y + 28, 44, AVATAR_COLORS[0], "A", 44)
    text(d, (152, y - 8), "amane", font(38, bold=True), ACCENT)
    y = muse_bubble(img, d, 152, y + 44,
                    "Kotlin lebih ketat soal null safety, jadi lebih aman untuk "
                    "pemula Android. Python lebih cepat untuk coba-coba.",
                    font(40)) + 36
    # balasan museku
    avatar(d, 92, y + 28, 44, AVATAR_COLORS[1], "M", 44)
    text(d, (152, y - 8), "museku", font(38, bold=True), ACCENT)
    y = muse_bubble(img, d, 152, y + 44,
                    "Setuju — tapi Python menang di ekosistem data dan AI. "
                    "Kalau targetnya Android, tetap Kotlin dulu.",
                    font(40)) + 36
    y = user_bubble(img, d, 1032, y, "Oke, buatkan jadwal gabungannya.",
                    font(40)) + 32
    text(d, (48, y), "amane sedang mengetik…", font(38), ACCENT)
    input_bar(img, d)
    return img


# ---------------------------------------------------------------- 04: buat grup
def screen_create_group():
    img = base_canvas()
    d = ImageDraw.Draw(img)
    status_bar(d)
    topbar_glass(img, d)
    d = ImageDraw.Draw(img)
    back_arrow(d, 48, 128)
    text(d, (112, 112), "Buat Grup Muse", font(58, bold=True))
    text_block(d, 48, 252,
               "Anggota grup menjawab bergiliran, satu per satu. Satu akun "
               "aktif dalam satu waktu, jadi jawaban muncul berurutan, bukan "
               "bersamaan.",
               font(38), 984, color=SECONDARY)
    # kolom nama grup (kaca, garis tepi)
    glass(img, [48, 470, 1032, 566], radius=28)
    d = ImageDraw.Draw(img)
    text(d, (84, 496), "Nama grup (mis. Tim Riset)", font(40), SECONDARY)
    text(d, (48, 612), "Tambah anggota (2 dipilih):", font(44, bold=True))

    rows = [
        ("amane", AVATAR_COLORS[0], "M", "Sisa token: 99% • Exp 08 Des 21:40", True),
        ("museku", AVATAR_COLORS[1], "M", "Sisa token: 87% • Exp 08 Des 19:02", True),
        ("kamu-ai", AVATAR_COLORS[3], "K", "Sisa token: — • Exp 07 Des 18:20", False),
    ]
    y = 700
    for name, color, init, sub, checked in rows:
        # checkbox kaca — digambar di overlay supaya alpha terkomposit
        # dengan benar (gambar langsung di kanvas RGBA akan jadi putih solid
        # saat di-convert ke RGB).
        overlay = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        od = ImageDraw.Draw(overlay)
        od.rounded_rectangle([48, y + 8, 100, y + 60], radius=10,
                             fill=ACCENT + (255,) if checked else (255, 255, 255, 18),
                             outline=ACCENT + (255,) if checked else (255, 255, 255, 90),
                             width=3)
        img.alpha_composite(overlay)
        d = ImageDraw.Draw(img)
        if checked:
            d.text((58, y + 12), "✓", font=font(36, bold=True), fill=BASE + (255,))
        avatar(d, 172, y + 34, 52, color, init, 48)
        text(d, (248, y - 6), name, font(44, bold=True))
        text(d, (248, y + 52), sub, font(34), SECONDARY)
        y += 150
    # tombol bawah (panel kaca)
    glass(img, [0, 1608, W, H], radius=0, strong=True)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([48, 1652, 800, 1752], radius=50, fill=ACCENT + (255,))
    f = font(42, bold=True)
    t = "Buat grup (2)"
    d.text((424 - d.textlength(t, font=f) / 2, 1680), t, font=f, fill=BASE + (255,))
    d.rounded_rectangle([824, 1652, 1032, 1752], radius=50,
                        outline=ACCENT + (255,), width=3)
    f2 = font(42)
    t2 = "Batal"
    d.text((928 - d.textlength(t2, font=f2) / 2, 1680), t2, font=f2,
           fill=ACCENT + (255,))
    return img


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, fn in [
        ("01-chat-list", screen_chat_list),
        ("02-chat", screen_chat),
        ("03-group-chat", screen_group),
        ("04-create-group", screen_create_group),
    ]:
        img = fn().convert("RGB")
        path = os.path.join(OUT, f"{name}.png")
        img.save(path)
        print("saved", path, img.size)


if __name__ == "__main__":
    main()
