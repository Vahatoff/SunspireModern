#!/usr/bin/env python3
"""
Sunspire Modern Resource Pack & Model Generator.
Generates 4 distinct modern MBT models + Blockbench .bbmodel files + unified
Minecraft 26.3 resource pack (sunspire_modern_resourcepack.zip):
  - t90m       : T-90M "Proryv" (olive 4BO, Relikt ERA, Kord RWS, 125mm 2A46M-5)
  - leopard2a6m: Leopard 2A6M CAN (NATO khaki-olive + Barracuda camo net, arrowhead wedges, slat cages, 120mm L/55)
  - m1a1       : M1A1 Abrams (urban tactical graphite gray, wide slab skirts, bustle rack, 120mm M256)
  - raamsagol  : Ra'am Sagol / Merkava Mk.3D (IDF Sinai gray-olive + tan canvas, front engine, rear turret, chain curtain)

Uses real colors & texture patterns sampled from ref_tanks/ into crisp 256x256 atlases.
Coordinate convention in JSON:
  Front = -Z (North), Rear = +Z (South), Right = +X (East), Left = -X (West), Up = +Y
  Scale: 4.0 JSON units = 1.0 block (used with ItemDisplay scale = 4.0f), pivot (8, 8, 8).
  All element vertices strictly inside [-15.99, +31.99].
"""

import base64
import json
import math
import os
import shutil
import struct
import subprocess
import uuid
import zipfile
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REF_DIR = os.path.join(ROOT, "ref_tanks")
REF_AIR_DIR = os.path.join(ROOT, "ref_aircraft")
REF_SUP_DIR = os.path.join(ROOT, "ref_support")
MODELS_DIR = os.path.join(ROOT, "models")
RP_DIR = os.path.join(ROOT, "resourcepack")

if os.path.exists(RP_DIR):
    shutil.rmtree(RP_DIR)

TEX_DIR_NS = os.path.join(RP_DIR, "assets", "sunspire", "textures", "item")
for d in (MODELS_DIR, TEX_DIR_NS):
    os.makedirs(d, exist_ok=True)

TEX_W = 256
TEX_H = 256


def load_patch_rgb(rel_path: str, w: int = 64, h: int = 64, crop_expr: str | None = None,
                   base_dir: str | None = None) -> list[tuple[int, int, int]]:
    full = os.path.join(base_dir or REF_DIR, rel_path)
    vf = f"{crop_expr},scale={w}:{h}" if crop_expr else f"scale={w}:{h}"
    cmd = [
        "ffmpeg", "-v", "error", "-y", "-i", full,
        "-vf", vf, "-f", "rawvideo", "-pix_fmt", "rgb24", "-"
    ]
    raw = subprocess.check_output(cmd)
    return [(raw[i], raw[i + 1], raw[i + 2]) for i in range(0, len(raw), 3)]


def clamp_rgb(r: float, g: float, b: float) -> tuple[int, int, int]:
    return (max(0, min(255, int(r))), max(0, min(255, int(g))), max(0, min(255, int(b))))


def scale_rgb(c: tuple[int, int, int], mul: float, add: int = 0) -> tuple[int, int, int]:
    return clamp_rgb(c[0] * mul + add, c[1] * mul + add, c[2] * mul + add)


class TextureAtlas:
    """256x256 structured military texture atlas with bevel panels, real pattern overlays & wreck baking."""

    def __init__(self, base_rgb: tuple[int, int, int], w: int = TEX_W, h: int = TEX_H):
        self.w = w
        self.h = h
        r, g, b = base_rgb
        self.buf = bytearray([r, g, b, 255] * (w * h))
        self.regions: dict[str, tuple[int, int, int, int]] = {}

    def put(self, x: int, y: int, r: int, g: int, b: int, a: int = 255) -> None:
        if 0 <= x < self.w and 0 <= y < self.h:
            i = (y * self.w + x) * 4
            self.buf[i] = max(0, min(255, r))
            self.buf[i + 1] = max(0, min(255, g))
            self.buf[i + 2] = max(0, min(255, b))
            self.buf[i + 3] = max(0, min(255, a))

    def fill_rect(self, x0: int, y0: int, w: int, h: int, rgb: tuple[int, int, int]) -> None:
        r, g, b = rgb
        for y in range(y0, y0 + h):
            for x in range(x0, x0 + w):
                self.put(x, y, r, g, b)

    def draw_bevel_panel(
        self,
        name: str,
        x0: int,
        y0: int,
        w: int,
        h: int,
        base: tuple[int, int, int],
        border_hi: tuple[int, int, int] | None = None,
        border_lo: tuple[int, int, int] | None = None,
        rivets: bool = True,
        seams: int = 0,
        patch: list[tuple[int, int, int]] | None = None,
        patch_blend: float = 0.0,
    ) -> None:
        if border_hi is None:
            border_hi = scale_rgb(base, 1.24, 6)
        if border_lo is None:
            border_lo = scale_rgb(base, 0.68, -3)

        self.fill_rect(x0, y0, w, h, base)
        for py in range(h):
            for px in range(w):
                x = x0 + px
                y = y0 + py
                delta = ((x * 13 + y * 29) % 5) - 2
                if patch is not None and patch_blend > 0.0:
                    pr, pg, pb = patch[py * w + px]
                    r = base[0] * (1.0 - patch_blend) + pr * patch_blend + delta
                    g = base[1] * (1.0 - patch_blend) + pg * patch_blend + delta
                    b = base[2] * (1.0 - patch_blend) + pb * patch_blend + delta
                    self.put(x, y, *clamp_rgb(r, g, b))
                else:
                    self.put(x, y, *clamp_rgb(base[0] + delta, base[1] + delta, base[2] + delta))

        for x in range(x0, x0 + w):
            self.put(x, y0, *border_hi)
            self.put(x, y0 + 1, *((c + b) // 2 for c, b in zip(base, border_hi)))
            self.put(x, y0 + h - 1, *border_lo)
        for y in range(y0, y0 + h):
            self.put(x0, y, *border_hi)
            self.put(x0 + w - 1, y, *border_lo)

        if seams > 1:
            step = w // seams
            for s in range(1, seams):
                sx = x0 + s * step
                for y in range(y0 + 1, y0 + h - 1):
                    self.put(sx, y, *border_lo)
                    if sx + 1 < x0 + w - 1:
                        self.put(sx + 1, y, *border_hi)

        if rivets and w >= 16 and h >= 16:
            riv_col = tuple(min(255, c + 18) for c in border_hi)
            for rx in (x0 + 3, x0 + w - 4):
                for ry in (y0 + 3, y0 + h - 4):
                    self.put(rx, ry, *riv_col)
                    self.put(rx + 1, ry + 1, *border_lo)
        self.regions[name] = (x0, y0, x0 + w, y0 + h)

    def draw_common_rows(self, main_base: tuple[int, int, int], wheel_rgb: tuple[int, int, int],
                         tire_rgb: tuple[int, int, int] = (28, 29, 28),
                         optic_rgb: tuple[int, int, int] = (28, 118, 148),
                         accent_rgb: tuple[int, int, int] | None = None,
                         accent_patch: list[tuple[int, int, int]] | None = None,
                         accent_blend: float = 0.0) -> None:
        # Row 2: gunmetal, steel_bright, rubber_tire, wheel_hub
        self.draw_bevel_panel("gunmetal", 0, 128, 64, 64, (45, 48, 50), (66, 70, 73), (26, 28, 30), rivets=False)
        self.draw_bevel_panel("steel_bright", 64, 128, 64, 64, (132, 138, 142), (168, 174, 178), (82, 87, 90), rivets=False, seams=2)
        self.draw_bevel_panel("rubber_tire", 128, 128, 64, 64, tire_rgb, scale_rgb(tire_rgb, 1.35), scale_rgb(tire_rgb, 0.55), rivets=False)
        self.draw_bevel_panel("wheel_hub", 192, 128, 64, 64, wheel_rgb, rivets=True)

        # Row 3: engine_vent, optic, headlight, slat_armor / accent
        self.fill_rect(0, 192, 64, 64, scale_rgb(main_base, 0.72))
        for y in range(195, 253, 4):
            for x in range(3, 61):
                self.put(x, y, 16, 18, 15)
                self.put(x, y + 1, 23, 25, 21)
                self.put(x, y + 2, *scale_rgb(main_base, 1.05))
        self.regions["engine_vent"] = (0, 192, 64, 256)

        self.draw_bevel_panel("optic", 64, 192, 64, 64, optic_rgb, scale_rgb(optic_rgb, 1.65, 20), scale_rgb(optic_rgb, 0.52), rivets=False)
        for i in range(10, 46):
            self.put(64 + i, 192 + 54 - i, 185, 244, 255)
            self.put(64 + i + 1, 192 + 54 - i, 135, 218, 244)
        self.regions["optic"] = (64, 192, 128, 256)

        self.draw_bevel_panel("headlight", 128, 192, 64, 64, (238, 216, 145), (255, 246, 205), (165, 138, 68), rivets=False)
        acc = accent_rgb if accent_rgb is not None else scale_rgb(main_base, 0.85)
        self.draw_bevel_panel("slat_armor", 192, 192, 64, 64, acc, rivets=False, seams=4, patch=accent_patch, patch_blend=accent_blend)

    def uv(self, name: str, pad: float = 1.0) -> list[float]:
        x0, y0, x1, y1 = self.regions[name]
        s = 16.0 / self.w
        return [
            round((x0 + pad) * s, 4),
            round((y0 + pad) * s, 4),
            round((x1 - pad) * s, 4),
            round((y1 - pad) * s, 4),
        ]

    def write_png(self, path: str, buf_override: bytearray | None = None) -> None:
        src = buf_override if buf_override is not None else self.buf
        raw = bytearray()
        row_bytes = self.w * 4
        for y in range(self.h):
            raw.append(0)
            start = y * row_bytes
            raw.extend(src[start : start + row_bytes])

        def chunk(tag: bytes, data: bytes) -> bytes:
            return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

        ihdr = struct.pack(">IIBBBBB", self.w, self.h, 8, 6, 0, 0, 0)
        idat = zlib.compress(bytes(raw), 9)
        with open(path, "wb") as f:
            f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b""))

    def make_wreck_buffer(self) -> bytearray:
        out = bytearray(len(self.buf))
        for y in range(self.h):
            for x in range(self.w):
                i = (y * self.w + x) * 4
                r, g, b, a = self.buf[i], self.buf[i + 1], self.buf[i + 2], self.buf[i + 3]
                lum = int(0.299 * r + 0.587 * g + 0.114 * b)
                scorch = ((x * 17 + y * 31) ^ (x * y)) & 15
                dark = max(12, min(68, int(lum * 0.34) - 4 + (scorch % 9)))
                rust_shift = 8 if (scorch > 10) else 2
                out[i] = min(82, dark + rust_shift)
                out[i + 1] = max(10, dark - 1)
                out[i + 2] = max(10, dark - 3)
                out[i + 3] = a
        return out


def build_t90m_atlas() -> TextureAtlas:
    atlas = TextureAtlas((69, 80, 52))
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (84, 98, 63), (102, 117, 78), (58, 68, 43), rivets=True, seams=2)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (69, 82, 52), (86, 100, 66), (47, 57, 35), rivets=True, seams=2)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (53, 63, 40), (68, 80, 52), (35, 42, 26), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (44, 51, 34), (55, 64, 43), (28, 33, 21), rivets=False)

    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (74, 88, 56), (95, 111, 73), (42, 50, 31), rivets=True, seams=2)
    for x in range(0, 64):
        atlas.put(x, 64 + 31, 40, 48, 30)
        atlas.put(x, 64 + 32, 95, 111, 73)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (33, 35, 32), (46, 48, 44), (20, 21, 19), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (75, 88, 57), (96, 110, 74), (48, 58, 36), rivets=False, seams=4)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (62, 74, 46), (82, 96, 62), (39, 47, 29), rivets=False)
    for rx in (192 + 18, 192 + 44):
        for y in range(64, 128):
            atlas.put(rx, y, 42, 50, 31)
            atlas.put(rx + 1, y, 88, 102, 68)
    atlas.draw_common_rows((69, 82, 52), (78, 92, 59))
    return atlas


def build_leopard_atlas() -> TextureAtlas:
    # Real textures from leopard-2a6m-can-mwt-tank-battles.zip
    hull_patch = load_patch_rgb("leopard/textures/Leopard2A6MC2_Hull_A_Green.png", 64, 64, "crop=512:512:512:512")
    turret_patch = load_patch_rgb("leopard/textures/Leopard2A6MC2_Turret_A_Green.png", 64, 64, "crop=512:512:512:512")
    cloth_patch = load_patch_rgb("leopard/textures/TankCloth_A.png", 64, 64, "crop=512:512:0:0")
    track_patch = load_patch_rgb("leopard/textures/Leopard2A4_track_A.png", 64, 64)

    # Canadian olive-khaki palette matched to Leopard2A6MC2_*_Green.png
    base = (80, 75, 58)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (94, 88, 67), rivets=True, seams=2, patch=turret_patch, patch_blend=0.22)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (78, 73, 56), rivets=True, seams=2, patch=hull_patch, patch_blend=0.22)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (60, 56, 44), rivets=True, patch=hull_patch, patch_blend=0.18)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (46, 43, 35), rivets=False)

    # Row 1: Barracuda thermal camo net ("era_tile"), rubber skirt, L/55 barrel with camo net wrap, cage slat
    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (76, 84, 46), (112, 118, 68), (42, 46, 26), rivets=False, seams=2, patch=cloth_patch, patch_blend=0.72)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (36, 36, 33), (50, 50, 46), (22, 22, 20), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (82, 85, 55), (108, 112, 72), (50, 52, 34), rivets=False, seams=4, patch=cloth_patch, patch_blend=0.45)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (70, 66, 52), rivets=True, seams=2)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(84, 79, 60),
        tire_rgb=(36, 36, 34),
        optic_rgb=(36, 132, 92),  # green-emerald German EMES-15 optics
        accent_rgb=(64, 61, 48),
        accent_patch=track_patch,
        accent_blend=0.25,
    )
    return atlas


def build_abrams_atlas() -> TextureAtlas:
    # Real texture from m1a1-abrams.zip (tactical charcoal / urban graphite gray)
    ab_patch = load_patch_rgb("abrams/textures/m1a1_02___Default_BaseColor.png", 64, 64, "crop=512:512:256:256")

    base = (76, 77, 79)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (96, 97, 99), (120, 122, 124), (66, 67, 69), rivets=True, seams=2, patch=ab_patch, patch_blend=0.18)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (76, 77, 79), (98, 100, 102), (52, 53, 55), rivets=True, seams=2, patch=ab_patch, patch_blend=0.20)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (54, 55, 57), (72, 74, 76), (35, 36, 38), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (40, 41, 43), (54, 55, 58), (24, 25, 27), rivets=False)

    # Side heavy ballistic skirts + CIP thermal panel ("era_tile" reused as armored skirt module), dark rubber, gun tube, stowage rack
    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (68, 70, 73), (92, 95, 99), (42, 43, 45), rivets=True, seams=2)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (32, 33, 35), (46, 48, 50), (18, 19, 20), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (82, 84, 86), (105, 107, 110), (54, 55, 57), rivets=False, seams=4)
    # Tan/amber ammo box / stowage panel accent on bustle
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (132, 118, 86), (160, 145, 108), (88, 78, 55), rivets=True)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(84, 85, 88),
        tire_rgb=(30, 31, 33),
        optic_rgb=(30, 96, 168),  # Sapphire blue Abrams GPS lens
        accent_rgb=(58, 60, 63),
    )
    return atlas


def build_raam_atlas() -> TextureAtlas:
    # Real textures from raam-sagol-mbt.zip (Sinai gray-olive + tan canvas)
    body_patch = load_patch_rgb("raam/textures/merkava_mk_3d_body_c_i.jpeg", 64, 64, "crop=320:320:64:64")
    turret_patch = load_patch_rgb("raam/textures/merkava_mk_3_raam_segol_turret_c_isr_camo_green.jpeg", 64, 64, "crop=320:320:512:512")
    canvas_patch = load_patch_rgb("raam/textures/merkava_mk_3_raam_segol_turret_c_isr_camo_green.jpeg", 64, 64, "crop=320:320:80:680")
    track_patch = load_patch_rgb("raam/textures/us_merkava_mk_1_track_c.jpeg", 64, 64)

    base = (82, 85, 73)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (98, 101, 86), (118, 122, 105), (66, 68, 58), rivets=True, seams=2, patch=turret_patch, patch_blend=0.22)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (82, 85, 73), (102, 105, 91), (55, 57, 48), rivets=True, seams=2, patch=body_patch, patch_blend=0.22)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (61, 63, 55), (78, 80, 70), (40, 42, 36), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (49, 48, 42), (62, 60, 53), (31, 30, 26), rivets=False)

    # Signature Israeli tan canvas tarp / basket ("era_tile"), heavy armored skirt, gun sleeve, sand stowage pack
    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (144, 129, 88), (170, 155, 110), (96, 85, 56), rivets=False, seams=2, patch=canvas_patch, patch_blend=0.55)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (64, 66, 56), (82, 85, 72), (40, 42, 35), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (86, 88, 76), (108, 110, 96), (56, 58, 49), rivets=False, seams=4)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (132, 118, 82), rivets=True)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(88, 89, 76),
        tire_rgb=(44, 40, 35),
        optic_rgb=(176, 118, 32),  # Amber-gold IDF laser/thermal optics
        accent_rgb=(74, 70, 60),
        accent_patch=track_patch,
        accent_blend=0.25,
    )
    return atlas


class ModelBuilder:
    def __init__(self, atlas: TextureAtlas, scale_u: float = 4.0):
        self.atlas = atlas
        self.su = scale_u
        self.elements: list[dict] = []

    def _m_to_j(self, x: float, y: float, z: float, origin_m: tuple[float, float, float]) -> tuple[float, float, float]:
        ox, oy, oz = origin_m
        return (8.0 + (x - ox) * self.su, 8.0 + (y - oy) * self.su, 8.0 + (z - oz) * self.su)

    def box(
        self,
        name: str,
        x0: float, y0: float, z0: float,
        x1: float, y1: float, z1: float,
        origin_m: tuple[float, float, float],
        tex: str = "armor_mid",
        face_tex: dict[str, str] | None = None,
        rot_axis: str | None = None,
        rot_angle: float = 0.0,
        rot_pivot_m: tuple[float, float, float] | None = None,
    ) -> None:
        fx, fy, fz = self._m_to_j(min(x0, x1), min(y0, y1), min(z0, z1), origin_m)
        tx, ty, tz = self._m_to_j(max(x0, x1), max(y0, y1), max(z0, z1), origin_m)

        for val in (fx, fy, fz, tx, ty, tz):
            if val < -15.99 or val > 31.99:
                raise ValueError(f"Element '{name}' out of MC [-16, 32] bounds: {fx, fy, fz} -> {tx, ty, tz}")

        ft = face_tex or {}
        faces = {}
        for face in ("north", "east", "south", "west", "up", "down"):
            faces[face] = {"uv": self.atlas.uv(ft.get(face, tex)), "texture": "#0"}

        el: dict = {
            "name": name,
            "from": [round(fx, 4), round(fy, 4), round(fz, 4)],
            "to": [round(tx, 4), round(ty, 4), round(tz, 4)],
            "faces": faces,
        }
        if rot_axis and abs(rot_angle) > 0.01:
            rp = rot_pivot_m if rot_pivot_m is not None else ((x0 + x1) * 0.5, (y0 + y1) * 0.5, (z0 + z1) * 0.5)
            px, py, pz = self._m_to_j(rp[0], rp[1], rp[2], origin_m)
            el["rotation"] = {
                "angle": rot_angle,
                "axis": rot_axis,
                "origin": [round(px, 4), round(py, 4), round(pz, 4)],
            }
        self.elements.append(el)

    def oct_prism_z(self, name: str, cx: float, cy: float, radius: float, z0: float, z1: float,
                    origin_m: tuple[float, float, float], tex: str = "barrel_olive", end_tex: str | None = None) -> None:
        w = radius * 0.4142
        r = radius
        ft = {"north": end_tex, "south": end_tex} if end_tex else None
        for idx, (hx, hy, axis, ang) in enumerate(((w, r, None, 0.0), (r, w, None, 0.0), (w, r, "z", 45.0), (w, r, "z", -45.0))):
            self.box(f"{name}_o{idx}", cx - hx, cy - hy, z0, cx + hx, cy + hy, z1, origin_m,
                     tex=tex, face_tex=ft, rot_axis=axis, rot_angle=ang, rot_pivot_m=(cx, cy, (z0 + z1) * 0.5))

    def oct_prism_x(self, name: str, x0: float, x1: float, cy: float, cz: float, radius: float,
                    origin_m: tuple[float, float, float], tex: str = "fuel_drum") -> None:
        w = radius * 0.4142
        r = radius
        for idx, (hy, hz, axis, ang) in enumerate(((w, r, None, 0.0), (r, w, None, 0.0), (w, r, "x", 45.0), (w, r, "x", -45.0))):
            self.box(f"{name}_ox{idx}", x0, cy - hy, cz - hz, x1, cy + hy, cz + hz, origin_m,
                     tex=tex, rot_axis=axis, rot_angle=ang, rot_pivot_m=((x0 + x1) * 0.5, cy, cz))


# ==============================================================================
# 1. T-90M "PRORYV"
# ==============================================================================
def build_t90m_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("hull_tub", -1.06, 0.42, -1.80, 1.06, 1.32, 3.05, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.10, 1.24, -1.85, 1.10, 1.38, 3.15, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.06, side * 1.68), 1.08, -3.15,
               max(side * 1.06, side * 1.68), 1.38, 3.15, O, tex="armor_mid")

    mb.box("front_upper_glacis", -1.08, 1.12, -3.48, 1.08, 1.28, -1.80, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.28, -1.85))
    mb.box("front_lower_glacis", -1.06, 0.42, -3.45, 1.06, 0.60, -2.50, O, tex="armor_dark",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.50))
    mb.box("front_glacis_core", -1.04, 0.56, -2.55, 1.04, 0.96, -1.78, O, tex="armor_hull_low")
    for d in (0.58, 1.20):
        zc = -1.85 - d
        y_top = 1.28 - 0.4142 * d
        for col, xc in enumerate((-0.68, 0.0, 0.68)):
            mb.box(f"front_era_{col}_{int(d*10)}", xc - 0.30, y_top - 0.02, zc - 0.27,
                   xc + 0.30, y_top + 0.11, zc + 0.27, O, tex="era_tile",
                   rot_axis="x", rot_angle=-22.5, rot_pivot_m=(xc, y_top + 0.05, zc))

    mb.box("front_mudflap", -1.08, 0.50, -3.55, 1.08, 0.68, -3.44, O, tex="rubber_skirt")
    for sx in (-1.0, 1.0):
        mb.box(f"tow_hook_{sx}", sx * 0.85 - 0.08, 0.48, -3.62, sx * 0.85 + 0.08, 0.62, -3.38, O, tex="gunmetal")
        mb.box(f"fender_flared_{sx}", sx * 1.36 - 0.35, 1.14, -3.55, sx * 1.36 + 0.35, 1.28, -2.95,
               O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(sx * 1.36, 1.22, -3.00))
        mb.box(f"headlight_case_{sx}", sx * 1.22 - 0.11, 1.16, -3.22, sx * 1.22 + 0.11, 1.34, -3.00,
               O, tex="armor_dark", face_tex={"north": "headlight"})

    mb.box("driver_hood", -0.35, 1.32, -2.25, 0.35, 1.48, -1.78, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("driver_hatch", -0.32, 1.36, -1.78, 0.32, 1.44, -1.18, O, tex="armor_mid")

    for side in (-1, 1):
        xs, xo = side * 1.69, side * 1.84
        x_min, x_max = min(xs, xo), max(xs, xo)
        mb.box(f"side_fender_{side}", min(side * 1.05, side * 1.80), 1.24, -3.15, max(side * 1.05, side * 1.80), 1.38, 3.12, O, tex="armor_mid")
        mb.box(f"side_skirt_front_{side}", min(side * 1.65, side * 1.80), 0.78, -3.10, max(side * 1.65, side * 1.80), 1.26, -2.30, O, tex="rubber_skirt")
        for k in range(7):
            z0 = -2.25 + k * 0.72
            mb.box(f"side_era_{side}_{k}", x_min, 0.66, z0, x_max, 1.26, z0 + 0.66, O, tex="era_tile")
        mb.box(f"side_rubber_lip_{side}", min(side * 1.68, side * 1.76), 0.56, -2.25, max(side * 1.68, side * 1.76), 0.68, 2.85, O, tex="rubber_skirt")
        mb.box(f"side_slat_{side}", x_min, 0.72, 2.80, x_max, 1.28, 3.45, O, tex="slat_armor")

    mb.box("engine_deck", -1.10, 1.32, 1.25, 1.10, 1.46, 3.18, O, tex="armor_mid", face_tex={"up": "engine_vent"})
    mb.box("engine_grille_left", -0.92, 1.45, 1.70, -0.15, 1.50, 2.85, O, tex="engine_vent")
    mb.box("engine_grille_right", 0.15, 1.45, 1.70, 0.92, 1.50, 2.85, O, tex="engine_vent")
    mb.box("exhaust_shroud", -1.78, 1.06, 2.10, -1.50, 1.26, 2.95, O, tex="gunmetal")
    mb.box("rear_plate", -1.35, 0.65, 3.05, 1.35, 1.36, 3.38, O, tex="slat_armor", rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 1.00, 3.22))
    mb.oct_prism_x("fuel_drum_L", -1.15, -0.12, 1.44, 3.42, 0.28, O, tex="fuel_drum")
    mb.oct_prism_x("fuel_drum_R", 0.12, 1.15, 1.44, 3.42, 0.28, O, tex="fuel_drum")
    mb.box("rear_log", -1.30, 0.94, 3.40, 1.30, 1.14, 3.60, O, tex="armor_dark")
    return mb.elements


def build_t90m_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.05, 1.36, -1.05, 1.05, 1.48, 1.05, O, tex="armor_hull_low")
    mb.box("turret_core", -1.25, 1.46, -1.10, 1.25, 2.12, 1.18, O, tex="armor_mid")
    mb.box("turret_roof", -1.18, 2.10, -0.95, 1.18, 2.22, 1.12, O, tex="armor_light")

    for side in (-1, 1):
        mb.box(f"turret_wedge_in_{side}", side * 0.85 - 0.56, 1.48, -1.92, side * 0.85 + 0.56, 2.08, -0.95,
               O, tex="era_tile", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 0.85, 1.78, -1.45))
        mb.box(f"turret_wedge_out_{side}", side * 1.34 - 0.34, 1.48, -1.38, side * 1.34 + 0.34, 2.06, 0.65,
               O, tex="era_tile", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 1.34, 1.77, -0.40))
        mb.box(f"turret_side_pack_{side}", side * 1.56 - 0.16, 1.52, -0.45, side * 1.56 + 0.16, 2.04, 1.35, O, tex="armor_dark")
        mb.box(f"turret_stow_{side}", side * 1.42 - 0.16, 1.55, 0.70, side * 1.42 + 0.16, 2.02, 1.85, O, tex="armor_mid")

    mb.box("turret_front_slope", -0.90, 1.98, -1.78, 0.90, 2.16, -0.82, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 2.16, -0.82))

    mb.box("turret_bustle", -1.16, 1.56, 1.15, 1.16, 2.18, 2.38, O, tex="armor_light")
    mb.box("turret_bustle_cage_back", -1.32, 1.50, 2.38, 1.32, 2.20, 2.54, O, tex="slat_armor")
    for side in (-1, 1):
        mb.box(f"turret_bustle_cage_side_{side}", side * 1.34 - 0.08, 1.50, 1.25, side * 1.34 + 0.08, 2.18, 2.52, O, tex="slat_armor")

    mb.box("sosna_u_housing", 0.42, 2.20, -1.08, 0.88, 2.58, -0.52, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("sosna_u_hood", 0.38, 2.54, -1.14, 0.92, 2.64, -0.48, O, tex="armor_dark")
    mb.box("pkpan_base", -0.78, 2.20, -0.18, -0.28, 2.48, 0.32, O, tex="armor_mid")
    mb.box("pkpan_head", -0.72, 2.48, -0.12, -0.34, 2.80, 0.26, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("cmd_cupola", -0.88, 2.18, -0.68, -0.22, 2.34, 0.02, O, tex="armor_dark")
    mb.box("gunner_hatch", 0.25, 2.18, -0.32, 0.92, 2.32, 0.34, O, tex="armor_dark")

    mb.box("rws_mount", 0.28, 2.22, 0.38, 0.62, 2.56, 0.72, O, tex="armor_dark")
    mb.box("rws_receiver", 0.34, 2.56, 0.12, 0.56, 2.78, 0.82, O, tex="gunmetal")
    mb.box("rws_ammo_box", 0.56, 2.52, 0.35, 0.78, 2.74, 0.68, O, tex="armor_light")
    mb.box("rws_barrel", 0.42, 2.64, -0.92, 0.48, 2.70, 0.12, O, tex="gunmetal")
    mb.box("rws_optic", 0.18, 2.56, 0.28, 0.34, 2.74, 0.56, O, tex="armor_mid", face_tex={"north": "optic"})

    for side in (-1, 1):
        for row in range(2):
            for tube in range(3):
                tx = side * (1.58 + tube * 0.09)
                ty = 1.62 + row * 0.14
                tz = -0.78 + tube * 0.15
                mb.box(f"smoke_tube_{side}_{row}_{tube}", tx - 0.045, ty - 0.045, tz - 0.18,
                       tx + 0.045, ty + 0.045, tz + 0.10, O, tex="gunmetal",
                       rot_axis="x", rot_angle=22.5, rot_pivot_m=(tx, ty, tz))

    mb.box("snorkel_tube", -0.85, 2.18, 1.30, -0.60, 2.42, 2.32, O, tex="armor_dark")
    mb.box("antenna_base", -0.98, 2.18, 1.12, -0.84, 2.42, 1.26, O, tex="gunmetal")
    mb.box("antenna_mast", -0.93, 2.42, 1.17, -0.89, 3.85, 1.21, O, tex="gunmetal")
    return mb.elements


def build_gun_generic(atlas: TextureAtlas, length: float = 5.62, radius: float = 0.130,
                      evac_z0: float = -3.20, evac_z1: float = -2.35, tex_sleeve: str = "barrel_olive",
                      mantlet_w: float = 0.34, mantlet_h: float = 0.26, has_mrs: bool = True) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.box("gun_mantlet", -mantlet_w, -mantlet_h, -0.48, mantlet_w, mantlet_h, 0.44, O, tex="armor_dark")
    mb.box("gun_collar", -0.20, -0.20, -0.86, 0.20, 0.20, -0.44, O, tex="rubber_skirt")
    mb.oct_prism_z("barrel_rear", 0.0, 0.0, radius + 0.008, evac_z1, -0.82, O, tex=tex_sleeve)
    mb.oct_prism_z("bore_evacuator", 0.0, 0.0, radius + 0.055, evac_z0, evac_z1, O, tex="armor_light")
    mb.oct_prism_z("barrel_mid", 0.0, 0.0, radius, -(length - 0.36), evac_z0, O, tex=tex_sleeve)
    mb.oct_prism_z("barrel_muzzle", 0.0, 0.0, radius + 0.015, -length, -(length - 0.36), O, tex="gunmetal", end_tex="rubber_tire")
    for idx, zr in enumerate((evac_z1 + 0.7, evac_z0 - 0.7, -(length - 0.9))):
        mb.oct_prism_z(f"barrel_band_{idx}", 0.0, 0.0, radius + 0.014, zr - 0.06, zr + 0.06, O, tex="gunmetal")
    if has_mrs:
        mb.box("muzzle_ref_sensor", -0.025, radius - 0.01, -(length - 0.08), 0.025, radius + 0.16, -(length - 0.16), O, tex="gunmetal")
    return mb.elements


# ==============================================================================
# 2. LEOPARD 2A6M CAN
# ==============================================================================
def build_leopard_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    # Longer NATO chassis (-3.65 .. +3.45)
    mb.box("hull_tub", -1.12, 0.42, -1.95, 1.12, 1.32, 3.28, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.16, 1.24, -2.00, 1.16, 1.40, 3.35, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.10, side * 1.74), 1.08, -3.30,
               max(side * 1.10, side * 1.74), 1.38, 3.35, O, tex="armor_mid")

    # Sharp steep Leopard 2A6 upper & lower glacis + front add-on armor beak
    mb.box("front_upper_glacis", -1.14, 1.14, -3.65, 1.14, 1.30, -1.95, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.30, -1.95))
    mb.box("front_lower_glacis", -1.12, 0.44, -3.62, 1.12, 0.62, -2.65, O, tex="armor_dark",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.65))
    mb.box("front_core", -1.08, 0.56, -2.72, 1.08, 0.96, -1.90, O, tex="armor_hull_low")
    # Spare track rack mounted across nose
    mb.box("front_spare_tracks", -0.78, 0.64, -3.54, 0.78, 0.90, -3.38, O, tex="gunmetal",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 0.77, -3.46))

    for sx in (-1.0, 1.0):
        mb.box(f"fender_front_{sx}", sx * 1.42 - 0.34, 1.14, -3.68, sx * 1.42 + 0.34, 1.30, -3.10,
               O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(sx * 1.42, 1.22, -3.12))
        mb.box(f"headlight_{sx}", sx * 1.36 - 0.10, 1.18, -3.32, sx * 1.36 + 0.10, 1.36, -3.12,
               O, tex="armor_dark", face_tex={"north": "headlight"})

    # Offset right driver hatch & optics
    mb.box("driver_hood", 0.36, 1.34, -2.35, 0.88, 1.48, -1.88, O, tex="armor_light", face_tex={"north": "optic"})

    # Heavy Leopard side skirts + Barracuda camo blankets + rear slat armor cages
    for side in (-1, 1):
        xs, xo = side * 1.74, side * 1.90
        x_min, x_max = min(xs, xo), max(xs, xo)
        mb.box(f"side_fender_{side}", min(side * 1.12, side * 1.84), 1.26, -3.30, max(side * 1.12, side * 1.84), 1.40, 3.35, O, tex="armor_mid")
        for k in range(3):
            z0 = -3.15 + k * 0.78
            mb.box(f"heavy_front_skirt_{side}_{k}", x_min - 0.03, 0.56, z0, x_max + 0.03, 1.28, z0 + 0.72, O, tex="armor_light")
        for k in range(4):
            z0 = -0.80 + k * 0.78
            mb.box(f"mid_skirt_{side}_{k}", x_min, 0.62, z0, x_max, 1.28, z0 + 0.72, O, tex="era_tile")  # Barracuda camo cover!
        mb.box(f"rear_slat_cage_{side}", x_min - 0.04, 0.68, 2.35, x_max + 0.04, 1.32, 3.55, O, tex="slat_armor")

    # Raised MTU engine deck + dual round fan grilles + rear slat armor
    mb.box("engine_deck", -1.16, 1.36, 1.35, 1.16, 1.56, 3.35, O, tex="armor_mid", face_tex={"up": "engine_vent"})
    mb.box("grille_L", -0.95, 1.54, 1.75, -0.15, 1.60, 2.95, O, tex="engine_vent")
    mb.box("grille_R", 0.15, 1.54, 1.75, 0.95, 1.60, 2.95, O, tex="engine_vent")
    mb.box("rear_plate", -1.42, 0.58, 3.28, 1.42, 1.46, 3.52, O, tex="armor_dark")
    mb.box("rear_slat_back", -1.65, 0.68, 3.52, 1.65, 1.42, 3.68, O, tex="slat_armor")
    return mb.elements


def build_leopard_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.08, 1.38, -1.05, 1.08, 1.50, 1.05, O, tex="armor_hull_low")
    mb.box("turret_core", -1.32, 1.48, -1.08, 1.32, 2.18, 1.25, O, tex="armor_mid")
    mb.box("turret_roof", -1.24, 2.16, -0.92, 1.24, 2.28, 1.15, O, tex="armor_light")

    # Iconic sharp Leopard 2A6 arrowhead wedge cheeks (two steep angled front modules)
    for side in (-1, 1):
        # Pointed front wedge nose
        mb.box(f"leo_wedge_front_{side}", side * 0.78 - 0.52, 1.52, -2.35, side * 0.78 + 0.52, 2.16, -1.10,
               O, tex="armor_light", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 0.78, 1.84, -1.72))
        # Outer wedge shoulder covered in Barracuda thermal netting ("era_tile")
        mb.box(f"leo_wedge_side_{side}", side * 1.42 - 0.34, 1.52, -1.55, side * 1.42 + 0.34, 2.14, 0.65,
               O, tex="era_tile", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 1.42, 1.83, -0.45))
        # Turret side Barracuda stowage skirts
        mb.box(f"leo_side_net_{side}", side * 1.64 - 0.14, 1.54, -0.25, side * 1.64 + 0.14, 2.12, 1.95, O, tex="era_tile")

    # Recessed EMES-15 gunner sight housing in front right cheek
    mb.box("emes15_box", 0.42, 1.86, -1.85, 0.96, 2.26, -1.15, O, tex="armor_dark", face_tex={"north": "optic"})

    # Long rear turret bustle + characteristic Canadian 2A6M slat bar cage wrap
    mb.box("leo_bustle", -1.28, 1.56, 1.22, 1.28, 2.24, 2.62, O, tex="armor_mid")
    mb.box("leo_bustle_top_net", -1.24, 2.22, 1.25, 1.24, 2.30, 2.58, O, tex="era_tile")
    mb.box("leo_cage_back", -1.52, 1.52, 2.64, 1.52, 2.26, 2.82, O, tex="slat_armor")
    for side in (-1, 1):
        mb.box(f"leo_cage_side_{side}", side * 1.50 - 0.10, 1.52, 1.35, side * 1.50 + 0.10, 2.24, 2.78, O, tex="slat_armor")

    # PERI-R17 panoramic commander sight + commander/loader hatches + MG3
    mb.box("peri_r17_base", -0.68, 2.26, -0.58, -0.28, 2.58, -0.18, O, tex="armor_mid")
    mb.box("peri_r17_head", -0.64, 2.58, -0.54, -0.32, 2.88, -0.22, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("cmd_hatch", -0.82, 2.26, 0.05, -0.20, 2.40, 0.68, O, tex="armor_dark")
    mb.box("loader_hatch", 0.22, 2.26, -0.12, 0.88, 2.38, 0.52, O, tex="armor_dark")
    mb.box("mg3_mount", 0.35, 2.38, -0.35, 0.55, 2.58, 0.25, O, tex="gunmetal")
    mb.box("mg3_barrel", 0.42, 2.48, -1.05, 0.48, 2.54, -0.35, O, tex="gunmetal")

    # 8x2 German 76mm smoke dischargers
    for side in (-1, 1):
        for r in range(2):
            for t in range(4):
                tx = side * (1.58 + t * 0.06)
                ty = 1.66 + r * 0.13
                tz = 0.05 + t * 0.15
                mb.box(f"leo_smoke_{side}_{r}_{t}", tx - 0.04, ty - 0.04, tz - 0.16, tx + 0.04, ty + 0.04, tz + 0.08,
                       O, tex="gunmetal", rot_axis="x", rot_angle=22.5, rot_pivot_m=(tx, ty, tz))
        mb.box(f"leo_antenna_{side}", side * 1.12 - 0.02, 2.24, 2.15, side * 1.12 + 0.02, 3.80, 2.19, O, tex="gunmetal")

    return mb.elements


# ==============================================================================
# 3. M1A1 ABRAMS
# ==============================================================================
def build_abrams_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    # Broad, low M1A1 hull (-3.65 .. +3.40)
    mb.box("hull_tub", -1.18, 0.42, -1.90, 1.18, 1.30, 3.30, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.24, 1.22, -1.95, 1.24, 1.38, 3.35, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.18, side * 1.82), 1.04, -3.28,
               max(side * 1.18, side * 1.82), 1.36, 3.35, O, tex="armor_mid")

    # Steep shallow Abrams front glacis + wide sharp front lip
    mb.box("front_upper_glacis", -1.20, 1.10, -3.65, 1.20, 1.28, -1.85, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.28, -1.85))
    mb.box("front_lower_glacis", -1.16, 0.42, -3.62, 1.16, 0.62, -2.60, O, tex="armor_dark",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.60))
    mb.box("front_core", -1.14, 0.56, -2.65, 1.14, 0.94, -1.85, O, tex="armor_hull_low")

    # Front track fenders & headlights
    for sx in (-1.0, 1.0):
        mb.box(f"ab_fender_{sx}", sx * 1.50 - 0.34, 1.12, -3.65, sx * 1.50 + 0.34, 1.28, -3.12,
               O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(sx * 1.50, 1.20, -3.14))
        mb.box(f"ab_light_{sx}", sx * 1.44 - 0.12, 1.16, -3.28, sx * 1.44 + 0.12, 1.32, -3.08,
               O, tex="armor_dark", face_tex={"north": "headlight"})

    # Center-left sloped Abrams driver hood & periscopes
    mb.box("driver_hood", -0.32, 1.28, -2.35, 0.32, 1.42, -1.78, O, tex="armor_light", face_tex={"north": "optic"})

    # Signature flat heavy rectangular Abrams ballistic side skirts (7 slabs covering tracks)
    for side in (-1, 1):
        xs, xo = side * 1.82, side * 1.96
        x_min, x_max = min(xs, xo), max(xs, xo)
        mb.box(f"side_fender_{side}", min(side * 1.20, side * 1.92), 1.26, -3.32, max(side * 1.20, side * 1.92), 1.38, 3.36, O, tex="armor_mid")
        for k in range(7):
            z0 = -3.22 + k * 0.92
            mb.box(f"ab_skirt_{side}_{k}", x_min, 0.54, z0, x_max, 1.28, z0 + 0.88, O, tex="era_tile")
        mb.box(f"ab_rubber_{side}", min(side * 1.82, side * 1.89), 0.48, -2.80, max(side * 1.82, side * 1.89), 0.56, 2.95, O, tex="rubber_skirt")

    # Gas-turbine raised rear deck + wide armored rear exhaust louvers
    mb.box("turbine_deck", -1.24, 1.36, 1.42, 1.24, 1.54, 3.36, O, tex="armor_mid", face_tex={"up": "engine_vent"})
    mb.box("turbine_grilles", -1.05, 1.52, 1.75, 1.05, 1.58, 3.12, O, tex="engine_vent")
    mb.box("rear_exhaust_louver", -1.22, 0.68, 3.28, 1.22, 1.46, 3.48, O, tex="engine_vent")
    mb.box("rear_exhaust_shroud", -1.30, 1.26, 3.35, 1.30, 1.48, 3.55, O, tex="armor_dark")
    return mb.elements


def build_abrams_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.12, 1.36, -1.08, 1.12, 1.48, 1.08, O, tex="armor_hull_low")
    mb.box("turret_core", -1.35, 1.46, -1.15, 1.35, 2.16, 1.25, O, tex="armor_mid")
    mb.box("turret_roof", -1.28, 2.14, -0.98, 1.28, 2.26, 1.20, O, tex="armor_light")

    # Iconic wide flat-sloped Abrams front cheeks (blunt slab angles!)
    for side in (-1, 1):
        mb.box(f"ab_cheek_{side}", side * 0.96 - 0.58, 1.48, -2.08, side * 0.96 + 0.58, 2.16, -0.82,
               O, tex="armor_light", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 0.96, 1.82, -1.45))
        mb.box(f"ab_flank_{side}", side * 1.52 - 0.24, 1.48, -1.25, side * 1.52 + 0.24, 2.14, 1.42, O, tex="armor_mid")
        # Side bustle rail stowage boxes (tan/sand CIP & ammo boxes)
        mb.box(f"ab_cip_box_{side}", side * 1.72 - 0.12, 1.64, 0.15, side * 1.72 + 0.12, 2.08, 1.95, O, tex="fuel_drum")

    # Massive Abrams rectangular rear bustle + blowout roof panels + bustle rack
    mb.box("ab_bustle", -1.38, 1.54, 1.22, 1.38, 2.22, 2.75, O, tex="armor_mid")
    mb.box("ab_blowout_L", -1.15, 2.20, 1.35, -0.10, 2.28, 2.55, O, tex="armor_dark")
    mb.box("ab_blowout_R", 0.10, 2.20, 1.35, 1.15, 2.28, 2.55, O, tex="armor_dark")
    mb.box("ab_bustle_rack_back", -1.46, 1.62, 2.75, 1.46, 2.16, 3.08, O, tex="slat_armor")

    # Gunner's GPS doghouse (+X right), Commander's CWS + M2HB .50cal (-X? Wait: M1A1 commander is right (+X), loader left (-X))
    mb.box("gps_doghouse", 0.45, 2.24, -1.10, 0.96, 2.60, -0.52, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("cws_cupola", 0.35, 2.24, 0.05, 0.95, 2.50, 0.65, O, tex="armor_dark")
    mb.box("m2hb_body", 0.56, 2.50, -0.18, 0.78, 2.72, 0.52, O, tex="gunmetal")
    mb.box("m2hb_barrel", 0.64, 2.58, -1.25, 0.70, 2.64, -0.18, O, tex="gunmetal")
    mb.box("loader_hatch", -0.88, 2.24, -0.12, -0.25, 2.38, 0.52, O, tex="armor_dark")
    mb.box("m240_body", -0.62, 2.38, -0.45, -0.48, 2.54, 0.12, O, tex="gunmetal")
    mb.box("m240_barrel", -0.57, 2.45, -1.05, -0.53, 2.50, -0.45, O, tex="gunmetal")

    # M250 smoke grenade boxes + dual whip antennas
    for side in (-1, 1):
        mb.box(f"m250_box_{side}", side * 1.56 - 0.10, 1.82, -0.68, side * 1.56 + 0.10, 2.08, -0.28, O, tex="gunmetal")
        mb.box(f"ab_ant_{side}", side * 1.18 - 0.02, 2.22, 2.35, side * 1.18 + 0.02, 3.80, 2.39, O, tex="gunmetal")
    return mb.elements


# ==============================================================================
# 4. RA'AM SAGOL (MERKAVA MK.3D)
# ==============================================================================
def build_raam_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    # Front-engine heavy Merkava hull (-3.55 .. +3.45)
    mb.box("hull_tub", -1.14, 0.42, -1.92, 1.14, 1.34, 3.25, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.18, 1.24, -1.98, 1.18, 1.42, 3.30, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.14, side * 1.76), 1.08, -3.22,
               max(side * 1.14, side * 1.76), 1.40, 3.30, O, tex="armor_mid")

    # Signature sharp-nosed Merkava front hull + FRONT-RIGHT engine deck & louvered exhaust!
    mb.box("front_upper_glacis", -1.16, 1.14, -3.55, 1.16, 1.32, -1.92, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.32, -1.92))
    mb.box("front_lower_glacis", -1.12, 0.44, -3.52, 1.12, 0.64, -2.55, O, tex="armor_dark",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.55))
    mb.box("front_core", -1.10, 0.56, -2.62, 1.10, 0.96, -1.85, O, tex="armor_hull_low")
    # Front-right V12 diesel louvers & right-side front exhaust!
    mb.box("front_engine_grille", 0.08, 1.34, -2.55, 1.06, 1.46, -1.15, O, tex="engine_vent",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.56, 1.42, -1.15))
    mb.box("front_exhaust_right", 1.28, 1.18, -2.45, 1.66, 1.40, -1.35, O, tex="gunmetal")
    # Front-left driver position (clear of front engine!)
    mb.box("driver_hood_left", -0.82, 1.36, -2.15, -0.20, 1.52, -1.55, O, tex="armor_light", face_tex={"north": "optic"})

    for sx in (-1.0, 1.0):
        mb.box(f"mk_fender_{sx}", sx * 1.44 - 0.34, 1.14, -3.58, sx * 1.44 + 0.34, 1.30, -3.02,
               O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(sx * 1.44, 1.22, -3.04))
        mb.box(f"mk_light_{sx}", sx * 1.38 - 0.11, 1.18, -3.22, sx * 1.38 + 0.11, 1.34, -3.02,
               O, tex="armor_dark", face_tex={"north": "headlight"})

    # Iconic heavy modular armored Merkava side skirts
    for side in (-1, 1):
        xs, xo = side * 1.75, side * 1.92
        x_min, x_max = min(xs, xo), max(xs, xo)
        mb.box(f"side_fender_{side}", min(side * 1.16, side * 1.88), 1.28, -3.22, max(side * 1.16, side * 1.88), 1.42, 3.30, O, tex="armor_mid")
        for k in range(6):
            z0 = -2.95 + k * 0.98
            mb.box(f"mk_skirt_{side}_{k}", x_min, 0.56, z0, x_max, 1.30, z0 + 0.92, O, tex="rubber_skirt")
        # Rear storage sponsons on back flanks
        mb.box(f"mk_rear_pod_{side}", min(side * 1.15, side * 1.85), 1.24, 2.25, max(side * 1.15, side * 1.85), 1.56, 3.38, O, tex="armor_dark")

    # Merkava rear armored infantry/ammo door & spare stowage
    mb.box("rear_deck", -1.14, 1.38, 1.40, 1.14, 1.52, 3.32, O, tex="armor_mid")
    mb.box("rear_hull_door", -0.68, 0.65, 3.22, 0.68, 1.46, 3.44, O, tex="armor_dark")
    mb.box("rear_tarp_pack", -0.95, 1.42, 2.55, 0.95, 1.62, 3.25, O, tex="era_tile")  # tan canvas pack
    return mb.elements


def build_raam_turret(atlas: TextureAtlas) -> list[dict]:
    # Centered at its own turret ring (0, 1.0, 0) — shifted rearward (+0.48m in Python? No, Java handles turretRingZ = -0.48m cleanly!)
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.04, 1.38, -1.02, 1.04, 1.50, 1.02, O, tex="armor_hull_low")
    mb.box("turret_core", -1.24, 1.48, -0.95, 1.24, 2.12, 1.18, O, tex="armor_mid")
    mb.box("turret_roof", -1.16, 2.10, -0.82, 1.16, 2.22, 1.12, O, tex="armor_light")

    # Signature razor-sharp low Merkava Mk.3D triangular wedge cheeks!
    for side in (-1, 1):
        mb.box(f"mk_wedge_front_{side}", side * 0.76 - 0.50, 1.52, -2.28, side * 0.76 + 0.50, 2.04, -0.98,
               O, tex="armor_light", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 0.76, 1.78, -1.62))
        mb.box(f"mk_wedge_outer_{side}", side * 1.38 - 0.34, 1.52, -1.48, side * 1.38 + 0.34, 2.08, 0.75,
               O, tex="armor_mid", rot_axis="y", rot_angle=side * -22.5, rot_pivot_m=(side * 1.38, 1.80, -0.35))
        mb.box(f"mk_turret_module_{side}", side * 1.60 - 0.16, 1.54, -0.40, side * 1.60 + 0.16, 2.08, 1.45, O, tex="armor_dark")

    # Sloped upper nose wedge above gun mantlet
    mb.box("mk_turret_nose_slope", -0.78, 1.94, -1.85, 0.78, 2.12, -0.78, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 2.12, -0.78))

    # Rear turret bustle wrapped in IDF tan canvas cover + iconic dangling chain-ball curtain!
    mb.box("mk_bustle", -1.20, 1.62, 1.15, 1.20, 2.18, 2.28, O, tex="armor_mid")
    mb.box("mk_bustle_canvas", -1.26, 1.68, 1.35, 1.26, 2.22, 2.48, O, tex="era_tile")  # tan canvas tarp!
    for i in range(9):
        cx = -1.04 + i * 0.26
        mb.box(f"chain_{i}", cx - 0.03, 1.38, 2.38, cx + 0.03, 1.70, 2.44, O, tex="gunmetal")
        mb.box(f"ball_{i}", cx - 0.06, 1.28, 2.35, cx + 0.06, 1.40, 2.47, O, tex="steel_bright")

    # Commander panoramic sight, gunner amber thermal sight, dual roof MGs & mortar pod
    mb.box("mk_gunner_sight", 0.38, 2.20, -1.05, 0.85, 2.54, -0.48, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("mk_cmd_sight", -0.75, 2.20, -0.35, -0.32, 2.58, 0.08, O, tex="armor_mid", face_tex={"north": "optic"})
    mb.box("mk_cmd_hatch", -0.82, 2.20, 0.12, -0.22, 2.34, 0.68, O, tex="armor_dark")
    mb.box("mk_loader_hatch", 0.24, 2.20, 0.05, 0.86, 2.34, 0.62, O, tex="armor_dark")
    mb.box("mk_mg_R", 0.52, 2.34, -0.88, 0.58, 2.50, 0.15, O, tex="gunmetal")
    mb.box("mk_mg_L", -0.58, 2.34, -0.85, -0.52, 2.50, 0.12, O, tex="gunmetal")
    for side in (-1, 1):
        mb.box(f"mk_smoke_{side}", side * 1.56 - 0.08, 1.78, -0.65, side * 1.56 + 0.08, 2.02, -0.25, O, tex="gunmetal")
        mb.box(f"mk_ant_{side}", side * 1.15 - 0.02, 2.20, 1.98, side * 1.15 + 0.02, 3.72, 2.02, O, tex="gunmetal")
    return mb.elements


# ==============================================================================
# SHARED WHEEL & TRACK BUILDERS
# ==============================================================================
def build_wheel(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.oct_prism_x("tire", -0.22, 0.22, 0.0, 0.0, 0.32, O, tex="rubber_tire")
    mb.oct_prism_x("rim", -0.235, 0.235, 0.0, 0.0, 0.23, O, tex="wheel_hub")
    mb.oct_prism_x("hubcap", -0.255, 0.255, 0.0, 0.0, 0.10, O, tex="gunmetal")
    mb.box("wheel_spoke_main", -0.245, -0.03, -0.22, 0.245, 0.03, 0.22, O, tex="steel_bright")
    mb.box("wheel_spoke_half", -0.245, 0.0, -0.03, 0.245, 0.22, 0.03, O, tex="steel_bright")
    mb.box("wheel_bolt_hi", -0.255, 0.12, -0.04, 0.255, 0.19, 0.04, O, tex="headlight")
    return mb.elements


def build_track_frame(atlas: TextureAtlas, phase: int, half_span: float = 2.85) -> list[dict]:
    """Builds animated track frame; half_span=2.85 for 8-wheel (T-90M/Raam), 2.98 for 9-wheel (Leo/Abrams)."""
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    ext = half_span - 2.85  # 0.0 or +0.13

    z_bot_f, z_bot_r = -2.50 - ext, 2.45 + ext
    z_top_f, z_top_r = -2.88 - ext, 2.83 + ext

    mb.box("belt_bottom", -0.26, 0.02, z_bot_f, 0.26, 0.10, z_bot_r, O, tex="rubber_tire")
    mb.box("belt_top", -0.26, 1.06, z_top_f, 0.26, 1.14, z_top_r, O, tex="rubber_tire")

    mb.box("belt_front_slope", -0.26, 0.03, -3.48 - ext, 0.26, 0.11, -2.43 - ext, O, tex="rubber_tire",
           rot_axis="x", rot_angle=45.0, rot_pivot_m=(0.0, 0.06, -2.47 - ext))
    mb.box("belt_front_top_wrap", -0.26, 1.05, -3.32 - ext, 0.26, 1.13, -2.80 - ext, O, tex="rubber_tire",
           rot_axis="x", rot_angle=-45.0, rot_pivot_m=(0.0, 1.10, -2.85 - ext))

    mb.box("belt_rear_slope", -0.26, 0.03, 2.38 + ext, 0.26, 0.11, 3.43 + ext, O, tex="rubber_tire",
           rot_axis="x", rot_angle=-45.0, rot_pivot_m=(0.0, 0.06, 2.42 + ext))
    mb.box("belt_rear_top_wrap", -0.26, 1.05, 2.75 + ext, 0.26, 1.13, 3.27 + ext, O, tex="rubber_tire",
           rot_axis="x", rot_angle=45.0, rot_pivot_m=(0.0, 1.10, 2.80 + ext))

    pitch = 0.40
    shift = (phase % 4) * (pitch / 4.0)

    z = z_top_f + 0.06 + (pitch - shift)
    idx = 0
    while z <= z_top_r - 0.05:
        mb.box(f"cleat_top_{idx}", -0.29, 1.12, z - 0.06, 0.29, 1.18, z + 0.06, O, tex="steel_bright")
        z += pitch
        idx += 1

    seg_len = 0.96
    s = shift
    idx = 0
    while s <= seg_len:
        d = s / math.sqrt(2.0)
        zf = (-3.15 - ext) + d
        yf = 0.74 - d
        mb.box(f"cleat_f_{idx}", -0.29, yf - 0.04, zf - 0.06, 0.29, yf + 0.04, zf + 0.06,
               O, tex="steel_bright", rot_axis="x", rot_angle=45.0, rot_pivot_m=(0.0, yf, zf))
        s += pitch
        idx += 1

    z = z_bot_f + 0.10 + shift
    idx = 0
    while z <= z_bot_r - 0.07:
        mb.box(f"cleat_bot_{idx}", -0.29, 0.00, z - 0.06, 0.29, 0.05, z + 0.06, O, tex="steel_bright")
        z += pitch
        idx += 1

    s = shift
    idx = 0
    while s <= seg_len:
        d = s / math.sqrt(2.0)
        zr = (2.42 + ext) + d
        yr = 0.06 + d
        mb.box(f"cleat_r_{idx}", -0.29, yr - 0.04, zr - 0.06, 0.29, yr + 0.04, zr + 0.06,
               O, tex="steel_bright", rot_axis="x", rot_angle=-45.0, rot_pivot_m=(0.0, yr, zr))
        s += pitch
        idx += 1

    return mb.elements


def write_mc_model(path: str, elements: list[dict], texture_name: str, display: dict | None = None) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    model: dict = {
        "credit": "Sunspire Modern MBT Pack",
        "texture_size": [TEX_W, TEX_H],
        "textures": {"0": f"sunspire:item/{texture_name}", "particle": f"sunspire:item/{texture_name}"},
        "elements": elements,
    }
    if display:
        model["display"] = display
    with open(path, "w", encoding="utf-8") as f:
        json.dump(model, f)


def write_items_def(path: str, model_key: str) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"model": {"type": "minecraft:model", "model": model_key}}, f, indent=2)


def write_bbmodel(path: str, tank_id: str, part_elements: dict[str, list[dict]], tex_path: str) -> None:
    bb_elements = []
    outliner = []
    uv_scale = TEX_W / 16.0
    for name, els in part_elements.items():
        children = []
        for el in els:
            uid = str(uuid.uuid4())
            children.append(uid)
            faces = {fn: {"uv": [c * uv_scale for c in fd["uv"]], "texture": 0} for fn, fd in el["faces"].items()}
            be: dict = {
                "name": el["name"], "box_uv": False, "rescale": False, "locked": False,
                "from": el["from"], "to": el["to"], "autouv": 0, "color": 0,
                "origin": el["rotation"]["origin"] if "rotation" in el else [8, 8, 8],
                "faces": faces, "type": "cube", "uuid": uid,
            }
            if "rotation" in el:
                ang, ax = el["rotation"]["angle"], el["rotation"]["axis"]
                be["rotation"] = [ang if ax == "x" else 0, ang if ax == "y" else 0, ang if ax == "z" else 0]
            bb_elements.append(be)

        outliner.append({
            "name": name, "origin": [8, 8, 8], "color": 0, "uuid": str(uuid.uuid4()),
            "export": True, "mirror_uv": False, "isOpen": False, "locked": False,
            "visibility": True, "autouv": 0, "children": children,
        })

    with open(tex_path, "rb") as tf:
        b64 = base64.b64encode(tf.read()).decode("ascii")

    bb = {
        "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
        "name": tank_id, "model_identifier": tank_id,
        "visible_box": [8, 4, 0], "variable_placeholders": "", "variable_placeholder_buttons": [],
        "timeline_setups": [], "unhandled_root_fields": {},
        "resolution": {"width": TEX_W, "height": TEX_H},
        "elements": bb_elements, "outliner": outliner,
        "textures": [{
            "path": tex_path, "name": f"{tank_id}.png", "folder": "item", "namespace": "minecraft", "id": "0",
            "width": TEX_W, "height": TEX_H, "uv_width": TEX_W, "uv_height": TEX_H,
            "particle": True, "use_as_default": True, "layers_enabled": False, "sync_to_project": "",
            "render_mode": "default", "render_sides": "auto", "frame_time": 1, "frame_order_type": "loop",
            "frame_order": "", "frame_interpolate": False, "visible": True, "saved": True,
            "uuid": str(uuid.uuid4()), "source": f"data:image/png;base64,{b64}",
        }],
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(bb, f)


def clone_shifted_elements(els: list[dict], dx_j: float, dy_j: float, dz_j: float) -> list[dict]:
    out = []
    for el in els:
        ne = {
            "name": el["name"],
            "from": [el["from"][0] + dx_j, el["from"][1] + dy_j, el["from"][2] + dz_j],
            "to": [el["to"][0] + dx_j, el["to"][1] + dy_j, el["to"][2] + dz_j],
            "faces": {k: dict(v) for k, v in el["faces"].items()},
        }
        if "rotation" in el:
            rot = dict(el["rotation"])
            ox, oy, oz = rot["origin"]
            rot["origin"] = [ox + dx_j, oy + dy_j, oz + dz_j]
            ne["rotation"] = rot
        out.append(ne)
    return out


def build_miniature_tank(
    hull_els: list[dict],
    turret_els: list[dict],
    gun_els: list[dict],
    track_els: list[dict],
    wheel_els: list[dict],
    turret_ring_z: float,
    gun_pivot_y: float,
    gun_pivot_z: float,
    wheel_x: float,
    wheel_z_list: list[float],
    wheel_y_list: list[float],
) -> list[dict]:
    """Combines full vehicle geometry into a crisp [0..16] 3D inventory miniature."""
    su = 4.0
    combined: list[dict] = []
    combined.extend(clone_shifted_elements(hull_els, 0.0, 0.0, 0.0))
    combined.extend(clone_shifted_elements(track_els, -wheel_x * su, 0.0, 0.0))
    combined.extend(clone_shifted_elements(track_els, wheel_x * su, 0.0, 0.0))
    combined.extend(clone_shifted_elements(turret_els, 0.0, 0.0, -turret_ring_z * su))
    combined.extend(clone_shifted_elements(gun_els, 0.0, (gun_pivot_y - 1.0) * su, -(turret_ring_z + gun_pivot_z) * su))
    for wz, wy in zip(wheel_z_list, wheel_y_list):
        dy = (wy - 1.0) * su
        dz = -wz * su
        combined.extend(clone_shifted_elements(wheel_els, -wheel_x * su, dy, dz))
        combined.extend(clone_shifted_elements(wheel_els, wheel_x * su, dy, dz))

    mini_scale = 0.34
    z_bias_j = 3.2  # pulls long cannon + hull squarely into [0..16]
    y_bias_j = -1.2
    scaled: list[dict] = []
    for el in combined:
        f = [8.0 + (el["from"][0] - 8.0) * mini_scale,
             8.0 + (el["from"][1] - 8.0) * mini_scale + y_bias_j,
             8.0 + (el["from"][2] - 8.0) * mini_scale + z_bias_j]
        t = [8.0 + (el["to"][0] - 8.0) * mini_scale,
             8.0 + (el["to"][1] - 8.0) * mini_scale + y_bias_j,
             8.0 + (el["to"][2] - 8.0) * mini_scale + z_bias_j]
        # Clamp strictly into MC allowed range just in case antenna/barrel touches edges
        f = [round(max(-15.5, min(31.5, v)), 4) for v in f]
        t = [round(max(-15.5, min(31.5, v)), 4) for v in t]
        ne = {"name": el["name"], "from": f, "to": t, "faces": el["faces"]}
        if "rotation" in el:
            rot = dict(el["rotation"])
            ox, oy, oz = rot["origin"]
            rot["origin"] = [
                round(8.0 + (ox - 8.0) * mini_scale, 4),
                round(8.0 + (oy - 8.0) * mini_scale + y_bias_j, 4),
                round(8.0 + (oz - 8.0) * mini_scale + z_bias_j, 4),
            ]
            ne["rotation"] = rot
        scaled.append(ne)
    return scaled


def build_equipment_atlas() -> TextureAtlas:
    atlas = TextureAtlas((54, 58, 52))
    # Row 0: brass casing, sabot olive, copper band, forged steel
    atlas.draw_bevel_panel("brass", 0, 0, 64, 64, (204, 162, 56), (242, 206, 98), (138, 102, 28), rivets=False, seams=2)
    atlas.draw_bevel_panel("warhead_olive", 64, 0, 64, 64, (68, 84, 50), (92, 112, 68), (40, 50, 28), rivets=True)
    atlas.draw_bevel_panel("copper_band", 128, 0, 64, 64, (196, 102, 42), (235, 138, 72), (128, 60, 20), rivets=False)
    atlas.draw_bevel_panel("steel_dark", 192, 0, 64, 64, (44, 48, 53), (68, 74, 80), (24, 26, 30), rivets=True)
    # Row 1: jerrycan olive, hazard red, smoke gray, cyan band
    atlas.draw_bevel_panel("fuel_olive", 0, 64, 64, 64, (64, 82, 46), (88, 110, 64), (38, 50, 26), rivets=True, seams=2)
    atlas.draw_bevel_panel("hazard_red", 64, 64, 64, 64, (186, 44, 38), (228, 76, 68), (118, 22, 18), rivets=False)
    atlas.draw_bevel_panel("smoke_gray", 128, 64, 64, 64, (86, 94, 102), (118, 128, 138), (52, 58, 64), rivets=False, seams=2)
    atlas.draw_bevel_panel("smoke_cyan", 192, 64, 64, 64, (42, 168, 198), (92, 214, 240), (22, 104, 128), rivets=False)
    # Row 2: cap orange, steel wire braided, rubber black, silver aluminum
    atlas.draw_bevel_panel("cap_orange", 0, 128, 64, 64, (218, 118, 32), (248, 158, 68), (144, 72, 14), rivets=False)
    atlas.draw_bevel_panel("wire_rope", 64, 128, 64, 64, (132, 140, 148), (186, 194, 202), (68, 74, 80), rivets=False, seams=4)
    atlas.draw_bevel_panel("rubber_blk", 128, 128, 64, 64, (30, 32, 34), (48, 50, 54), (16, 17, 18), rivets=False)
    atlas.draw_bevel_panel("silver_metal", 192, 128, 64, 64, (176, 184, 192), (218, 224, 232), (110, 118, 126), rivets=True, seams=2)
    # Row 3: flare gold, rocket white, crate green, titanium dark
    atlas.draw_bevel_panel("flare_gold", 0, 192, 64, 64, (226, 180, 42), (255, 222, 92), (148, 112, 18), rivets=False)
    atlas.draw_bevel_panel("rocket_white", 64, 192, 64, 64, (216, 220, 224), (244, 247, 250), (142, 148, 154), rivets=False, seams=2)
    atlas.draw_bevel_panel("crate_green", 128, 192, 64, 64, (54, 72, 42), (76, 98, 60), (32, 44, 24), rivets=True, seams=2)
    atlas.draw_bevel_panel("titanium_dark", 192, 192, 64, 64, (58, 64, 72), (86, 94, 104), (32, 36, 42), rivets=True)
    return atlas


ITEM_DISPLAY_STD = {
    "gui": {"rotation": [28, -40, 0], "translation": [0, 0.5, 0], "scale": [0.95, 0.95, 0.95]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.55, 0.55, 0.55]},
    "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.90, 0.90, 0.90]},
    "thirdperson_righthand": {"rotation": [12, 20, 0], "translation": [0, 2.5, 1], "scale": [0.58, 0.58, 0.58]},
    "thirdperson_lefthand": {"rotation": [12, 20, 0], "translation": [0, 2.5, 1], "scale": [0.58, 0.58, 0.58]},
    "firstperson_righthand": {"rotation": [5, -35, 0], "translation": [1.5, 2.0, 0], "scale": [0.65, 0.65, 0.65]},
    "firstperson_lefthand": {"rotation": [5, 145, 0], "translation": [1.5, 2.0, 0], "scale": [0.65, 0.65, 0.65]},
}

TANK_ITEM_DISPLAY = {
    "gui": {"rotation": [28, 138, 0], "translation": [0.5, 1.0, 0], "scale": [1.05, 1.05, 1.05]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.75, 0.75, 0.75]},
    "fixed": {"rotation": [0, 90, 0], "translation": [0, 1, 0], "scale": [1.00, 1.00, 1.00]},
    "thirdperson_righthand": {"rotation": [15, 160, 0], "translation": [0, 3.0, 1.0], "scale": [0.75, 0.75, 0.75]},
    "thirdperson_lefthand": {"rotation": [15, 160, 0], "translation": [0, 3.0, 1.0], "scale": [0.75, 0.75, 0.75]},
    "firstperson_righthand": {"rotation": [8, 130, 0], "translation": [1.5, 2.5, 0], "scale": [0.78, 0.78, 0.78]},
    "firstperson_lefthand": {"rotation": [8, 130, 0], "translation": [1.5, 2.5, 0], "scale": [0.78, 0.78, 0.78]},
}


def _uv_box(atlas: TextureAtlas, name: str, fx: float, fy: float, fz: float, tx: float, ty: float, tz: float,
            tex: str, rot: dict | None = None) -> dict:
    faces = {face: {"uv": atlas.uv(tex), "texture": "#0"} for face in ("north", "east", "south", "west", "up", "down")}
    el: dict = {"name": name, "from": [fx, fy, fz], "to": [tx, ty, tz], "faces": faces}
    if rot:
        el["rotation"] = rot
    return el


def generate_equipment_items() -> None:
    atlas = build_equipment_atlas()
    tex_name = "equipment"
    atlas.write_png(os.path.join(TEX_DIR_NS, f"{tex_name}.png"))
    model_dir = os.path.join(RP_DIR, "assets", "sunspire", "models", "item")
    items_dir = os.path.join(RP_DIR, "assets", "sunspire", "items")

    # 1. 125mm/120mm Tank Shell (3D APFSDS/HEAT round)
    shell_els = [
        _uv_box(atlas, "primer_base", 6.2, 1.0, 6.2, 9.8, 1.8, 9.8, "steel_dark"),
        _uv_box(atlas, "brass_casing", 6.5, 1.8, 6.5, 9.5, 8.8, 9.5, "brass"),
        _uv_box(atlas, "brass_collar", 6.65, 8.8, 6.65, 9.35, 9.6, 9.35, "brass"),
        _uv_box(atlas, "copper_band", 6.55, 9.6, 6.55, 9.45, 10.4, 9.45, "copper_band"),
        _uv_box(atlas, "warhead_body", 6.7, 10.4, 6.7, 9.3, 13.0, 9.3, "warhead_olive"),
        _uv_box(atlas, "sabot_cone", 7.1, 13.0, 7.1, 8.9, 14.6, 8.9, "steel_dark"),
        _uv_box(atlas, "penetrator_tip", 7.55, 14.6, 7.55, 8.45, 15.6, 8.45, "wire_rope"),
        # Sabot fins
        _uv_box(atlas, "fin_x", 6.1, 1.8, 7.8, 9.9, 4.2, 8.2, "steel_dark"),
        _uv_box(atlas, "fin_z", 7.8, 1.8, 6.1, 8.2, 4.2, 9.9, "steel_dark"),
    ]
    write_mc_model(os.path.join(model_dir, "shell_125mm.json"), shell_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "shell_125mm.json"), "sunspire:item/shell_125mm")

    # 2. Fuel Jerrycan (3D 20L diesel canister with red hazard stripe & spout)
    fuel_els = [
        _uv_box(atlas, "can_base", 3.5, 1.0, 5.2, 12.5, 11.8, 10.8, "fuel_olive"),
        _uv_box(atlas, "can_rib_f", 4.6, 2.4, 4.8, 11.4, 10.2, 5.2, "fuel_olive"),
        _uv_box(atlas, "can_rib_b", 4.6, 2.4, 10.8, 11.4, 10.2, 11.2, "fuel_olive"),
        _uv_box(atlas, "hazard_stripe", 3.4, 6.2, 5.1, 12.6, 7.6, 10.9, "hazard_red"),
        _uv_box(atlas, "handle_bar", 4.2, 12.6, 7.1, 9.6, 13.8, 8.9, "fuel_olive"),
        _uv_box(atlas, "handle_post_f", 4.2, 11.8, 7.1, 5.4, 12.6, 8.9, "fuel_olive"),
        _uv_box(atlas, "handle_post_b", 8.4, 11.8, 7.1, 9.6, 12.6, 8.9, "fuel_olive"),
        _uv_box(atlas, "spout_neck", 10.2, 11.8, 7.0, 12.1, 13.6, 9.0, "steel_dark"),
        _uv_box(atlas, "spout_cap", 10.0, 13.5, 6.8, 12.3, 14.5, 9.2, "brass"),
    ]
    write_mc_model(os.path.join(model_dir, "fuel_canister.json"), fuel_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "fuel_canister.json"), "sunspire:item/fuel_canister")

    # 3. Smoke Grenade "Tucha" (3D 81mm tactical canister)
    smoke_els = [
        _uv_box(atlas, "smoke_base", 5.4, 1.2, 5.4, 10.6, 2.6, 10.6, "steel_dark"),
        _uv_box(atlas, "smoke_body", 5.6, 2.6, 5.6, 10.4, 11.4, 10.4, "smoke_gray"),
        _uv_box(atlas, "smoke_band", 5.5, 8.0, 5.5, 10.5, 9.6, 10.5, "smoke_cyan"),
        _uv_box(atlas, "smoke_vents", 5.8, 11.4, 5.8, 10.2, 12.4, 10.2, "rubber_blk"),
        _uv_box(atlas, "smoke_cap", 5.5, 12.4, 5.5, 10.5, 14.0, 10.5, "cap_orange"),
        _uv_box(atlas, "smoke_fuse", 7.0, 14.0, 7.0, 9.0, 14.8, 9.0, "brass"),
    ]
    write_mc_model(os.path.join(model_dir, "smoke_canister.json"), smoke_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "smoke_canister.json"), "sunspire:item/smoke_canister")

    # 4. Tow Cable (3D coiled steel wire bundle + red forged shackles)
    tow_els = [
        _uv_box(atlas, "coil_bot", 3.5, 3.0, 6.6, 12.5, 4.6, 9.4, "wire_rope"),
        _uv_box(atlas, "coil_top", 3.5, 11.4, 6.6, 12.5, 13.0, 9.4, "wire_rope"),
        _uv_box(atlas, "coil_left", 2.5, 4.0, 6.6, 4.1, 12.0, 9.4, "wire_rope"),
        _uv_box(atlas, "coil_right", 11.9, 4.0, 6.6, 13.5, 12.0, 9.4, "wire_rope"),
        _uv_box(atlas, "coil_diag", 4.0, 4.2, 6.9, 12.0, 11.8, 9.1, "steel_dark"),
        _uv_box(atlas, "wrap_l", 3.2, 7.0, 6.2, 5.0, 9.0, 9.8, "steel_dark"),
        _uv_box(atlas, "wrap_r", 11.0, 7.0, 6.2, 12.8, 9.0, 9.8, "steel_dark"),
        _uv_box(atlas, "shackle_1", 1.2, 6.4, 6.8, 3.2, 9.6, 9.2, "hazard_red"),
        _uv_box(atlas, "shackle_2", 12.8, 6.4, 6.8, 14.8, 9.6, 9.2, "hazard_red"),
        _uv_box(atlas, "pin_1", 1.8, 7.4, 6.2, 2.6, 8.6, 9.8, "steel_dark"),
        _uv_box(atlas, "pin_2", 13.4, 7.4, 6.2, 14.2, 8.6, 9.8, "steel_dark"),
    ]
    write_mc_model(os.path.join(model_dir, "tow_cable.json"), tow_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "tow_cable.json"), "sunspire:item/tow_cable")

    # 5. World tow cable segment (1.0 block Z-aligned braided cable bar for ItemDisplay stretching)
    seg_els = [
        _uv_box(atlas, "cable_core", 7.35, 7.35, 0.0, 8.65, 8.65, 16.0, "wire_rope"),
        _uv_box(atlas, "cable_collar_a", 7.15, 7.15, 0.0, 8.85, 8.85, 1.4, "hazard_red"),
        _uv_box(atlas, "cable_collar_b", 7.15, 7.15, 14.6, 8.85, 8.85, 16.0, "hazard_red"),
    ]
    write_mc_model(os.path.join(model_dir, "tow_segment.json"), seg_els, tex_name)
    write_items_def(os.path.join(items_dir, "tow_segment.json"), "sunspire:item/tow_segment")

    # 6. Air-to-Ground NUR Rocket (S-8 / S-24B / Hydra-70)
    nur_els = [
        _uv_box(atlas, "nozzle", 6.6, 0.8, 6.6, 9.4, 1.9, 9.4, "titanium_dark"),
        _uv_box(atlas, "fin_x1", 4.6, 1.4, 7.75, 11.4, 3.8, 8.25, "steel_dark"),
        _uv_box(atlas, "fin_z1", 7.75, 1.4, 4.6, 8.25, 3.8, 11.4, "steel_dark"),
        _uv_box(atlas, "motor_tube", 6.35, 1.9, 6.35, 9.65, 9.4, 9.65, "rocket_white"),
        _uv_box(atlas, "motor_stripe", 6.28, 7.6, 6.28, 9.72, 8.7, 9.72, "hazard_red"),
        _uv_box(atlas, "warhead_body", 6.15, 9.4, 6.15, 9.85, 12.8, 9.85, "warhead_olive"),
        _uv_box(atlas, "cone_1", 6.55, 12.8, 6.55, 9.45, 14.2, 9.45, "warhead_olive"),
        _uv_box(atlas, "fuze_tip", 7.15, 14.2, 7.15, 8.85, 15.6, 8.85, "silver_metal"),
    ]
    write_mc_model(os.path.join(model_dir, "rocket_nur.json"), nur_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "rocket_nur.json"), "sunspire:item/rocket_nur")

    # 7. Aircraft 30mm / 25mm Autocannon Ammo Box & Brass Belt
    ammo_els = [
        _uv_box(atlas, "crate_base", 3.0, 1.2, 4.6, 13.0, 9.4, 11.4, "crate_green"),
        _uv_box(atlas, "crate_rim", 2.7, 8.6, 4.3, 13.3, 10.0, 11.7, "crate_green"),
        _uv_box(atlas, "crate_stripe", 2.9, 4.8, 4.5, 13.1, 6.1, 11.5, "hazard_red"),
        _uv_box(atlas, "clasp_f", 7.0, 6.2, 4.1, 9.0, 9.2, 4.6, "brass"),
        _uv_box(atlas, "tray_top", 3.6, 9.8, 5.2, 12.4, 10.6, 10.8, "steel_dark"),
        _uv_box(atlas, "round_1", 4.3, 10.6, 7.1, 5.7, 13.4, 8.5, "brass"),
        _uv_box(atlas, "tip_1", 4.6, 13.4, 7.3, 5.4, 15.0, 8.3, "copper_band"),
        _uv_box(atlas, "round_2", 6.1, 10.6, 7.1, 7.5, 13.4, 8.5, "brass"),
        _uv_box(atlas, "tip_2", 6.4, 13.4, 7.3, 7.2, 15.0, 8.3, "titanium_dark"),
        _uv_box(atlas, "round_3", 7.9, 10.6, 7.1, 9.3, 13.4, 8.5, "brass"),
        _uv_box(atlas, "tip_3", 8.2, 13.4, 7.3, 9.0, 15.0, 8.3, "copper_band"),
        _uv_box(atlas, "round_4", 9.7, 10.6, 7.1, 11.1, 13.4, 8.5, "brass"),
        _uv_box(atlas, "tip_4", 10.0, 13.4, 7.3, 10.8, 15.0, 8.3, "titanium_dark"),
        _uv_box(atlas, "belt_link", 4.0, 11.4, 7.4, 11.4, 12.3, 8.2, "steel_dark"),
    ]
    write_mc_model(os.path.join(model_dir, "aircraft_ammo.json"), ammo_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "aircraft_ammo.json"), "sunspire:item/aircraft_ammo")

    # 8. Flare Countermeasure Dispenser Pack (ЛТЦ)
    flare_els = [
        _uv_box(atlas, "pack_body", 4.2, 2.2, 4.8, 11.8, 11.6, 11.2, "silver_metal"),
        _uv_box(atlas, "pack_collar", 4.0, 10.4, 4.6, 12.0, 11.8, 11.4, "titanium_dark"),
        _uv_box(atlas, "warn_band", 4.1, 5.4, 4.7, 11.9, 6.8, 11.3, "hazard_red"),
        _uv_box(atlas, "cell_1", 5.0, 11.8, 5.4, 7.4, 14.2, 7.6, "flare_gold"),
        _uv_box(atlas, "cell_2", 8.6, 11.8, 5.4, 11.0, 14.2, 7.6, "flare_gold"),
        _uv_box(atlas, "cell_3", 5.0, 11.8, 8.4, 7.4, 14.2, 10.6, "cap_orange"),
        _uv_box(atlas, "cell_4", 8.6, 11.8, 8.4, 11.0, 14.2, 10.6, "cap_orange"),
        _uv_box(atlas, "cap_pin", 7.3, 11.8, 7.3, 8.7, 13.0, 8.7, "brass"),
    ]
    write_mc_model(os.path.join(model_dir, "flare_cartridge.json"), flare_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "flare_cartridge.json"), "sunspire:item/flare_cartridge")

    # 9. 152mm/155mm Howitzer HE Artillery Shell (artillery_shell)
    arty_els = [
        _uv_box(atlas, "propellant_base", 5.2, 0.8, 5.2, 10.8, 1.8, 10.8, "steel_dark"),
        _uv_box(atlas, "propellant_bag", 5.5, 1.8, 5.5, 10.5, 5.2, 10.5, "brass"),
        _uv_box(atlas, "copper_driving_band", 5.1, 5.2, 5.1, 10.9, 6.4, 10.9, "copper_band"),
        _uv_box(atlas, "he_body", 5.2, 6.4, 5.2, 10.8, 11.2, 10.8, "warhead_olive"),
        _uv_box(atlas, "he_hazard_band", 5.15, 9.2, 5.15, 10.85, 10.7, 10.85, "hazard_red"),
        _uv_box(atlas, "he_ogive_1", 5.7, 11.2, 5.7, 10.3, 13.0, 10.3, "cap_orange"),
        _uv_box(atlas, "he_ogive_2", 6.4, 13.0, 6.4, 9.6, 14.4, 9.6, "cap_orange"),
        _uv_box(atlas, "nose_fuze", 7.1, 14.4, 7.1, 8.9, 15.8, 8.9, "brass"),
    ]
    write_mc_model(os.path.join(model_dir, "artillery_shell.json"), arty_els, tex_name, ITEM_DISPLAY_STD)
    write_items_def(os.path.join(items_dir, "artillery_shell.json"), "sunspire:item/artillery_shell")

    generate_custom_gui_items(model_dir, items_dir)


def _write_icon_16(name: str, pixels: dict[tuple[int, int], tuple[int, int, int, int]],
                   model_dir: str, items_dir: str, tile_scale: float = 1.0) -> None:
    """Writes a crisp 16x16 custom pixel-art GUI item sprite inside sunspire: namespace."""
    atlas = TextureAtlas((0, 0, 0), 16, 16)
    atlas.buf = bytearray([0, 0, 0, 0] * (16 * 16))
    for (x, y), (r, g, b, a) in pixels.items():
        atlas.put(x, y, r, g, b, a)
    atlas.write_png(os.path.join(TEX_DIR_NS, f"{name}.png"))

    os.makedirs(model_dir, exist_ok=True)
    model = {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": f"sunspire:item/{name}"},
    }
    if tile_scale != 1.0:
        model["display"] = {"gui": {"scale": [tile_scale, tile_scale, 1.0]}}
    with open(os.path.join(model_dir, f"{name}.json"), "w", encoding="utf-8") as f:
        json.dump(model, f)
    write_items_def(os.path.join(items_dir, f"{name}.json"), f"sunspire:item/{name}")


def _draw_badge_frame(px: dict, accent: tuple[int, int, int], bg: tuple[int, int, int] = (22, 26, 31)) -> None:
    ar, ag, ab = accent
    br, bg_c, bb = bg
    for y in range(16):
        for x in range(16):
            if x in (0, 15) or y in (0, 15):
                px[(x, y)] = (12, 14, 17, 255)
            elif x in (1, 14) or y in (1, 14):
                px[(x, y)] = (ar, ag, ab, 255) if (x in (1, 2, 13, 14) and y in (1, 2, 13, 14)) else (48, 56, 62, 255)
            else:
                shade = 3 if ((x + y) % 4 == 0) else 0
                px[(x, y)] = (br + shade, bg_c + shade, bb + shade, 255)


def _draw_pattern(px: dict, rows: list[str], palette: dict[str, tuple[int, int, int, int]]) -> None:
    for y, row in enumerate(rows[:16]):
        for x, ch in enumerate(row[:16]):
            if ch in palette:
                px[(x, y)] = palette[ch]


def generate_custom_gui_items(model_dir: str, items_dir: str) -> None:
    # Seamless panel tiles (1.13x GUI scale fills 18x18 slot boundaries)
    dark_px: dict = {}
    for y in range(16):
        for x in range(16):
            diag = 4 if ((x - y) % 4 == 0) else 0
            edge = -4 if (x == 0 or y == 0) else (2 if (x == 15 or y == 15) else 0)
            dark_px[(x, y)] = (22 + diag + edge, 26 + diag + edge, 32 + diag + edge, 255)
    _write_icon_16("gui_panel_dark", dark_px, model_dir, items_dir, tile_scale=1.13)

    trim_px: dict = {}
    for y in range(16):
        for x in range(16):
            if y in (0, 15):
                trim_px[(x, y)] = (18, 21, 17, 255)
            elif y in (2, 13) and x % 4 != 0:
                trim_px[(x, y)] = (184, 132, 42, 255)
            elif (x, y) in ((2, 4), (13, 4), (2, 11), (13, 11)):
                trim_px[(x, y)] = (118, 128, 110, 255)
            else:
                trim_px[(x, y)] = (42, 50, 38, 255)
    _write_icon_16("gui_panel_trim", trim_px, model_dir, items_dir, tile_scale=1.13)

    accent_px: dict = {}
    for y in range(16):
        for x in range(16):
            if y in (6, 9) and x % 2 == 0:
                accent_px[(x, y)] = (46, 176, 148, 255)
            elif y in (7, 8):
                accent_px[(x, y)] = (28, 74, 68, 255)
            else:
                accent_px[(x, y)] = (22, 28, 34, 255)
    _write_icon_16("gui_panel_accent", accent_px, model_dir, items_dir, tile_scale=1.13)

    # Category & Action Icons
    icons: list[tuple[str, tuple[int, int, int], list[str], dict[str, tuple[int, int, int, int]]]] = [
        ("gui_cat_mbt", (224, 168, 52), [
            "................",
            "................",
            "................",
            ".....MMMMM......",
            "....MMMMMMGGGGGG",
            "...MMMMMMMM.....",
            "...HHHHHHHH.....",
            "..HHHHHHHHHHH...",
            "..TTTTTTTTTTT...",
            ".TWW.WW.WW.WWT..",
            "..TTTTTTTTTTT...",
            "................",
        ], {
            "M": (118, 140, 86, 255), "G": (212, 170, 68, 255),
            "H": (90, 110, 64, 255), "T": (42, 44, 46, 255), "W": (146, 152, 140, 255),
        }),
        ("gui_cat_spaag", (72, 214, 132), [
            "................",
            "................",
            "....RR.....AA...",
            "...RRRR...AA....",
            "....RR...AA.AA..",
            "....SS..AA.AA...",
            "...MMMMMMMM.....",
            "..HHHHHHHHHHH...",
            "..TTTTTTTTTTT...",
            ".TWW.WW.WW.WWT..",
            "..TTTTTTTTTTT...",
            "................",
        ], {
            "R": (88, 232, 162, 255), "A": (198, 214, 204, 255), "S": (64, 128, 96, 255),
            "M": (88, 114, 78, 255), "H": (68, 88, 60, 255), "T": (42, 44, 46, 255), "W": (140, 150, 142, 255),
        }),
        ("gui_cat_spg", (245, 118, 56), [
            "................",
            "...........XX...",
            "..........XX....",
            ".........BB.....",
            "........BB......",
            "......MMMM......",
            "....MMMMMMM.....",
            "..HHHHHHHHHHH...",
            "..TTTTTTTTTTT...",
            ".TWW.WW.WW.WWT..",
            "..TTTTTTTTTTT...",
            "................",
        ], {
            "X": (255, 154, 62, 255), "B": (205, 166, 98, 255),
            "M": (122, 108, 72, 255), "H": (96, 86, 56, 255), "T": (42, 44, 46, 255), "W": (142, 136, 118, 255),
        }),
        ("gui_cat_air", (68, 196, 248), [
            "................",
            ".......AA.......",
            "......AAAA......",
            "......ACCA......",
            "....AAAAAAAA....",
            "..AAAAAAAAAAAA..",
            ".AAAAAAAAAAAAAA.",
            "......AAAA......",
            ".....AAAAAA.....",
            "....AA.FF.AA....",
            ".......FF.......",
            "................",
        ], {
            "A": (176, 206, 224, 255), "C": (62, 178, 242, 255), "F": (255, 142, 48, 255),
        }),
        ("gui_cat_ammo", (246, 196, 62), [
            "................",
            ".....OO...FF....",
            "....OOOO.FFFF...",
            "....RRRR.OOOO...",
            "....OOOO.BBBB...",
            "....BBBB.BBBB...",
            "....BBBB.BBBB...",
            "....BBBB.BBBB...",
            "....BBBB.BBBB...",
            "...DDDDDDDDDD...",
            "................",
        ], {
            "O": (92, 114, 68, 255), "R": (222, 64, 52, 255), "F": (235, 142, 44, 255),
            "B": (222, 178, 62, 255), "D": (62, 68, 74, 255),
        }),
        ("gui_mode_spawn", (76, 222, 118), [
            "................",
            ".......GG.......",
            ".......GG.......",
            "....G..GG..G....",
            "....G..GG..G....",
            ".....GGGGGG.....",
            "......GGGG......",
            ".......GG.......",
            "...EEEEEEEEEE...",
            "...E........E...",
            "................",
        ], {"G": (92, 242, 134, 255), "E": (52, 152, 92, 255)}),
        ("gui_mode_item", (66, 178, 248), [
            "................",
            "....BBBBBBBB....",
            "...BCCCCCCCCB...",
            "...BCBBBBBBCB...",
            "...BCCBBBBCCB...",
            "...BCCCCCCCCB...",
            "...BBBBLLBBBB...",
            "...BCCCCCCCCB...",
            "...BBBBBBBBBB...",
            "................",
        ], {"B": (186, 142, 62, 255), "C": (72, 158, 214, 255), "L": (244, 212, 98, 255)}),
        ("gui_back", (236, 178, 58), [
            "................",
            "......AA........",
            ".....AA.........",
            "....AA..........",
            "...AAAAAAAAA....",
            "...AAAAAAAAA....",
            "....AA..........",
            ".....AA.........",
            "......AA........",
            "................",
        ], {"A": (244, 194, 72, 255)}),
        ("gui_close", (232, 72, 64), [
            "................",
            "...XX......XX...",
            "....XX....XX....",
            ".....XX..XX.....",
            "......XXXX......",
            "......XXXX......",
            ".....XX..XX.....",
            "....XX....XX....",
            "...XX......XX...",
            "................",
        ], {"X": (245, 78, 70, 255)}),
        ("gui_info", (76, 212, 238), [
            "................",
            "......IIII......",
            "......IIII......",
            "................",
            ".....IIIII......",
            "......IIII......",
            "......IIII......",
            "......IIII......",
            "....IIIIIIII....",
            "................",
        ], {"I": (106, 226, 248, 255)}),
    ]
    for name, accent, rows, pal in icons:
        px: dict = {}
        _draw_badge_frame(px, accent)
        padded = ["................", "................"] + rows
        _draw_pattern(px, padded[:16], pal)
        _write_icon_16(name, px, model_dir, items_dir)


# ==============================================================================
# 5. FLAKPANZER GEPARD (ЗСУ)
# ==============================================================================
def build_gepard_atlas() -> TextureAtlas:
    olive_p = load_patch_rgb("gepard/tex_0.png", 64, 64, "crop=256:256:600:1200", REF_SUP_DIR)
    camo_p = load_patch_rgb("gepard/tex_0.png", 64, 64, "crop=256:256:880:1200", REF_SUP_DIR)
    track_p = load_patch_rgb("gepard/tex_0.png", 64, 64, "crop=128:128:40:1300", REF_SUP_DIR)

    base = (76, 84, 58)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (92, 100, 70), rivets=True, seams=2, patch=olive_p, patch_blend=0.45)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (74, 82, 56), rivets=True, seams=2, patch=camo_p, patch_blend=0.45)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (54, 58, 42), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (40, 42, 34), rivets=False)

    # Radar dome cream-olive ("era_tile"), rubber skirt, gun sleeve, steel stowage
    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (148, 146, 128), (186, 184, 165), (96, 94, 82), rivets=True, seams=2)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (32, 34, 32), (48, 50, 48), (18, 20, 18), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (68, 72, 58), (94, 98, 82), (42, 44, 36), rivets=True, seams=4)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (108, 102, 74), rivets=True, seams=2)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(82, 88, 64),
        tire_rgb=(30, 31, 30),
        optic_rgb=(42, 145, 96),
        accent_rgb=(58, 62, 48),
        accent_patch=track_p,
        accent_blend=0.30,
    )
    return atlas


def build_gepard_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("hull_tub", -1.12, 0.42, -1.95, 1.12, 1.28, 3.25, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.16, 1.22, -2.00, 1.16, 1.38, 3.30, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.10, side * 1.74), 1.08, -3.28,
               max(side * 1.10, side * 1.74), 1.36, 3.32, O, tex="armor_mid")
        mb.box(f"skirt_plate_{side}", min(side * 1.66, side * 1.78), 0.72, -3.12,
               max(side * 1.66, side * 1.78), 1.16, 3.18, O, tex="rubber_skirt")
        mb.box(f"fender_front_{side}", side * 1.42 - 0.32, 1.14, -3.62, side * 1.42 + 0.32, 1.28, -3.08,
               O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(side * 1.42, 1.22, -3.10))
        mb.box(f"headlight_{side}", side * 1.38 - 0.10, 1.18, -3.28, side * 1.38 + 0.10, 1.36, -3.08,
               O, tex="armor_dark", face_tex={"north": "headlight"})
        mb.box(f"taillight_{side}", side * 1.35 - 0.12, 1.02, 3.28, side * 1.35 + 0.12, 1.18, 3.38,
               O, tex="armor_dark", face_tex={"south": "slat_armor"})

    mb.box("front_upper_glacis", -1.14, 1.12, -3.58, 1.14, 1.28, -1.95, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.28, -1.95))
    mb.box("front_lower_glacis", -1.12, 0.44, -3.55, 1.12, 0.62, -2.62, O, tex="armor_dark",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.62))
    mb.box("front_core", -1.08, 0.56, -2.70, 1.08, 0.96, -1.90, O, tex="armor_hull_low")
    mb.box("driver_periscopes", 0.35, 1.36, -2.42, 0.85, 1.50, -2.05, O, tex="armor_dark", face_tex={"north": "optic"})
    mb.box("engine_deck_grill", -0.96, 1.36, 1.55, 0.96, 1.46, 3.02, O, tex="engine_vent")
    mb.box("rear_exhaust_port", -0.78, 0.82, 3.24, 0.78, 1.28, 3.38, O, tex="gunmetal")
    return mb.elements


def build_gepard_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -0.98, 1.36, -1.02, 0.98, 1.50, 1.02, O, tex="armor_hull_low")
    mb.box("turret_core", -1.08, 1.48, -1.15, 1.08, 2.26, 1.45, O, tex="armor_mid")
    mb.box("turret_nose", -0.86, 1.54, -1.68, 0.86, 2.18, -1.12, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 2.16, -1.14))
    mb.box("turret_bustle", -0.96, 1.56, 1.42, 0.96, 2.24, 2.15, O, tex="armor_dark")

    # Signature Gepard wide gun-pod trunnion sponsons + smoke launchers
    for s in (-1, 1):
        mb.box(f"gun_sponson_{s}", min(s * 1.08, s * 1.46), 1.62, -0.35,
               max(s * 1.08, s * 1.46), 2.18, 0.65, O, tex="armor_light")
        mb.box(f"smoke_bank_{s}", min(s * 1.08, s * 1.26), 1.72, -1.05,
               max(s * 1.08, s * 1.26), 1.98, -0.62, O, tex="gunmetal")
        mb.box(f"periscope_pod_{s}", s * 0.56 - 0.18, 2.26, -0.75, s * 0.56 + 0.18, 2.52, -0.35, O,
               tex="armor_light", face_tex={"north": "optic"})

    # Front tracking radar dish & boom
    mb.box("track_radar_arm", -0.14, 2.18, -1.48, 0.14, 2.52, -1.02, O, tex="armor_dark")
    mb.box("track_radar_dish", -0.44, 2.32, -1.68, 0.44, 2.94, -1.42, O, tex="era_tile", face_tex={"north": "steel_bright"})

    # Rear MPDR wide search radar bar + mast
    mb.box("search_radar_mast", -0.20, 2.24, 1.38, 0.20, 3.08, 1.78, O, tex="armor_dark")
    mb.box("search_radar_bar", -1.24, 3.04, 1.42, 1.24, 3.68, 1.70, O, tex="era_tile", face_tex={"north": "steel_bright", "south": "armor_light"})
    mb.box("cmd_hatch", -0.62, 2.26, 0.05, -0.12, 2.38, 0.55, O, tex="armor_dark")
    mb.box("gnr_hatch", 0.12, 2.26, 0.05, 0.62, 2.38, 0.55, O, tex="armor_dark")
    return mb.elements


def build_gepard_gun(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.box("cradle_axle", -1.36, -0.18, -0.22, 1.36, 0.18, 0.22, O, tex="armor_dark")
    for s in (-1, 1):
        cx = s * 1.28
        mb.box(f"pod_housing_{s}", cx - 0.18, -0.24, -0.78, cx + 0.18, 0.24, 0.48, O, tex="armor_light")
        mb.oct_prism_z(f"kda_sleeve_{s}", cx, 0.0, 0.105, -2.05, -0.74, O, tex="barrel_olive")
        mb.oct_prism_z(f"kda_tube_{s}", cx, 0.0, 0.072, -4.35, -2.05, O, tex="gunmetal")
        mb.oct_prism_z(f"kda_muzzle_{s}", cx, 0.0, 0.095, -4.68, -4.32, O, tex="steel_bright", end_tex="rubber_tire")
    return mb.elements


# ==============================================================================
# 6. 2K22 TUNGUSKA (ЗСУ)
# ==============================================================================
def build_tunguska_atlas() -> TextureAtlas:
    deck_p = load_patch_rgb("tunguska/tex_0.png", 64, 64, "crop=192:192:180:200", REF_SUP_DIR)
    hull_p = load_patch_rgb("tunguska/tex_0.png", 64, 64, "crop=192:192:450:260", REF_SUP_DIR)
    metal_p = load_patch_rgb("tunguska/tex_0.png", 64, 64, "crop=128:128:350:660", REF_SUP_DIR)

    base = (82, 88, 60)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (96, 102, 70), rivets=True, seams=2, patch=hull_p, patch_blend=0.50)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (80, 86, 58), rivets=True, seams=2, patch=deck_p, patch_blend=0.50)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (56, 60, 42), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (44, 46, 34), rivets=False)

    # 9M311 SAM launch canister olive-grey ("era_tile"), rubber mudguard, steel barrel jacket, dish grey
    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (92, 98, 72), (118, 124, 92), (54, 58, 42), rivets=True, seams=2, patch=metal_p, patch_blend=0.35)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (30, 31, 29), (44, 46, 42), (18, 19, 17), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (74, 78, 60), rivets=False, seams=4, patch=metal_p, patch_blend=0.35)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (132, 136, 134), (168, 172, 170), (88, 92, 90), rivets=True)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(84, 90, 62),
        tire_rgb=(28, 29, 28),
        optic_rgb=(56, 138, 168),
        accent_rgb=(62, 66, 48),
    )
    return atlas


def build_tunguska_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("hull_tub", -1.06, 0.42, -1.85, 1.06, 1.28, 3.05, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.14, 1.22, -1.90, 1.14, 1.38, 3.10, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.06, side * 1.68), 1.06, -3.02,
               max(side * 1.06, side * 1.68), 1.36, 3.08, O, tex="armor_mid")
        mb.box(f"mudflap_{side}", min(side * 1.56, side * 1.69), 0.84, -2.92,
               max(side * 1.56, side * 1.69), 1.14, 2.95, O, tex="rubber_skirt")
        mb.box(f"headlight_{side}", side * 1.24 - 0.11, 1.18, -3.08, side * 1.24 + 0.11, 1.36, -2.86,
               O, tex="armor_dark", face_tex={"north": "headlight"})
        mb.box(f"taillight_{side}", side * 1.25 - 0.12, 1.04, 3.05, side * 1.25 + 0.12, 1.20, 3.16,
               O, tex="armor_dark", face_tex={"south": "slat_armor"})

    mb.box("front_glacis", -1.10, 1.08, -3.25, 1.10, 1.28, -1.85, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.28, -1.85))
    mb.box("front_beak", -1.06, 0.46, -3.18, 1.06, 0.98, -1.85, O, tex="armor_dark")
    # Distinct Tunguska center driver cab window hood
    mb.box("driver_hood", -0.42, 1.34, -2.65, 0.42, 1.54, -1.95, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("rear_louver_deck", -0.96, 1.36, 1.45, 0.96, 1.48, 2.88, O, tex="engine_vent")
    return mb.elements


def build_tunguska_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.04, 1.36, -1.04, 1.04, 1.50, 1.04, O, tex="armor_hull_low")
    mb.box("turret_body", -1.16, 1.48, -1.18, 1.16, 2.34, 1.38, O, tex="armor_mid")
    mb.box("turret_front_slope", -1.04, 1.52, -1.62, 1.04, 2.26, -1.16, O, tex="armor_light")
    mb.box("turret_bustle", -1.08, 1.56, 1.36, 1.08, 2.30, 2.08, O, tex="armor_dark")

    # Signature 4-tube 9M311 SAM missile clusters on both flanks (2x2 tubes per side!)
    for s in (-1, 1):
        mb.box(f"sam_pylon_{s}", min(s * 1.15, s * 1.44), 1.62, -0.35, max(s * 1.15, s * 1.44), 2.18, 0.72, O, tex="armor_dark")
        for row in (1.72, 2.06):
            for col in (1.46, 1.78):
                cx = s * col
                mb.oct_prism_z(f"sam_{s}_{int(row*10)}_{int(col*10)}", cx, row, 0.135, -1.18, 1.02, O, tex="era_tile", end_tex="fuel_drum")

    # Tracking dish radar front + parabolic 1RL144M search dish rear
    mb.box("front_track_dish", -0.36, 2.34, -1.35, 0.36, 2.86, -0.92, O, tex="fuel_drum", face_tex={"north": "optic"})
    mb.box("sight_cupola", -0.82, 2.34, -0.85, -0.44, 2.66, -0.45, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("search_mast", -0.22, 2.32, 1.25, 0.22, 3.02, 1.65, O, tex="armor_dark")
    mb.box("search_dish_bar", -1.36, 2.98, 1.32, 1.36, 3.68, 1.62, O, tex="fuel_drum", face_tex={"north": "steel_bright"})
    return mb.elements


def build_tunguska_gun(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.box("gun_axle", -1.04, -0.18, -0.22, 1.04, 0.18, 0.22, O, tex="armor_dark")
    for s in (-1, 1):
        cx = s * 0.92
        mb.box(f"breech_2a38_{s}", cx - 0.18, -0.28, -0.72, cx + 0.18, 0.28, 0.42, O, tex="armor_light")
        for dy in (-0.11, 0.11):
            mb.oct_prism_z(f"barrel_2a38_{s}_{int(dy*100)}", cx, dy, 0.068, -3.95, -0.70, O, tex="barrel_olive")
            mb.oct_prism_z(f"muzzle_2a38_{s}_{int(dy*100)}", cx, dy, 0.082, -4.18, -3.92, O, tex="gunmetal", end_tex="rubber_tire")
    return mb.elements


# ==============================================================================
# 7. M109A6 PALADIN (САУ)
# ==============================================================================
def build_paladin_atlas() -> TextureAtlas:
    turret_p = load_patch_rgb("paladin/tex_3.png", 64, 64, "crop=256:256:80:40", REF_SUP_DIR)
    hull_p = load_patch_rgb("paladin/tex_3.png", 64, 64, "crop=256:256:250:550", REF_SUP_DIR)
    track_p = load_patch_rgb("paladin/tex_1.png", 64, 64, "crop=256:256:128:256", REF_SUP_DIR)

    base = (128, 118, 92)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (150, 138, 108), rivets=True, seams=2, patch=turret_p, patch_blend=0.35)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (128, 118, 92), rivets=True, seams=2, patch=hull_p, patch_blend=0.35)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (92, 85, 66), rivets=True)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (64, 59, 46), rivets=False)

    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (142, 130, 98), rivets=True, seams=2)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (40, 38, 34), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (138, 128, 100), rivets=False, seams=4)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (108, 98, 72), rivets=True, seams=2)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(134, 124, 96),
        tire_rgb=(36, 35, 32),
        optic_rgb=(38, 102, 162),
        accent_rgb=(82, 76, 62),
        accent_patch=track_p,
        accent_blend=0.30,
    )
    return atlas


def build_paladin_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("hull_tub", -1.16, 0.44, -2.65, 1.16, 1.48, 3.25, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.24, 1.38, -2.55, 1.24, 1.56, 3.30, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.15, side * 1.72), 1.08, -3.20,
               max(side * 1.15, side * 1.72), 1.46, 3.30, O, tex="armor_mid")
        mb.box(f"headlight_{side}", side * 1.32 - 0.11, 1.26, -3.32, side * 1.32 + 0.11, 1.44, -3.10,
               O, tex="armor_dark", face_tex={"north": "headlight"})
        # Signature rear hydraulic artillery recoil spades!
        mb.box(f"spade_{side}", side * 1.02 - 0.28, 0.48, 3.26, side * 1.02 + 0.28, 1.36, 3.58, O, tex="armor_dark")

    mb.box("front_glacis", -1.22, 1.12, -3.36, 1.22, 1.44, -2.45, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.44, -2.45))
    mb.box("front_engine_grill", 0.15, 1.52, -2.48, 1.08, 1.62, -1.25, O, tex="engine_vent")
    mb.box("driver_cab_hatch", -1.05, 1.52, -2.35, -0.35, 1.72, -1.55, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("travel_lock_frame", -0.28, 1.48, -3.15, 0.28, 1.66, -2.65, O, tex="gunmetal")
    return mb.elements


def build_paladin_turret(atlas: TextureAtlas) -> list[dict]:
    # Turret ring at turretRingZ = -0.35m (classic aft-mounted M109A6 Paladin boxy turret!)
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.08, 1.50, -1.05, 1.08, 1.62, 1.05, O, tex="armor_hull_low")
    mb.box("turret_main", -1.46, 1.60, -1.08, 1.46, 2.52, 2.28, O, tex="armor_mid")
    mb.box("turret_roof", -1.36, 2.48, -0.95, 1.36, 2.62, 2.18, O, tex="armor_light")
    mb.box("turret_face_slope", -1.16, 1.64, -1.52, 1.16, 2.44, -1.06, O, tex="armor_light")
    mb.box("bustle_rack", -1.26, 1.72, 2.28, 1.26, 2.38, 2.86, O, tex="era_tile")
    for s in (-1, 1):
        mb.box(f"side_stowage_{s}", min(s * 1.45, s * 1.62), 1.74, -0.25,
               max(s * 1.45, s * 1.62), 2.34, 1.95, O, tex="armor_dark")
        mb.box(f"antenna_{s}", s * 1.28 - 0.02, 2.58, 1.95, s * 1.28 + 0.02, 4.05, 1.99, O, tex="gunmetal")
    mb.box("cmd_cupola", 0.36, 2.60, -0.45, 0.98, 2.94, 0.18, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("cupola_mg", 0.62, 2.94, -1.25, 0.70, 3.06, -0.20, O, tex="gunmetal")
    return mb.elements


def build_paladin_gun(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.box("gun_mantlet", -0.46, -0.34, -0.58, 0.46, 0.34, 0.45, O, tex="armor_dark")
    mb.box("recoil_cradle", -0.30, -0.26, -1.25, 0.30, 0.28, -0.55, O, tex="armor_light")
    mb.oct_prism_z("howitzer_rear", 0.0, 0.0, 0.175, -2.55, -1.18, O, tex="barrel_olive")
    mb.oct_prism_z("bore_evacuator", 0.0, 0.0, 0.235, -3.45, -2.55, O, tex="armor_light")
    mb.oct_prism_z("howitzer_fwd", 0.0, 0.0, 0.155, -4.95, -3.45, O, tex="barrel_olive")
    # Chunky 155mm twin-baffle slotted muzzle brake
    mb.box("muzzle_brake_body", -0.30, -0.20, -5.48, 0.30, 0.20, -4.92, O, tex="gunmetal", face_tex={"north": "rubber_tire"})
    return mb.elements


# ==============================================================================
# 8. 2S35 KOALITSIYA-SV (САУ)
# ==============================================================================
def build_koalitsiya_atlas() -> TextureAtlas:
    hull_p = load_patch_rgb("koalitsiya/tex_0.jpg", 64, 64, "crop=256:256:220:200", REF_SUP_DIR)
    turret_p = load_patch_rgb("koalitsiya/tex_0.jpg", 64, 64, "crop=256:256:1050:100", REF_SUP_DIR)
    side_p = load_patch_rgb("koalitsiya/tex_0.jpg", 64, 64, "crop=256:256:1100:400", REF_SUP_DIR)

    base = (72, 88, 76)
    atlas = TextureAtlas(base)
    atlas.draw_bevel_panel("armor_light", 0, 0, 64, 64, (86, 104, 90), rivets=True, seams=2, patch=turret_p, patch_blend=0.45)
    atlas.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (70, 86, 74), rivets=True, seams=2, patch=hull_p, patch_blend=0.45)
    atlas.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (50, 62, 54), rivets=True, patch=side_p, patch_blend=0.35)
    atlas.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (36, 44, 38), rivets=False)

    atlas.draw_bevel_panel("era_tile", 0, 64, 64, 64, (64, 80, 68), rivets=True, seams=2, patch=side_p, patch_blend=0.45)
    atlas.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (29, 32, 30), rivets=True, seams=4)
    atlas.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (74, 90, 78), rivets=False, seams=4)
    atlas.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (58, 72, 62), rivets=True)

    atlas.draw_common_rows(
        base,
        wheel_rgb=(78, 94, 82),
        tire_rgb=(28, 30, 29),
        optic_rgb=(42, 152, 108),
        accent_rgb=(48, 58, 52),
    )
    return atlas


def build_koalitsiya_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("hull_tub", -1.14, 0.42, -2.05, 1.14, 1.32, 3.25, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.18, 1.24, -2.10, 1.18, 1.42, 3.30, O, tex="armor_mid")
    for side in (-1, 1):
        mb.box(f"side_sponson_{side}", min(side * 1.10, side * 1.74), 1.08, -3.28,
               max(side * 1.10, side * 1.74), 1.38, 3.32, O, tex="armor_mid")
        mb.box(f"heavy_skirt_{side}", min(side * 1.64, side * 1.78), 0.72, -3.12,
               max(side * 1.64, side * 1.78), 1.18, 3.16, O, tex="era_tile")
        mb.box(f"headlight_{side}", side * 1.34 - 0.11, 1.18, -3.32, side * 1.34 + 0.11, 1.36, -3.10,
               O, tex="armor_dark", face_tex={"north": "headlight"})
        mb.box(f"taillight_{side}", side * 1.36 - 0.12, 1.06, 3.28, side * 1.36 + 0.12, 1.22, 3.40,
               O, tex="armor_dark", face_tex={"south": "slat_armor"})

    mb.box("front_glacis", -1.16, 1.14, -3.55, 1.16, 1.32, -2.05, O, tex="armor_light",
           rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.32, -2.05))
    mb.box("front_lower", -1.10, 0.48, -3.48, 1.10, 0.96, -2.02, O, tex="armor_dark")
    # Twin front crew hatches in hull
    for s in (-1, 1):
        mb.box(f"crew_hatch_{s}", s * 0.52 - 0.26, 1.38, -2.55, s * 0.52 + 0.26, 1.50, -1.95, O, tex="armor_light", face_tex={"north": "optic"})
    mb.box("engine_deck_grill", -0.98, 1.40, 1.55, 0.98, 1.50, 3.05, O, tex="engine_vent")
    return mb.elements


def build_koalitsiya_turret(atlas: TextureAtlas) -> list[dict]:
    # Signature huge angular unmanned 2S35 Koalitsiya-SV turret
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 1.0, 0.0)
    mb.box("turret_ring", -1.12, 1.38, -1.12, 1.12, 1.52, 1.12, O, tex="armor_hull_low")
    mb.box("turret_core", -1.48, 1.50, -1.25, 1.48, 2.52, 2.55, O, tex="armor_mid")
    mb.box("turret_roof", -1.36, 2.48, -1.05, 1.36, 2.64, 2.45, O, tex="armor_light")
    mb.box("turret_beak", -1.20, 1.58, -1.85, 1.20, 2.44, -1.22, O, tex="armor_light")
    mb.box("turret_bustle_ext", -1.38, 1.66, 2.48, 1.38, 2.48, 3.15, O, tex="armor_dark")
    # Kord 12.7mm RWS cupola on unmanned turret roof
    mb.box("rws_pod", 0.42, 2.62, -0.35, 0.88, 2.96, 0.15, O, tex="armor_dark", face_tex={"north": "optic"})
    mb.box("rws_mg", 0.60, 2.86, -1.35, 0.68, 2.98, -0.10, O, tex="gunmetal")
    mb.box("cmd_optic", -0.82, 2.62, -0.55, -0.38, 2.94, -0.10, O, tex="armor_light", face_tex={"north": "optic"})
    for s in (-1, 1):
        mb.box(f"smoke_rack_{s}", min(s * 1.45, s * 1.62), 1.92, -0.95, max(s * 1.45, s * 1.62), 2.18, -0.35, O, tex="gunmetal")
        mb.box(f"ant_{s}", s * 1.26 - 0.02, 2.62, 2.25, s * 1.26 + 0.02, 4.15, 2.29, O, tex="gunmetal")
    return mb.elements


def build_koalitsiya_gun(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, 4.0)
    O = (0.0, 0.0, 0.0)
    mb.box("gun_mantlet", -0.44, -0.32, -0.55, 0.44, 0.32, 0.45, O, tex="armor_dark")
    mb.box("thermal_cuff", -0.26, -0.24, -1.45, 0.26, 0.24, -0.52, O, tex="armor_light")
    mb.oct_prism_z("barrel_2a88_rear", 0.0, 0.0, 0.155, -2.95, -1.40, O, tex="barrel_olive")
    mb.oct_prism_z("bore_evac", 0.0, 0.0, 0.215, -3.75, -2.95, O, tex="armor_light")
    mb.oct_prism_z("barrel_2a88_fwd", 0.0, 0.0, 0.140, -5.45, -3.75, O, tex="barrel_olive")
    # Slotted pepperpot muzzle brake (signature 2A88!)
    mb.oct_prism_z("muzzle_brake", 0.0, 0.0, 0.210, -5.92, -5.42, O, tex="gunmetal", end_tex="rubber_tire")
    mb.box("muzzle_radar_vel", -0.06, 0.20, -1.30, 0.06, 0.36, -0.85, O, tex="gunmetal")
    return mb.elements


def generate_tank(tank_id: str, atlas: TextureAtlas, hull_els: list[dict], turret_els: list[dict],
                  gun_els: list[dict], track_span: float,
                  turret_ring_z: float, gun_pivot_y: float, gun_pivot_z: float,
                  wheel_x: float, wheel_z_list: list[float], wheel_y_list: list[float]) -> None:
    tex_path = os.path.join(TEX_DIR_NS, f"{tank_id}.png")
    atlas.write_png(tex_path)

    wreck_tex_path = os.path.join(TEX_DIR_NS, f"{tank_id}_wreck.png")
    atlas.write_png(wreck_tex_path, atlas.make_wreck_buffer())

    parts = {
        "hull": hull_els,
        "turret": turret_els,
        "gun": gun_els,
        "wheel": build_wheel(atlas),
    }
    for p in range(4):
        parts[f"track_{p}"] = build_track_frame(atlas, p, half_span=track_span)

    model_dir = os.path.join(RP_DIR, "assets", "sunspire", "models", "item", tank_id)
    items_dir = os.path.join(RP_DIR, "assets", "sunspire", "items", tank_id)

    for name, els in parts.items():
        write_mc_model(os.path.join(model_dir, f"{name}.json"), els, tank_id)
        write_items_def(os.path.join(items_dir, f"{name}.json"), f"sunspire:item/{tank_id}/{name}")

    # Miniature 3D tank item for player inventory / hotbar / placement
    mini_els = build_miniature_tank(
        hull_els, turret_els, gun_els, parts["track_0"], parts["wheel"],
        turret_ring_z, gun_pivot_y, gun_pivot_z, wheel_x, wheel_z_list, wheel_y_list,
    )
    write_mc_model(os.path.join(RP_DIR, "assets", "sunspire", "models", "item", f"tank_{tank_id}.json"),
                   mini_els, tank_id, TANK_ITEM_DISPLAY)
    write_items_def(os.path.join(RP_DIR, "assets", "sunspire", "items", f"tank_{tank_id}.json"),
                    f"sunspire:item/tank_{tank_id}")

    wreck_map = {
        "hull_wreck": parts["hull"],
        "turret_wreck": parts["turret"],
        "gun_wreck": parts["gun"],
        "wheel_wreck": parts["wheel"],
        "track_wreck": parts["track_0"],
    }
    for name, els in wreck_map.items():
        write_mc_model(os.path.join(model_dir, f"{name}.json"), els, f"{tank_id}_wreck")
        write_items_def(os.path.join(items_dir, f"{name}.json"), f"sunspire:item/{tank_id}/{name}")

    bb_path = os.path.join(MODELS_DIR, f"{tank_id}.bbmodel")
    write_bbmodel(bb_path, tank_id, {
        "hull": parts["hull"], "turret": parts["turret"], "gun": parts["gun"],
        "wheel": parts["wheel"], "track": parts["track_0"],
    }, tex_path)
    print(f"[{tank_id}] hull={len(parts['hull'])}, turret={len(parts['turret'])}, gun={len(parts['gun'])}, mini={len(mini_els)} -> {bb_path}")


# ==============================================================================
# AIRCRAFT SECTION (Su-57 Felon, Su-25 Frogfoot, F-35A Lightning II, A-10C)
# Coordinate origin O = (0.0, 1.2, 0.0), su = 2.2 -> scale = 16.0 / 2.2 = 7.272727f
# ==============================================================================
AIR_SU = 2.2
AIR_ORIGIN = (0.0, 1.2, 0.0)


def _init_aircraft_common_rows(atlas: TextureAtlas, intake_rgb: tuple[int, int, int],
                                 nozzle_rgb: tuple[int, int, int], pylon_rgb: tuple[int, int, int],
                                 frame_rgb: tuple[int, int, int], glass_rgb: tuple[int, int, int],
                                 tint_rgb: tuple[int, int, int], nav_rgb: tuple[int, int, int] = (224, 52, 42)) -> None:
    # Row 1: intake_dark, nozzle_metal, pylon_ord, cockpit_frame
    atlas.draw_bevel_panel("intake_dark", 0, 64, 64, 64, intake_rgb, scale_rgb(intake_rgb, 1.3), (12, 14, 16), rivets=False)
    atlas.draw_bevel_panel("nozzle_metal", 64, 64, 64, 64, nozzle_rgb, scale_rgb(nozzle_rgb, 1.32), (18, 20, 22), rivets=True, seams=4)
    atlas.draw_bevel_panel("pylon_ord", 128, 64, 64, 64, pylon_rgb, rivets=True, seams=2)
    atlas.draw_bevel_panel("cockpit_frame", 192, 64, 64, 64, frame_rgb, rivets=True)
    # Row 2: canopy_glass, canopy_tint, rubber_tire, gear_strut
    atlas.draw_bevel_panel("canopy_glass", 0, 128, 64, 64, glass_rgb, scale_rgb(glass_rgb, 1.45, 25), scale_rgb(glass_rgb, 0.55), rivets=False)
    for i in range(10, 48):
        atlas.put(i, 128 + 54 - i, 210, 242, 255)
        atlas.put(i + 1, 128 + 54 - i, 150, 208, 235)
    atlas.regions["canopy_glass"] = (0, 128, 64, 192)
    atlas.draw_bevel_panel("canopy_tint", 64, 128, 64, 64, tint_rgb, scale_rgb(tint_rgb, 1.4, 18), scale_rgb(tint_rgb, 0.6), rivets=False)
    for i in range(10, 48):
        atlas.put(64 + i, 128 + 54 - i, 255, 238, 175)
    atlas.regions["canopy_tint"] = (64, 128, 128, 192)
    atlas.draw_bevel_panel("rubber_tire", 128, 128, 64, 64, (28, 30, 32), (46, 48, 52), (14, 15, 16), rivets=False)
    atlas.draw_bevel_panel("gear_strut", 192, 128, 64, 64, (148, 154, 160), (195, 202, 208), (92, 96, 102), rivets=True)
    # Row 3: engine_vent, nav_light, flame_core, flame_outer
    atlas.draw_bevel_panel("engine_vent", 0, 192, 64, 64, (36, 38, 42), rivets=False, seams=4)
    atlas.draw_bevel_panel("nav_light", 64, 192, 64, 64, nav_rgb, scale_rgb(nav_rgb, 1.35, 30), scale_rgb(nav_rgb, 0.6), rivets=False)
    atlas.draw_bevel_panel("flame_core", 128, 192, 64, 64, (140, 212, 255), (225, 248, 255), (72, 145, 235), rivets=False)
    atlas.draw_bevel_panel("flame_outer", 192, 192, 64, 64, (255, 148, 36), (255, 224, 110), (205, 76, 12), rivets=False)


def build_su57_atlas() -> TextureAtlas:
    top_p = load_patch_rgb("sukhoi_su-57_felon_-_fighter_jet_-_free/img_0_tex.png", 64, 64, "crop=256:256:520:480", REF_AIR_DIR)
    belly_p = load_patch_rgb("sukhoi_su-57_felon_-_fighter_jet_-_free/img_0_tex.png", 64, 64, "crop=192:192:150:480", REF_AIR_DIR)
    mark_p = load_patch_rgb("sukhoi_su-57_felon_-_fighter_jet_-_free/img_0_tex.png", 64, 64, "crop=128:128:630:860", REF_AIR_DIR)

    atlas = TextureAtlas((142, 145, 148))
    atlas.draw_bevel_panel("airframe_top", 0, 0, 64, 64, (146, 150, 154), rivets=True, seams=2, patch=top_p, patch_blend=0.65)
    atlas.draw_bevel_panel("airframe_side", 64, 0, 64, 64, (118, 124, 130), rivets=True, seams=2, patch=top_p, patch_blend=0.38)
    atlas.draw_bevel_panel("airframe_belly", 128, 0, 64, 64, (34, 72, 112), (56, 102, 148), (20, 44, 72), rivets=True, patch=belly_p, patch_blend=0.65)
    atlas.draw_bevel_panel("airframe_trim", 192, 0, 64, 64, (152, 155, 158), rivets=False, patch=mark_p, patch_blend=0.35)
    # Crisp VKS red star accent in center of airframe_trim
    atlas.fill_rect(192 + 22, 22, 20, 20, (242, 244, 246))
    atlas.fill_rect(192 + 25, 25, 14, 14, (194, 34, 42))

    _init_aircraft_common_rows(atlas, (28, 32, 36), (52, 56, 62), (108, 114, 122), (42, 46, 52),
                               (32, 54, 72), (52, 82, 104), nav_rgb=(194, 36, 44))
    return atlas


def build_su25_atlas() -> TextureAtlas:
    top_p = load_patch_rgb("su-25/img_0_tex.png", 64, 64, "crop=256:256:30:220", REF_AIR_DIR)
    green_p = load_patch_rgb("su-25/img_0_tex.png", 64, 64, "crop=192:192:760:480", REF_AIR_DIR)
    belly_p = load_patch_rgb("su-25/img_0_tex.png", 64, 64, "crop=192:192:110:430", REF_AIR_DIR)

    atlas = TextureAtlas((82, 92, 70))
    atlas.draw_bevel_panel("airframe_top", 0, 0, 64, 64, (86, 98, 76), rivets=True, seams=2, patch=top_p, patch_blend=0.72)
    atlas.draw_bevel_panel("airframe_side", 64, 0, 64, 64, (78, 90, 66), rivets=True, seams=2, patch=green_p, patch_blend=0.65)
    atlas.draw_bevel_panel("airframe_belly", 128, 0, 64, 64, (162, 178, 188), (194, 208, 218), (112, 126, 134), rivets=True, patch=belly_p, patch_blend=0.58)
    atlas.draw_bevel_panel("airframe_trim", 192, 0, 64, 64, (112, 82, 48), (146, 112, 68), (72, 50, 26), rivets=True)

    _init_aircraft_common_rows(atlas, (24, 26, 26), (48, 52, 54), (72, 82, 62), (46, 52, 42),
                               (42, 74, 88), (145, 118, 56), nav_rgb=(212, 52, 44))
    return atlas


def build_f35a_atlas() -> TextureAtlas:
    top_p = load_patch_rgb("f-35a_lightning_ii/img_12_tex.jpg", 64, 64, "crop=256:256:320:420", REF_AIR_DIR)
    trim_p = load_patch_rgb("f-35a_lightning_ii/img_12_tex.jpg", 64, 64, "crop=128:128:560:400", REF_AIR_DIR)

    atlas = TextureAtlas((76, 80, 86))
    atlas.draw_bevel_panel("airframe_top", 0, 0, 64, 64, (74, 78, 84), rivets=False, seams=2, patch=top_p, patch_blend=0.78)
    atlas.draw_bevel_panel("airframe_side", 64, 0, 64, 64, (66, 70, 76), rivets=False, seams=2, patch=top_p, patch_blend=0.60)
    atlas.draw_bevel_panel("airframe_belly", 128, 0, 64, 64, (58, 62, 68), rivets=False, patch=top_p, patch_blend=0.50)
    atlas.draw_bevel_panel("airframe_trim", 192, 0, 64, 64, (124, 129, 136), (156, 162, 168), (84, 88, 94), rivets=False, seams=4, patch=trim_p, patch_blend=0.55)

    _init_aircraft_common_rows(atlas, (20, 22, 24), (44, 48, 54), (78, 82, 88), (48, 52, 58),
                               (48, 124, 152), (176, 128, 38), nav_rgb=(196, 152, 56))
    return atlas


def build_a10c_atlas() -> TextureAtlas:
    top_p = load_patch_rgb("a-10c_thunderbolt_ii/img_28_tex.jpg", 64, 64, "crop=256:256:150:260", REF_AIR_DIR)
    side_p = load_patch_rgb("a-10c_thunderbolt_ii/img_28_tex.jpg", 64, 64, "crop=256:256:180:640", REF_AIR_DIR)
    yel_p = load_patch_rgb("a-10c_thunderbolt_ii/img_28_tex.jpg", 64, 64, "crop=128:128:780:840", REF_AIR_DIR)

    atlas = TextureAtlas((156, 163, 168))
    atlas.draw_bevel_panel("airframe_top", 0, 0, 64, 64, (162, 168, 174), rivets=True, seams=2, patch=top_p, patch_blend=0.68)
    atlas.draw_bevel_panel("airframe_side", 64, 0, 64, 64, (132, 138, 144), rivets=True, seams=2, patch=side_p, patch_blend=0.65)
    atlas.draw_bevel_panel("airframe_belly", 128, 0, 64, 64, (148, 154, 160), rivets=True, patch=top_p, patch_blend=0.45)
    atlas.draw_bevel_panel("airframe_trim", 192, 0, 64, 64, (236, 172, 24), (255, 212, 72), (168, 114, 12), rivets=False, patch=yel_p, patch_blend=0.35)

    _init_aircraft_common_rows(atlas, (24, 26, 28), (40, 44, 48), (112, 118, 124), (58, 62, 68),
                               (46, 86, 112), (82, 124, 148), nav_rgb=(218, 52, 40))
    return atlas


def _rocket_pod(mb: ModelBuilder, name: str, cx: float, cy: float, z0: float, z1: float, radius: float = 0.24) -> None:
    mb.box(f"{name}_pylon", cx - 0.08, cy + radius * 0.65, (z0 + z1) * 0.5 - 0.55,
           cx + 0.08, cy + radius + 0.28, (z0 + z1) * 0.5 + 0.55, AIR_ORIGIN, tex="pylon_ord")
    mb.oct_prism_z(name, cx, cy, radius, z0, z1, AIR_ORIGIN, tex="pylon_ord", end_tex="nav_light")


def build_su57_parts(atlas: TextureAtlas) -> dict[str, list[dict]]:
    O = AIR_ORIGIN
    # Fuselage
    mb = ModelBuilder(atlas, AIR_SU)
    top_bot = {"up": "airframe_top", "down": "airframe_belly"}
    # Radome + forward nose
    mb.box("nose_tip", -0.22, 1.06, -9.50, 0.22, 1.38, -8.35, O, tex="airframe_side")
    mb.box("nose_mid", -0.46, 0.96, -8.35, 0.46, 1.48, -6.50, O, tex="airframe_side", face_tex=top_bot)
    mb.box("nose_chine", -0.85, 1.10, -7.20, 0.85, 1.24, -4.20, O, tex="airframe_top", face_tex=top_bot)
    mb.box("irst_sensor", 0.08, 1.50, -6.40, 0.26, 1.68, -6.10, O, tex="canopy_glass")
    # Cockpits & dorsal spine
    mb.box("fwd_fuse", -0.78, 0.86, -6.50, 0.78, 1.54, -2.50, O, tex="airframe_side", face_tex=top_bot)
    mb.box("spine", -0.58, 1.42, -3.10, 0.58, 1.72, 4.40, O, tex="airframe_top")
    mb.box("center_blend", -1.45, 0.92, -2.80, 1.45, 1.46, 5.10, O, tex="airframe_top", face_tex=top_bot)
    mb.box("weapons_bay", -0.88, 0.74, -2.40, 0.88, 0.94, 4.20, O, tex="airframe_belly")
    # Broad LERX strakes
    for s in (-1, 1):
        mb.box(f"lerx_{s}_1", min(s * 0.75, s * 1.45), 1.16, -4.60, max(s * 0.75, s * 1.45), 1.30, -1.60, O, tex="airframe_top", face_tex=top_bot)
        mb.box(f"lerx_{s}_2", min(s * 1.25, s * 2.05), 1.14, -2.60, max(s * 1.25, s * 2.05), 1.30, 0.20, O, tex="airframe_top", face_tex=top_bot)
    # Wide twin nacelles + rectangular vectoring nozzles
    for s in (-1, 1):
        cx = s * 0.96
        mb.box(f"intake_lip_{s}", cx - 0.52, 0.72, -2.65, cx + 0.52, 1.34, -2.10, O, tex="airframe_side", face_tex={"north": "intake_dark", **top_bot})
        mb.box(f"nacelle_{s}", cx - 0.52, 0.70, -2.10, cx + 0.52, 1.56, 7.35, O, tex="airframe_side", face_tex=top_bot)
        mb.box(f"nozzle_{s}", cx - 0.44, 0.78, 7.35, cx + 0.44, 1.48, 8.85, O, tex="nozzle_metal", face_tex={"south": "intake_dark"})
    # Tail sting boom
    mb.box("tail_sting", -0.26, 0.98, 5.10, 0.26, 1.38, 9.25, O, tex="airframe_top", face_tex={"south": "airframe_trim"})
    # Internal 30mm GSh-30-1 starboard muzzle fairing
    mb.box("gun_port", 0.78, 1.30, -5.80, 0.96, 1.42, -4.00, O, tex="nozzle_metal")
    fuselage = mb.elements

    # Left & Right Wings
    wings = {}
    for side, s in (("left_wing", -1), ("right_wing", 1)):
        wm = ModelBuilder(atlas, AIR_SU)
        segs = [
            (1.45, 2.55, -1.00, 4.95),
            (2.55, 3.65, 0.00, 4.85),
            (3.65, 4.75, 1.10, 4.75),
            (4.75, 5.85, 2.25, 4.65),
            (5.85, 6.95, 3.35, 4.75),
        ]
        for idx, (xa, xb, z0, z1) in enumerate(segs):
            wm.box(f"{side}_{idx}", min(s * xa, s * xb), 1.10, z0, max(s * xa, s * xb), 1.30, z1, O,
                   tex="airframe_top", face_tex=top_bot)
        # VKS Star roundel accent pad on outer wing
        wm.box(f"{side}_star", min(s * 4.45, s * 5.45), 1.305, 3.05, max(s * 4.45, s * 5.45), 1.32, 3.95, O, tex="airframe_trim")
        wm.box(f"{side}_rail", min(s * 6.92, s * 7.10), 1.12, 3.10, max(s * 6.92, s * 7.10), 1.26, 5.10, O, tex="airframe_trim")
        _rocket_pod(wm, f"{side}_pod1", s * 2.95, 0.74, 0.90, 3.25, 0.22)
        _rocket_pod(wm, f"{side}_pod2", s * 4.35, 0.78, 2.20, 4.20, 0.19)
        wings[side] = wm.elements

    # Tail (canted twin V-tails + swept stabilators)
    tm = ModelBuilder(atlas, AIR_SU)
    for s in (-1, 1):
        tm.box(f"vtail_low_{s}", s * 1.48 - 0.10, 1.42, 5.45, s * 1.48 + 0.10, 2.65, 7.65, O,
               tex="airframe_side", rot_axis="z", rot_angle=s * -22.5, rot_pivot_m=(s * 1.48, 1.48, 6.55))
        tm.box(f"vtail_top_{s}", s * 1.88 - 0.08, 2.45, 6.25, s * 1.88 + 0.08, 3.35, 7.95, O,
               tex="airframe_trim", rot_axis="z", rot_angle=s * -22.5, rot_pivot_m=(s * 1.88, 2.55, 7.10))
        tm.box(f"hstab_in_{s}", min(s * 1.40, s * 2.55), 1.06, 5.80, max(s * 1.40, s * 2.55), 1.20, 8.20, O, tex="airframe_top", face_tex=top_bot)
        tm.box(f"hstab_out_{s}", min(s * 2.55, s * 3.85), 1.06, 6.80, max(s * 2.55, s * 3.85), 1.18, 8.65, O, tex="airframe_top", face_tex=top_bot)
    tail = tm.elements

    # Canopy
    cm = ModelBuilder(atlas, AIR_SU)
    cm.box("canopy_bow", -0.44, 1.52, -6.10, 0.44, 1.72, -5.65, O, tex="cockpit_frame")
    cm.box("canopy_fwd", -0.44, 1.54, -5.65, 0.44, 2.02, -4.35, O, tex="canopy_tint")
    cm.box("canopy_mid", -0.46, 1.54, -4.35, 0.46, 2.10, -3.10, O, tex="canopy_tint")
    cm.box("canopy_aft", -0.40, 1.50, -3.10, 0.40, 1.88, -2.35, O, tex="cockpit_frame")
    canopy = cm.elements

    # Landing Gear (touches y=0.0!)
    gm = ModelBuilder(atlas, AIR_SU)
    gm.box("nose_strut", -0.09, 0.32, -5.85, 0.09, 0.90, -5.67, O, tex="gear_strut")
    gm.box("nose_wheel", -0.22, 0.00, -6.02, 0.22, 0.42, -5.58, O, tex="rubber_tire")
    for s in (-1, 1):
        gm.box(f"main_strut_{s}", s * 1.70 - 0.11, 0.42, 0.95, s * 1.70 + 0.11, 1.15, 1.20, O, tex="gear_strut")
        gm.box(f"main_wheel_{s}", s * 1.70 - 0.20, 0.00, 0.72, s * 1.70 + 0.20, 0.62, 1.38, O, tex="rubber_tire")
    gear = gm.elements

    # Afterburner (relative to exhaust_origin = (0, 1.14, 8.85))
    ab_origin = (0.0, 1.14, 8.85)
    am = ModelBuilder(atlas, AIR_SU)
    for s in (-1, 1):
        cx = s * 0.96
        am.box(f"ab_outer_{s}", cx - 0.34, 0.88, 8.85, cx + 0.34, 1.40, 11.45, ab_origin, tex="flame_outer")
        am.box(f"ab_core_{s}", cx - 0.20, 0.98, 8.85, cx + 0.20, 1.30, 10.65, ab_origin, tex="flame_core")
    afterburner = am.elements

    return {
        "fuselage": fuselage,
        "left_wing": wings["left_wing"],
        "right_wing": wings["right_wing"],
        "tail": tail,
        "canopy": canopy,
        "gear": gear,
        "afterburner": afterburner,
    }


def build_su25_parts(atlas: TextureAtlas) -> dict[str, list[dict]]:
    O = AIR_ORIGIN
    mb = ModelBuilder(atlas, AIR_SU)
    top_bot = {"up": "airframe_top", "down": "airframe_belly"}
    # Sloped armored nose + laser glass
    mb.box("nose_cone", -0.26, 0.98, -7.70, 0.26, 1.34, -6.75, O, tex="airframe_trim")
    mb.box("laser_glass", -0.20, 1.14, -7.55, 0.20, 1.36, -7.15, O, tex="canopy_glass")
    mb.box("nose_slope", -0.52, 0.90, -6.75, 0.52, 1.50, -5.00, O, tex="airframe_side", face_tex=top_bot)
    mb.box("cannon_pod", -0.22, 0.72, -6.45, -0.02, 0.92, -4.60, O, tex="nozzle_metal")
    # Armored fuselage tub + high dorsal spine
    mb.box("cockpit_tub", -0.68, 0.84, -5.00, 0.68, 1.66, -2.40, O, tex="airframe_side", face_tex=top_bot)
    mb.box("center_fuse", -0.68, 0.82, -2.40, 0.68, 1.90, 4.90, O, tex="airframe_side", face_tex=top_bot)
    mb.box("tail_cone", -0.44, 1.00, 4.90, 0.44, 1.72, 7.50, O, tex="airframe_side", face_tex={"south": "airframe_trim", **top_bot})
    # Characteristic twin cheek R-95Sh nacelles
    for s in (-1, 1):
        cx = s * 0.94
        mb.box(f"nac_intake_{s}", cx - 0.34, 1.00, -1.85, cx + 0.34, 1.68, -1.35, O, tex="airframe_side", face_tex={"north": "intake_dark"})
        mb.box(f"nac_body_{s}", cx - 0.38, 0.96, -1.35, cx + 0.38, 1.72, 4.95, O, tex="airframe_side", face_tex=top_bot)
        mb.box(f"nac_nozzle_{s}", cx - 0.30, 1.04, 4.95, cx + 0.30, 1.64, 5.45, O, tex="nozzle_metal", face_tex={"south": "intake_dark"})
    fuselage = mb.elements

    # High shoulder wings + 6 big rocket pods + wingtip brake pods
    wings = {}
    for side, s in (("left_wing", -1), ("right_wing", 1)):
        wm = ModelBuilder(atlas, AIR_SU)
        segs = [
            (0.95, 2.40, -1.30, 1.50),
            (2.40, 4.00, -0.80, 1.75),
            (4.00, 5.55, -0.25, 1.95),
            (5.55, 6.95, 0.30, 2.05),
        ]
        for idx, (xa, xb, z0, z1) in enumerate(segs):
            wm.box(f"{side}_{idx}", min(s * xa, s * xb), 1.62, z0, max(s * xa, s * xb), 1.84, z1, O,
                   tex="airframe_top", face_tex=top_bot)
        # Signature wingtip cigar pods
        wm.box(f"{side}_tippod", min(s * 6.82, s * 7.22), 1.48, -0.10, max(s * 6.82, s * 7.22), 1.90, 2.65, O, tex="airframe_trim")
        # 3 heavy rocket pods per wing (heaviest air-to-ground ordnance!)
        _rocket_pod(wm, f"{side}_ub1", s * 2.15, 1.16, -1.35, 1.60, 0.28)
        _rocket_pod(wm, f"{side}_ub2", s * 3.65, 1.18, -1.00, 1.80, 0.27)
        _rocket_pod(wm, f"{side}_s24", s * 5.15, 1.24, -0.85, 2.15, 0.22)
        wings[side] = wm.elements

    # Tail (tall single swept fin + low horizontal stabilizers)
    tm = ModelBuilder(atlas, AIR_SU)
    tm.box("vfin_base", -0.14, 1.70, 3.80, 0.14, 2.85, 6.85, O, tex="airframe_side")
    tm.box("vfin_mid", -0.11, 2.85, 4.65, 0.11, 3.80, 7.15, O, tex="airframe_top")
    tm.box("vfin_cap", -0.12, 3.80, 5.20, 0.12, 4.25, 7.35, O, tex="airframe_trim")
    for s in (-1, 1):
        tm.box(f"hstab_{s}", min(s * 0.42, s * 2.75), 1.46, 5.45, max(s * 0.42, s * 2.75), 1.62, 7.35, O, tex="airframe_top", face_tex=top_bot)
    tail = tm.elements

    # Armored Canopy
    cm = ModelBuilder(atlas, AIR_SU)
    cm.box("windscreen", -0.42, 1.64, -5.20, 0.42, 2.08, -4.45, O, tex="canopy_glass")
    cm.box("canopy_roof", -0.44, 1.66, -4.45, 0.44, 2.22, -2.85, O, tex="canopy_tint")
    cm.box("canopy_back", -0.48, 1.66, -2.85, 0.48, 2.10, -2.35, O, tex="cockpit_frame")
    canopy = cm.elements

    # Rugged Gear
    gm = ModelBuilder(atlas, AIR_SU)
    gm.box("nose_strut", -0.09, 0.28, -5.65, 0.09, 0.90, -5.45, O, tex="gear_strut")
    gm.box("nose_wheel", -0.18, 0.00, -5.85, 0.18, 0.46, -5.35, O, tex="rubber_tire")
    for s in (-1, 1):
        gm.box(f"main_strut_{s}", s * 1.38 - 0.10, 0.34, 0.65, s * 1.38 + 0.10, 1.25, 0.92, O, tex="gear_strut")
        gm.box(f"main_wheel_{s}", s * 1.38 - 0.19, 0.00, 0.42, s * 1.38 + 0.19, 0.64, 1.06, O, tex="rubber_tire")
    gear = gm.elements

    ab_origin = (0.0, 1.34, 5.45)
    am = ModelBuilder(atlas, AIR_SU)
    for s in (-1, 1):
        cx = s * 0.94
        am.box(f"ab_outer_{s}", cx - 0.26, 1.10, 5.45, cx + 0.26, 1.58, 7.55, ab_origin, tex="flame_outer")
        am.box(f"ab_core_{s}", cx - 0.15, 1.20, 5.45, cx + 0.15, 1.48, 6.85, ab_origin, tex="flame_core")
    afterburner = am.elements

    return {
        "fuselage": fuselage,
        "left_wing": wings["left_wing"],
        "right_wing": wings["right_wing"],
        "tail": tail,
        "canopy": canopy,
        "gear": gear,
        "afterburner": afterburner,
    }


def build_f35a_parts(atlas: TextureAtlas) -> dict[str, list[dict]]:
    O = AIR_ORIGIN
    mb = ModelBuilder(atlas, AIR_SU)
    top_bot = {"up": "airframe_top", "down": "airframe_belly"}
    # Chined stealth nose + EOTS sapphire chin sensor
    mb.box("radome_tip", -0.26, 1.08, -7.80, 0.26, 1.34, -6.75, O, tex="airframe_trim")
    mb.box("nose_chine", -0.68, 0.92, -6.75, 0.68, 1.46, -4.20, O, tex="airframe_side", face_tex=top_bot)
    mb.box("eots_chin", -0.18, 0.72, -5.65, 0.18, 0.92, -5.15, O, tex="canopy_glass")
    # DSI cheek intakes & thick muscular stealth body
    for s in (-1, 1):
        mb.box(f"dsi_intake_{s}", min(s * 0.68, s * 1.32), 0.90, -3.55, max(s * 0.68, s * 1.32), 1.48, -2.55, O,
               tex="airframe_side", face_tex={"north": "intake_dark"})
        mb.box(f"intake_trunk_{s}", min(s * 0.65, s * 1.28), 0.86, -2.55, max(s * 0.65, s * 1.28), 1.52, 4.60, O, tex="airframe_side", face_tex=top_bot)
    mb.box("main_fuse", -0.85, 0.78, -4.20, 0.85, 1.66, 5.75, O, tex="airframe_top", face_tex=top_bot)
    mb.box("spine_hump", -0.52, 1.62, -2.80, 0.52, 1.82, 4.20, O, tex="airframe_top")
    mb.box("gau22_fairing", -0.96, 1.44, -2.60, -0.56, 1.68, -0.60, O, tex="airframe_trim")
    # Single chunky sawtooth F135 nozzle
    mb.box("f135_collar", -0.68, 0.90, 5.75, 0.68, 1.60, 6.75, O, tex="airframe_trim")
    mb.box("f135_nozzle", -0.58, 0.94, 6.75, 0.58, 1.56, 7.60, O, tex="nozzle_metal", face_tex={"south": "intake_dark"})
    fuselage = mb.elements

    # Cropped delta wings + Beast-Mode rocket pods
    wings = {}
    for side, s in (("left_wing", -1), ("right_wing", 1)):
        wm = ModelBuilder(atlas, AIR_SU)
        segs = [
            (1.25, 2.35, -1.65, 3.45),
            (2.35, 3.45, -0.65, 3.30),
            (3.45, 4.55, 0.35, 3.15),
            (4.55, 5.45, 1.25, 3.05),
        ]
        for idx, (xa, xb, z0, z1) in enumerate(segs):
            wm.box(f"{side}_{idx}", min(s * xa, s * xb), 1.16, z0, max(s * xa, s * xb), 1.36, z1, O,
                   tex="airframe_top", face_tex=top_bot)
        wm.box(f"{side}_ram_tip", min(s * 5.20, s * 5.52), 1.18, 1.15, max(s * 5.20, s * 5.52), 1.34, 3.05, O, tex="airframe_trim")
        _rocket_pod(wm, f"{side}_hydra1", s * 2.55, 0.80, -0.45, 1.95, 0.22)
        _rocket_pod(wm, f"{side}_hydra2", s * 3.85, 0.82, 0.45, 2.55, 0.20)
        wings[side] = wm.elements

    # Tail (canted twin V-tails + clipped diamond horizontal stabs)
    tm = ModelBuilder(atlas, AIR_SU)
    for s in (-1, 1):
        tm.box(f"vtail_{s}", s * 1.05 - 0.09, 1.48, 4.45, s * 1.05 + 0.09, 3.35, 7.10, O,
               tex="airframe_side", rot_axis="z", rot_angle=s * -22.5, rot_pivot_m=(s * 1.05, 1.52, 5.80))
        tm.box(f"hstab_in_{s}", min(s * 0.72, s * 2.10), 1.16, 4.65, max(s * 0.72, s * 2.10), 1.30, 7.25, O, tex="airframe_top", face_tex=top_bot)
        tm.box(f"hstab_out_{s}", min(s * 2.10, s * 3.25), 1.16, 5.45, max(s * 2.10, s * 3.25), 1.28, 7.45, O, tex="airframe_trim", face_tex=top_bot)
    tail = tm.elements

    # Gold-amber stealth canopy
    cm = ModelBuilder(atlas, AIR_SU)
    cm.box("canopy_bow", -0.40, 1.50, -5.65, 0.40, 1.72, -5.25, O, tex="cockpit_frame")
    cm.box("canopy_fwd", -0.44, 1.52, -5.25, 0.44, 2.08, -3.65, O, tex="canopy_tint")
    cm.box("canopy_aft", -0.40, 1.54, -3.65, 0.40, 2.04, -2.75, O, tex="canopy_tint")
    canopy = cm.elements

    # Gear
    gm = ModelBuilder(atlas, AIR_SU)
    gm.box("nose_strut", -0.09, 0.28, -5.05, 0.09, 0.85, -4.87, O, tex="gear_strut")
    gm.box("nose_wheel", -0.17, 0.00, -5.22, 0.17, 0.44, -4.76, O, tex="rubber_tire")
    for s in (-1, 1):
        gm.box(f"main_strut_{s}", s * 1.48 - 0.10, 0.34, 0.85, s * 1.48 + 0.10, 1.10, 1.10, O, tex="gear_strut")
        gm.box(f"main_wheel_{s}", s * 1.48 - 0.18, 0.00, 0.65, s * 1.48 + 0.18, 0.60, 1.25, O, tex="rubber_tire")
    gear = gm.elements

    # Single massive F135 afterburner cone
    ab_origin = (0.0, 1.25, 7.60)
    am = ModelBuilder(atlas, AIR_SU)
    am.box("ab_outer", -0.46, 0.84, 7.60, 0.46, 1.66, 10.45, ab_origin, tex="flame_outer")
    am.box("ab_core", -0.28, 1.00, 7.60, 0.28, 1.50, 9.55, ab_origin, tex="flame_core")
    afterburner = am.elements

    return {
        "fuselage": fuselage,
        "left_wing": wings["left_wing"],
        "right_wing": wings["right_wing"],
        "tail": tail,
        "canopy": canopy,
        "gear": gear,
        "afterburner": afterburner,
    }


def build_a10c_parts(atlas: TextureAtlas) -> dict[str, list[dict]]:
    O = AIR_ORIGIN
    mb = ModelBuilder(atlas, AIR_SU)
    top_bot = {"up": "airframe_top", "down": "airframe_belly"}
    # Tubular armored Warthog fuselage + offset GAU-8 7-barrel rotary cannon!
    mb.box("nose_radome", -0.42, 0.94, -7.65, 0.42, 1.46, -6.55, O, tex="airframe_side", face_tex=top_bot)
    mb.oct_prism_z("gau8_barrel", -0.14, 0.92, 0.15, -8.35, -6.30, O, tex="nozzle_metal", end_tex="intake_dark")
    mb.box("gau8_muzzle", -0.28, 0.78, -8.38, 0.00, 1.06, -8.08, O, tex="nozzle_metal")
    mb.box("pave_penny", 0.36, 0.74, -6.80, 0.56, 0.94, -5.85, O, tex="pylon_ord", face_tex={"north": "canopy_glass"})
    mb.box("fwd_fuse", -0.68, 0.80, -6.55, 0.68, 1.60, -2.55, O, tex="airframe_side", face_tex=top_bot)
    mb.box("center_fuse", -0.78, 0.78, -2.55, 0.78, 1.62, 3.80, O, tex="airframe_side", face_tex=top_bot)
    mb.box("aft_fuse", -0.56, 0.92, 3.80, 0.56, 1.56, 7.60, O, tex="airframe_side", face_tex=top_bot)
    # SIGNATURE high-mounted twin TF34 turbofan engine pods above rear fuselage!
    for s in (-1, 1):
        cx = s * 1.28
        mb.box(f"eng_pylon_{s}", min(s * 0.45, s * 1.18), 1.44, 1.85, max(s * 0.45, s * 1.18), 2.15, 3.65, O, tex="airframe_side")
        mb.box(f"tf34_cowl_{s}", cx - 0.58, 1.82, 1.10, cx + 0.58, 2.92, 1.55, O, tex="airframe_top", face_tex={"north": "intake_dark"})
        mb.box(f"tf34_pod_{s}", cx - 0.62, 1.78, 1.55, cx + 0.62, 2.96, 4.35, O, tex="airframe_side", face_tex=top_bot)
        mb.box(f"tf34_nozzle_{s}", cx - 0.44, 1.94, 4.35, cx + 0.44, 2.78, 4.95, O, tex="nozzle_metal", face_tex={"south": "intake_dark"})
    fuselage = mb.elements

    # HUGE straight unswept wings + wheel fairing sponsons + 6 Hydra/Zuni rocket pods!
    wings = {}
    for side, s in (("left_wing", -1), ("right_wing", 1)):
        wm = ModelBuilder(atlas, AIR_SU)
        wm.box(f"{side}_root", min(s * 0.78, s * 3.10), 0.98, -1.75, max(s * 0.78, s * 3.10), 1.28, 1.35, O, tex="airframe_top", face_tex=top_bot)
        wm.box(f"{side}_mid", min(s * 3.10, s * 6.20), 1.02, -1.55, max(s * 3.10, s * 6.20), 1.28, 1.25, O, tex="airframe_top", face_tex=top_bot)
        wm.box(f"{side}_out", min(s * 6.20, s * 8.65), 1.08, -1.35, max(s * 6.20, s * 8.65), 1.30, 1.10, O, tex="airframe_top", face_tex=top_bot)
        # Drooped Hoerner wingtip
        wm.box(f"{side}_tip", min(s * 8.45, s * 8.85), 0.98, -1.25, max(s * 8.45, s * 8.85), 1.26, 1.25, O, tex="airframe_trim")
        # Characteristic protruding main-wheel sponson fairing on wing leading edge!
        wm.box(f"{side}_sponson", s * 2.65 - 0.28, 0.78, -2.15, s * 2.65 + 0.28, 1.22, 0.85, O, tex="airframe_belly")
        # 3 Hydra/Zuni rocket pods per wing!
        _rocket_pod(wm, f"{side}_zuni1", s * 1.90, 0.64, -1.55, 1.05, 0.22)
        _rocket_pod(wm, f"{side}_zuni2", s * 4.05, 0.66, -1.35, 1.15, 0.22)
        _rocket_pod(wm, f"{side}_zuni3", s * 5.85, 0.68, -1.15, 1.10, 0.20)
        wings[side] = wm.elements

    # Tail: wide H-tail with yellow/gold SP Spangdahlem fin tips!
    tm = ModelBuilder(atlas, AIR_SU)
    tm.box("htail_span", -3.55, 1.42, 5.45, 3.55, 1.60, 7.35, O, tex="airframe_top", face_tex=top_bot)
    for s in (-1, 1):
        fx = s * 3.48
        tm.box(f"vfin_low_{s}", fx - 0.12, 1.32, 5.35, fx + 0.12, 3.15, 7.45, O, tex="airframe_side")
        tm.box(f"vfin_sp_tip_{s}", fx - 0.13, 3.15, 5.60, fx + 0.13, 3.85, 7.35, O, tex="airframe_trim")
    tail = tm.elements

    # High forward bubble canopy
    cm = ModelBuilder(atlas, AIR_SU)
    cm.box("canopy_bow", -0.44, 1.54, -5.65, 0.44, 1.85, -5.20, O, tex="cockpit_frame")
    cm.box("canopy_bubble", -0.46, 1.56, -5.20, 0.46, 2.34, -3.20, O, tex="canopy_glass")
    cm.box("canopy_aft", -0.42, 1.56, -3.20, 0.42, 2.08, -2.55, O, tex="cockpit_frame")
    canopy = cm.elements

    # Gear (offset right nose gear + sponson main wheels!)
    gm = ModelBuilder(atlas, AIR_SU)
    gm.box("nose_strut", 0.20, 0.26, -5.55, 0.36, 0.85, -5.38, O, tex="gear_strut")
    gm.box("nose_wheel", 0.12, 0.00, -5.75, 0.44, 0.44, -5.28, O, tex="rubber_tire")
    for s in (-1, 1):
        gm.box(f"main_strut_{s}", s * 2.65 - 0.10, 0.30, -0.65, s * 2.65 + 0.10, 0.90, -0.40, O, tex="gear_strut")
        gm.box(f"main_wheel_{s}", s * 2.65 - 0.18, 0.00, -0.88, s * 2.65 + 0.18, 0.58, -0.25, O, tex="rubber_tire")
    gear = gm.elements

    ab_origin = (0.0, 2.36, 4.95)
    am = ModelBuilder(atlas, AIR_SU)
    for s in (-1, 1):
        cx = s * 1.28
        am.box(f"ab_outer_{s}", cx - 0.32, 2.04, 4.95, cx + 0.32, 2.68, 6.75, ab_origin, tex="flame_outer")
        am.box(f"ab_core_{s}", cx - 0.18, 2.18, 4.95, cx + 0.18, 2.54, 6.15, ab_origin, tex="flame_core")
    afterburner = am.elements

    return {
        "fuselage": fuselage,
        "left_wing": wings["left_wing"],
        "right_wing": wings["right_wing"],
        "tail": tail,
        "canopy": canopy,
        "gear": gear,
        "afterburner": afterburner,
    }


AIRCRAFT_ITEM_DISPLAY = {
    "gui": {"rotation": [32, 138, 0], "translation": [0, 0.5, 0], "scale": [0.95, 0.95, 0.95]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.70, 0.70, 0.70]},
    "fixed": {"rotation": [0, 90, 0], "translation": [0, 0.5, 0], "scale": [0.95, 0.95, 0.95]},
    "thirdperson_righthand": {"rotation": [15, 160, 0], "translation": [0, 3.0, 1.0], "scale": [0.72, 0.72, 0.72]},
    "thirdperson_lefthand": {"rotation": [15, 160, 0], "translation": [0, 3.0, 1.0], "scale": [0.72, 0.72, 0.72]},
    "firstperson_righthand": {"rotation": [8, 130, 0], "translation": [1.5, 2.5, 0], "scale": [0.74, 0.74, 0.74]},
    "firstperson_lefthand": {"rotation": [8, 130, 0], "translation": [1.5, 2.5, 0], "scale": [0.74, 0.74, 0.74]},
}


def build_miniature_aircraft(parts: dict[str, list[dict]]) -> list[dict]:
    """Combines full airframe parts into a crisp [0..16] 3D inventory item."""
    combined: list[dict] = []
    for k in ("fuselage", "left_wing", "right_wing", "tail", "canopy", "gear"):
        combined.extend(clone_shifted_elements(parts[k], 0.0, 0.0, 0.0))

    mini_scale = 0.30
    scaled: list[dict] = []
    for el in combined:
        f = [round(max(-15.5, min(31.5, 8.0 + (v - 8.0) * mini_scale)), 4) for v in el["from"]]
        t = [round(max(-15.5, min(31.5, 8.0 + (v - 8.0) * mini_scale)), 4) for v in el["to"]]
        ne = {"name": el["name"], "from": f, "to": t, "faces": el["faces"]}
        if "rotation" in el:
            rot = dict(el["rotation"])
            rot["origin"] = [round(8.0 + (v - 8.0) * mini_scale, 4) for v in rot["origin"]]
            ne["rotation"] = rot
        scaled.append(ne)
    return scaled


def generate_aircraft(plane_id: str, atlas: TextureAtlas, parts: dict[str, list[dict]]) -> None:
    tex_path = os.path.join(TEX_DIR_NS, f"{plane_id}.png")
    atlas.write_png(tex_path)

    wreck_tex_path = os.path.join(TEX_DIR_NS, f"{plane_id}_wreck.png")
    atlas.write_png(wreck_tex_path, atlas.make_wreck_buffer())

    model_dir = os.path.join(RP_DIR, "assets", "sunspire", "models", "item", plane_id)
    items_dir = os.path.join(RP_DIR, "assets", "sunspire", "items", plane_id)

    for name, els in parts.items():
        write_mc_model(os.path.join(model_dir, f"{name}.json"), els, plane_id)
        write_items_def(os.path.join(items_dir, f"{name}.json"), f"sunspire:item/{plane_id}/{name}")

    for name in ("fuselage", "left_wing", "right_wing", "tail"):
        write_mc_model(os.path.join(model_dir, f"{name}_wreck.json"), parts[name], f"{plane_id}_wreck")
        write_items_def(os.path.join(items_dir, f"{name}_wreck.json"), f"sunspire:item/{plane_id}/{name}_wreck")

    mini_els = build_miniature_aircraft(parts)
    write_mc_model(os.path.join(RP_DIR, "assets", "sunspire", "models", "item", f"plane_{plane_id}.json"),
                   mini_els, plane_id, AIRCRAFT_ITEM_DISPLAY)
    write_items_def(os.path.join(RP_DIR, "assets", "sunspire", "items", f"plane_{plane_id}.json"),
                    f"sunspire:item/plane_{plane_id}")

    bb_path = os.path.join(MODELS_DIR, f"{plane_id}.bbmodel")
    write_bbmodel(bb_path, plane_id, {
        k: parts[k] for k in ("fuselage", "left_wing", "right_wing", "tail", "canopy", "gear")
    }, tex_path)
    total_els = sum(len(parts[k]) for k in ("fuselage", "left_wing", "right_wing", "tail", "canopy", "gear"))
    print(f"[{plane_id}] total_els={total_els}, mini={len(mini_els)} -> {bb_path}")


def main() -> None:
    w_z_8 = [2.65, 1.92, 1.15, 0.38, -0.39, -1.16, -1.92, -2.60]
    w_y_8 = [0.72, 0.42, 0.42, 0.42, 0.42, 0.42, 0.42, 0.72]
    w_z_9 = [2.80, 2.04, 1.36, 0.68, 0.00, -0.68, -1.36, -2.04, -2.75]
    w_y_9 = [0.72, 0.42, 0.42, 0.42, 0.42, 0.42, 0.42, 0.42, 0.72]

    t90_a = build_t90m_atlas()
    generate_tank(
        "t90m", t90_a,
        build_t90m_hull(t90_a), build_t90m_turret(t90_a),
        build_gun_generic(t90_a, length=5.62, radius=0.130, evac_z0=-3.20, evac_z1=-2.35),
        track_span=2.85,
        turret_ring_z=0.0, gun_pivot_y=0.78, gun_pivot_z=1.55,
        wheel_x=1.35, wheel_z_list=w_z_8, wheel_y_list=w_y_8,
    )

    leo_a = build_leopard_atlas()
    generate_tank(
        "leopard2a6m", leo_a,
        build_leopard_hull(leo_a), build_leopard_turret(leo_a),
        build_gun_generic(leo_a, length=5.92, radius=0.125, evac_z0=-3.10, evac_z1=-2.25, mantlet_w=0.36, mantlet_h=0.28),
        track_span=2.98,
        turret_ring_z=0.0, gun_pivot_y=0.80, gun_pivot_z=1.68,
        wheel_x=1.40, wheel_z_list=w_z_9, wheel_y_list=w_y_9,
    )

    ab_a = build_abrams_atlas()
    generate_tank(
        "m1a1", ab_a,
        build_abrams_hull(ab_a), build_abrams_turret(ab_a),
        build_gun_generic(ab_a, length=5.45, radius=0.130, evac_z0=-2.95, evac_z1=-2.15, mantlet_w=0.38, mantlet_h=0.28, has_mrs=False),
        track_span=2.98,
        turret_ring_z=0.0, gun_pivot_y=0.80, gun_pivot_z=1.60,
        wheel_x=1.44, wheel_z_list=w_z_9, wheel_y_list=w_y_9,
    )

    raam_a = build_raam_atlas()
    generate_tank(
        "raamsagol", raam_a,
        build_raam_hull(raam_a), build_raam_turret(raam_a),
        build_gun_generic(raam_a, length=5.40, radius=0.135, evac_z0=-2.85, evac_z1=-2.05, mantlet_w=0.32, mantlet_h=0.25),
        track_span=2.85,
        turret_ring_z=-0.48, gun_pivot_y=0.78, gun_pivot_z=1.55,
        wheel_x=1.38, wheel_z_list=w_z_8, wheel_y_list=w_y_8,
    )

    gep_a = build_gepard_atlas()
    generate_tank(
        "gepard", gep_a,
        build_gepard_hull(gep_a), build_gepard_turret(gep_a), build_gepard_gun(gep_a),
        track_span=2.98,
        turret_ring_z=0.0, gun_pivot_y=0.80, gun_pivot_z=1.15,
        wheel_x=1.40, wheel_z_list=w_z_9, wheel_y_list=w_y_9,
    )

    tung_a = build_tunguska_atlas()
    generate_tank(
        "tunguska", tung_a,
        build_tunguska_hull(tung_a), build_tunguska_turret(tung_a), build_tunguska_gun(tung_a),
        track_span=2.85,
        turret_ring_z=0.0, gun_pivot_y=0.78, gun_pivot_z=1.25,
        wheel_x=1.35, wheel_z_list=w_z_8, wheel_y_list=w_y_8,
    )

    pal_a = build_paladin_atlas()
    generate_tank(
        "paladin", pal_a,
        build_paladin_hull(pal_a), build_paladin_turret(pal_a), build_paladin_gun(pal_a),
        track_span=2.98,
        turret_ring_z=-0.35, gun_pivot_y=0.90, gun_pivot_z=1.35,
        wheel_x=1.40, wheel_z_list=w_z_9, wheel_y_list=w_y_9,
    )

    koal_a = build_koalitsiya_atlas()
    generate_tank(
        "koalitsiya", koal_a,
        build_koalitsiya_hull(koal_a), build_koalitsiya_turret(koal_a), build_koalitsiya_gun(koal_a),
        track_span=2.98,
        turret_ring_z=-0.15, gun_pivot_y=0.92, gun_pivot_z=1.55,
        wheel_x=1.40, wheel_z_list=w_z_9, wheel_y_list=w_y_9,
    )

    generate_equipment_items()

    su57_a = build_su57_atlas()
    generate_aircraft("su57", su57_a, build_su57_parts(su57_a))

    su25_a = build_su25_atlas()
    generate_aircraft("su25", su25_a, build_su25_parts(su25_a))

    f35a_a = build_f35a_atlas()
    generate_aircraft("f35a", f35a_a, build_f35a_parts(f35a_a))

    a10c_a = build_a10c_atlas()
    generate_aircraft("a10c", a10c_a, build_a10c_parts(a10c_a))

    mcmeta = {
        "pack": {
            "description": "Sunspire Modern Military Pack (4 MBTs, 2 SPAAGs, 2 SPGs, 4 Jets & Ordnance)",
            "min_format": [84, 0],
            "max_format": [97, 0],
        }
    }
    with open(os.path.join(RP_DIR, "pack.mcmeta"), "w", encoding="utf-8") as f:
        json.dump(mcmeta, f, indent=2)

    zip_path = os.path.join(ROOT, "sunspire_modern_resourcepack.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        for base, _, files in os.walk(RP_DIR):
            for fn in files:
                full = os.path.join(base, fn)
                zf.write(full, os.path.relpath(full, RP_DIR))
    print(f"Generated resourcepack zip: {zip_path}")


if __name__ == "__main__":
    main()
