#!/usr/bin/env python3
"""
Generates a clean, high-detail, Blockbench-style T-90M "Proryv" model
(models/t90m.bbmodel) and Minecraft 26.3 resource pack (t90m_resourcepack.zip)
using true angled geometry (22.5 / 45 deg plates, octagonal barrel/drums/wheels),
a crisp shaded 256x256 military texture, and 4 animated track frames.

Coordinate convention:
- Blockbench / JSON standard North-facing vehicle:
    Front = -Z (North), Rear = +Z (South), Right = +X (East), Left = -X (West), Up = +Y
- Scale: 4.0 JSON units = 1.0 block (used with ItemDisplay scale = 4.0f).
- Center pivot in JSON = (8, 8, 8).
- All element vertices strictly inside [-16.0, 32.0] to prevent Minecraft clipping.
"""

import base64
import json
import math
import os
import shutil
import struct
import uuid
import zipfile
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODELS_DIR = os.path.join(ROOT, "models")
RP_DIR = os.path.join(ROOT, "resourcepack")
if os.path.exists(RP_DIR):
    shutil.rmtree(RP_DIR)

TEX_DIR = os.path.join(RP_DIR, "assets", "minecraft", "textures", "item")
TEX_DIR_NS = os.path.join(RP_DIR, "assets", "t90m", "textures", "item")
ITEM_MODEL_DIR = os.path.join(RP_DIR, "assets", "t90m", "models", "item")
ITEMS_DEF_DIR = os.path.join(RP_DIR, "assets", "t90m", "items")

for d in (MODELS_DIR, TEX_DIR, TEX_DIR_NS, ITEM_MODEL_DIR, ITEMS_DEF_DIR):
    os.makedirs(d, exist_ok=True)

TEX_W = 256
TEX_H = 256


class TextureAtlas:
    """256x256 procedural shaded military texture atlas."""

    def __init__(self, w: int = TEX_W, h: int = TEX_H):
        self.w = w
        self.h = h
        # Base fill: clean dark olive 4BO
        self.buf = bytearray([69, 80, 52, 255] * (w * h))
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
        border_hi: tuple[int, int, int],
        border_lo: tuple[int, int, int],
        rivets: bool = True,
        seams: int = 0,
    ) -> None:
        self.fill_rect(x0, y0, w, h, base)
        # Subtle surface micro-variation (deterministic matte paint grain, not noisy camo)
        for y in range(y0, y0 + h):
            for x in range(x0, x0 + w):
                delta = ((x * 13 + y * 29) % 5) - 2
                i = (y * self.w + x) * 4
                self.buf[i] = max(0, min(255, self.buf[i] + delta))
                self.buf[i + 1] = max(0, min(255, self.buf[i + 1] + delta))
                self.buf[i + 2] = max(0, min(255, self.buf[i + 2] + delta))
        # Outer bevel
        for x in range(x0, x0 + w):
            self.put(x, y0, *border_hi)
            self.put(x, y0 + 1, *((c + b) // 2 for c, b in zip(base, border_hi)))
            self.put(x, y0 + h - 1, *border_lo)
        for y in range(y0, y0 + h):
            self.put(x0, y, *border_hi)
            self.put(x0 + w - 1, y, *border_lo)
        # Optional panel seams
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

    def build(self) -> None:
        # Row 0 (y=0..63): Olive armor shades (light, mid, dark, underside)
        self.draw_bevel_panel("armor_light", 0, 0, 64, 64, (84, 98, 63), (102, 117, 78), (58, 68, 43), rivets=True, seams=2)
        self.draw_bevel_panel("armor_mid", 64, 0, 64, 64, (69, 82, 52), (86, 100, 66), (47, 57, 35), rivets=True, seams=2)
        self.draw_bevel_panel("armor_dark", 128, 0, 64, 64, (53, 63, 40), (68, 80, 52), (35, 42, 26), rivets=True)
        self.draw_bevel_panel("armor_hull_low", 192, 0, 64, 64, (44, 51, 34), (55, 64, 43), (28, 33, 21), rivets=False)

        # Row 1 (y=64..127): ERA Relikt bricks, Rubber Skirt, Barrel shroud, Fuel Drum
        # ERA Relikt tile (2x2 brick grid)
        self.draw_bevel_panel("era_tile", 0, 64, 64, 64, (74, 88, 56), (95, 111, 73), (42, 50, 31), rivets=True, seams=2)
        for x in range(0, 64):
            self.put(x, 64 + 31, 40, 48, 30)
            self.put(x, 64 + 32, 95, 111, 73)

        # Side rubber skirt
        self.draw_bevel_panel("rubber_skirt", 64, 64, 64, 64, (33, 35, 32), (46, 48, 44), (20, 21, 19), rivets=True, seams=4)
        # Thermal barrel sleeve
        self.draw_bevel_panel("barrel_olive", 128, 64, 64, 64, (75, 88, 57), (96, 110, 74), (48, 58, 36), rivets=False, seams=4)
        # Rear fuel drum with rib rings
        self.draw_bevel_panel("fuel_drum", 192, 64, 64, 64, (62, 74, 46), (82, 96, 62), (39, 47, 29), rivets=False)
        for rx in (192 + 18, 192 + 44):
            for y in range(64, 128):
                self.put(rx, y, 42, 50, 31)
                self.put(rx + 1, y, 88, 102, 68)

        # Row 2 (y=128..191): Dark Gunmetal, Bright Steel Cleat, Tire Rubber, Wheel Hub
        self.draw_bevel_panel("gunmetal", 0, 128, 64, 64, (45, 48, 50), (66, 70, 73), (26, 28, 30), rivets=False)
        self.draw_bevel_panel("steel_bright", 64, 128, 64, 64, (132, 138, 142), (168, 174, 178), (82, 87, 90), rivets=False, seams=2)
        self.draw_bevel_panel("rubber_tire", 128, 128, 64, 64, (28, 29, 28), (41, 42, 40), (16, 17, 16), rivets=False)
        # Roadwheel inner rim / olive dish
        self.draw_bevel_panel("wheel_hub", 192, 128, 64, 64, (78, 92, 59), (105, 122, 82), (48, 58, 37), rivets=True)

        # Row 3 (y=192..255): Engine vents, Optics glass, Headlight, Slat armor
        # Engine grille slats
        self.fill_rect(0, 192, 64, 64, (48, 56, 37))
        for y in range(195, 253, 4):
            for x in range(3, 61):
                self.put(x, y, 18, 20, 16)
                self.put(x, y + 1, 24, 27, 21)
                self.put(x, y + 2, 74, 86, 58)
        self.regions["engine_vent"] = (0, 192, 64, 256)

        # Armored Sapphire-Cyan Optic (Sosna-U & Commander)
        self.draw_bevel_panel("optic", 64, 192, 64, 64, (28, 118, 148), (64, 196, 224), (16, 62, 82), rivets=False)
        for i in range(10, 46):
            self.put(64 + i, 192 + 54 - i, 165, 240, 255)
            self.put(64 + i + 1, 192 + 54 - i, 125, 215, 240)
        self.regions["optic"] = (64, 192, 128, 256)

        # Warm glowing headlight
        self.draw_bevel_panel("headlight", 128, 192, 64, 64, (238, 216, 145), (255, 246, 205), (165, 138, 68), rivets=False)
        # Slat armor / dark steel cage
        self.draw_bevel_panel("slat_armor", 192, 192, 64, 64, (58, 66, 46), (80, 90, 64), (36, 41, 28), rivets=False, seams=4)

    def uv(self, name: str, pad: float = 1.0) -> list[float]:
        """Returns Minecraft [0..16] UV coordinates for region."""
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
        """Creates a charred, soot-darkened and scorched-rust variant of the atlas."""
        out = bytearray(len(self.buf))
        for y in range(self.h):
            for x in range(self.w):
                i = (y * self.w + x) * 4
                r, g, b, a = self.buf[i], self.buf[i + 1], self.buf[i + 2], self.buf[i + 3]
                lum = int(0.299 * r + 0.587 * g + 0.114 * b)
                # Deterministic scorched soot + subtle burned-rust mottling
                scorch = ((x * 17 + y * 31) ^ (x * y)) & 15
                dark = max(12, min(68, int(lum * 0.34) - 4 + (scorch % 9)))
                rust_shift = 8 if (scorch > 10) else 2
                out[i] = min(82, dark + rust_shift)
                out[i + 1] = max(10, dark - 1)
                out[i + 2] = max(10, dark - 3)
                out[i + 3] = a
        return out


class ModelBuilder:
    """Helper producing rotated & axis-aligned elements in Blockbench/MC coordinates."""

    def __init__(self, atlas: TextureAtlas, scale_u: float = 4.0):
        self.atlas = atlas
        self.su = scale_u  # 4.0 JSON units per meter
        self.elements: list[dict] = []
        self.counter = 0

    def _m_to_j(self, x: float, y: float, z: float, origin_m: tuple[float, float, float]) -> tuple[float, float, float]:
        ox, oy, oz = origin_m
        return (
            8.0 + (x - ox) * self.su,
            8.0 + (y - oy) * self.su,
            8.0 + (z - oz) * self.su,
        )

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
        """
        Adds a box in local meters (x0..x1, y0..y1, z0..z1) relative to part origin_m.
        Front = -Z, Rear = +Z, Right = +X, Left = -X, Up = +Y.
        """
        fx, fy, fz = self._m_to_j(min(x0, x1), min(y0, y1), min(z0, z1), origin_m)
        tx, ty, tz = self._m_to_j(max(x0, x1), max(y0, y1), max(z0, z1), origin_m)

        for val in (fx, fy, fz, tx, ty, tz):
            if val < -15.99 or val > 31.99:
                raise ValueError(f"Element '{name}' out of MC [-16, 32] bounds: {fx, fy, fz} -> {tx, ty, tz}")

        ft = face_tex or {}
        faces = {}
        for face in ("north", "east", "south", "west", "up", "down"):
            uv = self.atlas.uv(ft.get(face, tex))
            faces[face] = {"uv": uv, "texture": "#0"}

        el: dict = {
            "name": name,
            "from": [round(fx, 4), round(fy, 4), round(fz, 4)],
            "to": [round(tx, 4), round(ty, 4), round(tz, 4)],
            "faces": faces,
        }
        if rot_axis and abs(rot_angle) > 0.01:
            rp = rot_pivot_m if rot_pivot_m is not None else (
                (x0 + x1) * 0.5, (y0 + y1) * 0.5, (z0 + z1) * 0.5
            )
            px, py, pz = self._m_to_j(rp[0], rp[1], rp[2], origin_m)
            el["rotation"] = {
                "angle": rot_angle,
                "axis": rot_axis,
                "origin": [round(px, 4), round(py, 4), round(pz, 4)],
            }
        self.elements.append(el)

    def oct_prism_z(
        self,
        name: str,
        cx: float, cy: float,
        radius: float,
        z0: float, z1: float,
        origin_m: tuple[float, float, float],
        tex: str = "barrel_olive",
        end_tex: str | None = None,
    ) -> None:
        """True regular 8-sided cylinder along Z (zero protruding star corners)."""
        w = radius * 0.4142
        r = radius
        ft = {"north": end_tex, "south": end_tex} if end_tex else None
        # 0 deg vertical & horizontal bars + +45 & -45 rotated bars form an exact regular octagon
        specs = [
            (w, r, None, 0.0),
            (r, w, None, 0.0),
            (w, r, "z", 45.0),
            (w, r, "z", -45.0),
        ]
        for idx, (hx, hy, axis, ang) in enumerate(specs):
            self.box(
                f"{name}_o{idx}",
                cx - hx, cy - hy, z0,
                cx + hx, cy + hy, z1,
                origin_m,
                tex=tex,
                face_tex=ft,
                rot_axis=axis,
                rot_angle=ang,
                rot_pivot_m=(cx, cy, (z0 + z1) * 0.5),
            )

    def oct_prism_x(
        self,
        name: str,
        x0: float, x1: float,
        cy: float, cz: float,
        radius: float,
        origin_m: tuple[float, float, float],
        tex: str = "fuel_drum",
    ) -> None:
        """True regular 8-sided cylinder along X (zero protruding star corners)."""
        w = radius * 0.4142
        r = radius
        specs = [
            (w, r, None, 0.0),
            (r, w, None, 0.0),
            (w, r, "x", 45.0),
            (w, r, "x", -45.0),
        ]
        for idx, (hy, hz, axis, ang) in enumerate(specs):
            self.box(
                f"{name}_ox{idx}",
                x0, cy - hy, cz - hz,
                x1, cy + hy, cz + hz,
                origin_m,
                tex=tex,
                rot_axis=axis,
                rot_angle=ang,
                rot_pivot_m=((x0 + x1) * 0.5, cy, cz),
            )


def build_hull(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, scale_u=4.0)
    O = (0.0, 1.0, 0.0)  # Pivot at ground + 1.0m

    # 1. Core armored hull tub (stops cleanly at z=-1.80 so sloped upper front glacis is never clipped!)
    mb.box("hull_tub", -1.06, 0.42, -1.80, 1.06, 1.32, 3.05, O, tex="armor_hull_low")
    mb.box("hull_deck", -1.10, 1.24, -1.85, 1.10, 1.38, 3.15, O, tex="armor_mid")
    # Side track sponsons left & right only (above tracks, clear of center sloped beak!)
    for side in (-1, 1):
        mb.box(
            f"side_sponson_{side}",
            min(side * 1.06, side * 1.68), 1.08, -3.15,
            max(side * 1.06, side * 1.68), 1.38, 3.15,
            O, tex="armor_mid",
        )

    # 2. Sloped Upper Front Glacis (VLD, sloped -22.5 deg cleanly from z=-1.85, y=1.28 down to nose z=-3.48, y=0.60)
    mb.box(
        "front_upper_glacis",
        -1.08, 1.12, -3.48,
        1.08, 1.28, -1.80,
        O,
        tex="armor_light",
        rot_axis="x", rot_angle=-22.5, rot_pivot_m=(0.0, 1.28, -1.85),
    )
    # Front Lower Glacis (NLD, sloped +22.5 deg from lower belly z=-2.50, y=0.42 up to nose tip z=-3.45)
    mb.box(
        "front_lower_glacis",
        -1.06, 0.42, -3.45,
        1.06, 0.60, -2.50,
        O,
        tex="armor_dark",
        rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 0.44, -2.50),
    )
    # Bulkhead filling behind upper/lower glacis so no hollow gaps underneath
    mb.box("front_glacis_core", -1.04, 0.56, -2.55, 1.04, 0.96, -1.78, O, tex="armor_hull_low")
    # Relikt ERA tiles on Upper Front Glacis (flush on top of the -22.5 deg sloped glacis!)
    for d in (0.58, 1.20):
        zc = -1.85 - d
        y_top = 1.28 - 0.4142 * d
        for col, xc in enumerate((-0.68, 0.0, 0.68)):
            mb.box(
                f"front_era_{col}_{int(d*10)}",
                xc - 0.30, y_top - 0.02, zc - 0.27,
                xc + 0.30, y_top + 0.11, zc + 0.27,
                O,
                tex="era_tile",
                rot_axis="x", rot_angle=-22.5, rot_pivot_m=(xc, y_top + 0.05, zc),
            )
    # Front tow hooks & rubber mudflap
    mb.box("front_mudflap", -1.08, 0.50, -3.55, 1.08, 0.68, -3.44, O, tex="rubber_skirt")
    for sx in (-1.0, 1.0):
        mb.box(f"tow_hook_{sx}", sx * 0.85 - 0.08, 0.48, -3.62, sx * 0.85 + 0.08, 0.62, -3.38, O, tex="gunmetal")
        # Front flared mudguards over tracks (sit cleanly above front track slope!)
        mb.box(
            f"fender_flared_{sx}",
            sx * 1.36 - 0.35, 1.14, -3.55,
            sx * 1.36 + 0.35, 1.28, -2.95,
            O, tex="armor_light", rot_axis="x", rot_angle=-22.5, rot_pivot_m=(sx * 1.36, 1.22, -3.00),
        )
        # Armored Headlights
        mb.box(
            f"headlight_case_{sx}",
            sx * 1.22 - 0.11, 1.16, -3.22,
            sx * 1.22 + 0.11, 1.34, -3.00,
            O, tex="armor_dark",
            face_tex={"north": "headlight"},
        )

    # 3. Driver position (periscope visor + front hatch, low-profile!)
    mb.box("driver_hood", -0.35, 1.32, -2.25, 0.35, 1.48, -1.78, O, tex="armor_light",
           face_tex={"north": "optic"})
    mb.box("driver_hatch", -0.32, 1.36, -1.78, 0.32, 1.44, -1.18, O, tex="armor_mid")

    # 4. Side Heavy Armored Skirts & Modular Relikt ERA Packs
    # Notice: Y starts at 0.60m, leaving bottom 60cm of roadwheels + tracks completely exposed!
    for side in (-1, 1):
        xs = side * 1.69
        xo = side * 1.84
        x_min, x_max = min(xs, xo), max(xs, xo)
        # Continuous upper fender lip
        mb.box(f"side_fender_{side}", side * 1.05, 1.24, -3.15, side * 1.80, 1.38, 3.12, O, tex="armor_mid")
        # Front rubber mud-box
        mb.box(f"side_skirt_front_{side}", min(side * 1.65, side * 1.80), 0.78, -3.10, max(side * 1.65, side * 1.80), 1.26, -2.30, O, tex="rubber_skirt")
        # 7 Relikt ERA heavy side modules
        for k in range(7):
            z0 = -2.25 + k * 0.72
            z1 = z0 + 0.66
            mb.box(f"side_era_{side}_{k}", x_min, 0.66, z0, x_max, 1.26, z1, O, tex="era_tile")
        # Lower exposed rubber skirt flap strip behind ERA
        mb.box(f"side_rubber_lip_{side}", min(side * 1.68, side * 1.76), 0.56, -2.25, max(side * 1.68, side * 1.76), 0.68, 2.85, O, tex="rubber_skirt")
        # Rear slat armor cage over sides of engine bay
        mb.box(f"side_slat_{side}", x_min, 0.72, 2.80, x_max, 1.28, 3.45, O, tex="slat_armor")

    # 5. Rear Engine Deck (MTO) + Exhaust + Lattice + Fuel Drums
    mb.box("engine_deck", -1.10, 1.32, 1.25, 1.10, 1.46, 3.18, O, tex="armor_mid",
           face_tex={"up": "engine_vent"})
    mb.box("engine_grille_left", -0.92, 1.45, 1.70, -0.15, 1.50, 2.85, O, tex="engine_vent")
    mb.box("engine_grille_right", 0.15, 1.45, 1.70, 0.92, 1.50, 2.85, O, tex="engine_vent")
    # Exhaust pipe on rear left
    mb.box("exhaust_shroud", -1.78, 1.06, 2.10, -1.50, 1.26, 2.95, O, tex="gunmetal")
    # Sloped rear hull plate (+22.5 deg so +Z rear edge drops down cleanly)
    mb.box("rear_plate", -1.35, 0.65, 3.05, 1.35, 1.36, 3.38, O, tex="slat_armor",
           rot_axis="x", rot_angle=22.5, rot_pivot_m=(0.0, 1.00, 3.22))
    # Two iconic horizontal 200L rear fuel drums (true 8-sided cylinders!)
    mb.oct_prism_x("fuel_drum_L", -1.15, -0.12, 1.44, 3.42, 0.28, O, tex="fuel_drum")
    mb.oct_prism_x("fuel_drum_R", 0.12, 1.15, 1.44, 3.42, 0.28, O, tex="fuel_drum")
    # Unditching log strapped below fuel drums
    mb.box("rear_log", -1.30, 0.94, 3.40, 1.30, 1.14, 3.60, O, tex="armor_dark")

    return mb.elements


def build_turret(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, scale_u=4.0)
    O = (0.0, 1.0, 0.0)  # Shares pivot (0, 1.0, 0) with hull

    # 1. Turret ring neck
    mb.box("turret_ring", -1.05, 1.36, -1.05, 1.05, 1.48, 1.05, O, tex="armor_hull_low")

    # 2. Welded main turret hull + sloped front cheeks + Relikt arrowhead ERA wedges!
    mb.box("turret_core", -1.25, 1.46, -1.10, 1.25, 2.12, 1.18, O, tex="armor_mid")
    mb.box("turret_roof", -1.18, 2.10, -0.95, 1.18, 2.22, 1.12, O, tex="armor_light")

    # Front Left & Right Angled Relikt ERA Cheeks (distinct T-90M V-wedge silhouette!)
    for side in (-1, 1):
        # Inner sloped wedge near gun mantlet
        mb.box(
            f"turret_wedge_in_{side}",
            side * 0.85 - 0.56, 1.48, -1.92,
            side * 0.85 + 0.56, 2.08, -0.95,
            O, tex="era_tile",
            rot_axis="y", rot_angle=side * -22.5,
            rot_pivot_m=(side * 0.85, 1.78, -1.45),
        )
        # Outer angled cheek flare + Relikt side packs
        mb.box(
            f"turret_wedge_out_{side}",
            side * 1.34 - 0.34, 1.48, -1.38,
            side * 1.34 + 0.34, 2.06, 0.65,
            O, tex="era_tile",
            rot_axis="y", rot_angle=side * -22.5,
            rot_pivot_m=(side * 1.34, 1.77, -0.40),
        )
        # Side skirt / Relikt ERA bags on turret flank
        mb.box(
            f"turret_side_pack_{side}",
            side * 1.56 - 0.16, 1.52, -0.45,
            side * 1.56 + 0.16, 2.04, 1.35,
            O, tex="armor_dark",
        )
        # Rear-side stowage boxes
        mb.box(
            f"turret_stow_{side}",
            side * 1.42 - 0.16, 1.55, 0.70,
            side * 1.42 + 0.16, 2.02, 1.85,
            O, tex="armor_mid",
        )

    # Sloped turret front roof glacis plate above mantlet (-22.5 deg slopes down toward -Z front)
    mb.box(
        "turret_front_slope",
        -0.90, 1.98, -1.78,
        0.90, 2.16, -0.82,
        O, tex="armor_light",
        rot_axis="x", rot_angle=-22.5,
        rot_pivot_m=(0.0, 2.16, -0.82),
    )

    # 3. Characteristic T-90M Rear Bustle (ammo stowage box + slat cage armor!)
    mb.box("turret_bustle", -1.16, 1.56, 1.15, 1.16, 2.18, 2.38, O, tex="armor_light")
    mb.box("turret_bustle_cage_back", -1.32, 1.50, 2.38, 1.32, 2.20, 2.54, O, tex="slat_armor")
    for side in (-1, 1):
        mb.box(
            f"turret_bustle_cage_side_{side}",
            side * 1.34 - 0.08, 1.50, 1.25,
            side * 1.34 + 0.08, 2.18, 2.52,
            O, tex="slat_armor",
        )

    # 4. Turret Roof Equipment
    # Gunner's "Sosna-U" primary thermal sight (+X right-front side)
    mb.box("sosna_u_housing", 0.42, 2.20, -1.08, 0.88, 2.58, -0.52, O, tex="armor_light",
           face_tex={"north": "optic"})
    mb.box("sosna_u_hood", 0.38, 2.54, -1.14, 0.92, 2.64, -0.48, O, tex="armor_dark")

    # Commander's "PK PAN" panoramic independent sight (-X left-mid)
    mb.box("pkpan_base", -0.78, 2.20, -0.18, -0.28, 2.48, 0.32, O, tex="armor_mid")
    mb.box("pkpan_head", -0.72, 2.48, -0.12, -0.34, 2.80, 0.26, O, tex="armor_light",
           face_tex={"north": "optic"})

    # Commander Cupola & Hatch + Gunner Hatch
    mb.box("cmd_cupola", -0.88, 2.18, -0.68, -0.22, 2.34, 0.02, O, tex="armor_dark")
    mb.box("gunner_hatch", 0.25, 2.18, -0.32, 0.92, 2.32, 0.34, O, tex="armor_dark")

    # Kord-MT 12.7mm Remote Weapon Station (+X / center-right behind Sosna-U)
    mb.box("rws_mount", 0.28, 2.22, 0.38, 0.62, 2.56, 0.72, O, tex="armor_dark")
    mb.box("rws_receiver", 0.34, 2.56, 0.12, 0.56, 2.78, 0.82, O, tex="gunmetal")
    mb.box("rws_ammo_box", 0.56, 2.52, 0.35, 0.78, 2.74, 0.68, O, tex="armor_light")
    mb.box("rws_barrel", 0.42, 2.64, -0.92, 0.48, 2.70, 0.12, O, tex="gunmetal")
    mb.box("rws_optic", 0.18, 2.56, 0.28, 0.34, 2.74, 0.56, O, tex="armor_mid",
           face_tex={"north": "optic"})

    # 902B "Tucha" Smoke Grenade Launchers (left & right turret cheeks, angled outward)
    for side in (-1, 1):
        for row in range(2):
            for tube in range(3):
                tx = side * (1.58 + tube * 0.09)
                ty = 1.62 + row * 0.14
                tz = -0.78 + tube * 0.15
                mb.box(
                    f"smoke_tube_{side}_{row}_{tube}",
                    tx - 0.045, ty - 0.045, tz - 0.18,
                    tx + 0.045, ty + 0.045, tz + 0.10,
                    O, tex="gunmetal",
                    rot_axis="x", rot_angle=22.5,
                    rot_pivot_m=(tx, ty, tz),
                )

    # OPBT Snorkel Tube + Radio Whip Antenna
    mb.box("snorkel_tube", -0.85, 2.18, 1.30, -0.60, 2.42, 2.32, O, tex="armor_dark")
    mb.box("antenna_base", -0.98, 2.18, 1.12, -0.84, 2.42, 1.26, O, tex="gunmetal")
    mb.box("antenna_mast", -0.93, 2.42, 1.17, -0.89, 3.85, 1.21, O, tex="gunmetal")

    return mb.elements


def build_gun(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, scale_u=4.0)
    O = (0.0, 0.0, 0.0)  # Pivot directly at gun trunnion!

    # Mantlet armored shield & canvas sleeve
    mb.box("gun_mantlet", -0.34, -0.26, -0.45, 0.34, 0.26, 0.42, O, tex="armor_dark")
    mb.box("gun_collar", -0.18, -0.18, -0.85, 0.18, 0.18, -0.42, O, tex="rubber_skirt")

    # 125mm 2A46M-5 smooth octagonal barrel extending 5.625m forward (-Z = -5.625m -> JSON Z = 8 - 22.5 = -14.5!)
    # Rear section (trunnion to bore evacuator)
    mb.oct_prism_z("barrel_rear", 0.0, 0.0, 0.135, -2.35, -0.80, O, tex="barrel_olive")
    # Thicker cylindrical Bore Evacuator ("эжектор")
    mb.oct_prism_z("bore_evacuator", 0.0, 0.0, 0.185, -3.20, -2.35, O, tex="armor_light")
    # Forward barrel section (thermal shroud + barrel tip)
    mb.oct_prism_z("barrel_mid", 0.0, 0.0, 0.125, -5.25, -3.20, O, tex="barrel_olive")
    # Muzzle sleeve & dark gun bore tip
    mb.oct_prism_z("barrel_muzzle", 0.0, 0.0, 0.140, -5.62, -5.25, O, tex="gunmetal", end_tex="rubber_tire")
    # Barrel clamp rings + Muzzle Reference Sensor ("УИП" mast on top of muzzle)
    for idx, zr in enumerate((-1.55, -3.85, -4.65)):
        mb.oct_prism_z(f"barrel_band_{idx}", 0.0, 0.0, 0.140, zr - 0.06, zr + 0.06, O, tex="gunmetal")
    mb.box("muzzle_ref_sensor", -0.025, 0.12, -5.54, 0.025, 0.30, -5.46, O, tex="gunmetal")

    return mb.elements


def build_wheel(atlas: TextureAtlas) -> list[dict]:
    mb = ModelBuilder(atlas, scale_u=4.0)
    O = (0.0, 0.0, 0.0)  # Pivot directly at wheel axle center!

    # Smooth circular octagon tire (radius 0.32m -> sits 100% inside track belt!)
    mb.oct_prism_x("tire", -0.22, 0.22, 0.0, 0.0, 0.32, O, tex="rubber_tire")
    # Olive steel rim dish
    mb.oct_prism_x("rim", -0.235, 0.235, 0.0, 0.0, 0.23, O, tex="wheel_hub")
    # Central axle hubcap
    mb.oct_prism_x("hubcap", -0.255, 0.255, 0.0, 0.0, 0.10, O, tex="gunmetal")
    # Asymmetric T-spoke + marker bolt (anti-aliasing rotation pattern: direction is always 100% readable!)
    mb.box("wheel_spoke_main", -0.245, -0.03, -0.22, 0.245, 0.03, 0.22, O, tex="steel_bright")
    mb.box("wheel_spoke_half", -0.245, 0.0, -0.03, 0.245, 0.22, 0.03, O, tex="steel_bright")
    mb.box("wheel_bolt_hi", -0.255, 0.12, -0.04, 0.255, 0.19, 0.04, O, tex="headlight")
    return mb.elements


def build_track_frame(atlas: TextureAtlas, phase: int) -> list[dict]:
    """
    Builds one smooth animated frame (phase 0..3) of a full tank track centered at X=0.
    Exact outer-tangent wrap around front idler (-2.70, 0.76, R=0.32), 6 roadwheels (Y=0.42, R=0.32),
    and rear drive sprocket (+2.65, 0.76, R=0.32) -> NO wheel can ever protrude outside the belt!
    """
    mb = ModelBuilder(atlas, scale_u=4.0)
    O = (0.0, 1.0, 0.0)  # Matches hull Y-pivot (pos.y + 1.0m)

    # Bottom ground belt (y = 0.02..0.10) reaching tangent points (-2.48 .. +2.43)
    mb.box("belt_bottom", -0.26, 0.02, -2.50, 0.26, 0.10, 2.45, O, tex="rubber_tire")
    # Top return belt (y = 1.06..1.14) above all wheels (-2.88 .. +2.83)
    mb.box("belt_top", -0.26, 1.06, -2.88, 0.26, 1.14, 2.83, O, tex="rubber_tire")

    # Lower-front 45-deg belt: exact outer tangent passing (-2.47, 0.06) -> (-3.17, 0.76) strictly outside idler!
    mb.box(
        "belt_front_slope",
        -0.26, 0.03, -3.48,
        0.26, 0.11, -2.43,
        O, tex="rubber_tire",
        rot_axis="x", rot_angle=45.0,
        rot_pivot_m=(0.0, 0.06, -2.47),
    )
    # Upper-front wrap around top-front corner of idler (-3.17, 0.76) -> (-2.85, 1.08)
    mb.box(
        "belt_front_top_wrap",
        -0.26, 1.05, -3.32,
        0.26, 1.13, -2.80,
        O, tex="rubber_tire",
        rot_axis="x", rot_angle=-45.0,
        rot_pivot_m=(0.0, 1.10, -2.85),
    )

    # Lower-rear 45-deg belt: exact outer tangent (+2.42, 0.06) -> (+3.12, 0.76) strictly outside sprocket!
    mb.box(
        "belt_rear_slope",
        -0.26, 0.03, 2.38,
        0.26, 0.11, 3.43,
        O, tex="rubber_tire",
        rot_axis="x", rot_angle=-45.0,
        rot_pivot_m=(0.0, 0.06, 2.42),
    )
    # Upper-rear wrap around top-rear corner of sprocket (+3.12, 0.76) -> (+2.80, 1.08)
    mb.box(
        "belt_rear_top_wrap",
        -0.26, 1.05, 2.75,
        0.26, 1.13, 3.27,
        O, tex="rubber_tire",
        rot_axis="x", rot_angle=45.0,
        rot_pivot_m=(0.0, 1.10, 2.80),
    )

    # Marching high-contrast track shoes (pitch = 0.40m, shift = phase * 0.10m)
    pitch = 0.40
    shift = (phase % 4) * (pitch / 4.0)

    # 1. Top run: moving FORWARD (-Z) as phase increases
    z = -2.82 + (pitch - shift)
    idx = 0
    while z <= 2.78:
        mb.box(f"cleat_top_{idx}", -0.29, 1.12, z - 0.06, 0.29, 1.18, z + 0.06, O, tex="steel_bright")
        z += pitch
        idx += 1

    # 2. Front diagonal slope: moving DOWN-BACKWARD from (-3.15, 0.74) to (-2.47, 0.06)
    seg_len = 0.96
    s = shift
    idx = 0
    while s <= seg_len:
        d = s / math.sqrt(2.0)
        zf = -3.15 + d
        yf = 0.74 - d
        mb.box(
            f"cleat_f_{idx}",
            -0.29, yf - 0.04, zf - 0.06,
            0.29, yf + 0.04, zf + 0.06,
            O, tex="steel_bright",
            rot_axis="x", rot_angle=45.0,
            rot_pivot_m=(0.0, yf, zf),
        )
        s += pitch
        idx += 1

    # 3. Bottom ground run: moving BACKWARD (+Z) from (-2.42) to (+2.38)
    z = -2.40 + shift
    idx = 0
    while z <= 2.38:
        mb.box(f"cleat_bot_{idx}", -0.29, 0.00, z - 0.06, 0.29, 0.05, z + 0.06, O, tex="steel_bright")
        z += pitch
        idx += 1

    # 4. Rear diagonal slope: moving UP-BACKWARD from (+2.42, 0.06) to (+3.10, 0.74)
    s = shift
    idx = 0
    while s <= seg_len:
        d = s / math.sqrt(2.0)
        zr = 2.42 + d
        yr = 0.06 + d
        mb.box(
            f"cleat_r_{idx}",
            -0.29, yr - 0.04, zr - 0.06,
            0.29, yr + 0.04, zr + 0.06,
            O, tex="steel_bright",
            rot_axis="x", rot_angle=-45.0,
            rot_pivot_m=(0.0, yr, zr),
        )
        s += pitch
        idx += 1

    return mb.elements


def write_mc_model(path: str, elements: list[dict], texture_name: str = "t90m") -> None:
    model = {
        "credit": "T-90M Proryv Precision Model (Blockbench / NaVi_Hacker)",
        "texture_size": [TEX_W, TEX_H],
        "textures": {"0": f"minecraft:item/{texture_name}", "particle": f"minecraft:item/{texture_name}"},
        "elements": elements,
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(model, f)


def write_items_def(path: str, model_key: str) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"model": {"type": "minecraft:model", "model": model_key}}, f, indent=2)


def write_bbmodel(path: str, part_elements: dict[str, list[dict]], tex_path: str) -> None:
    bb_elements = []
    outliner = []
    uv_scale = TEX_W / 16.0
    for name, els in part_elements.items():
        children = []
        for el in els:
            uid = str(uuid.uuid4())
            children.append(uid)
            faces = {}
            for fname, fdata in el["faces"].items():
                u0, v0, u1, v1 = [c * uv_scale for c in fdata["uv"]]
                faces[fname] = {"uv": [u0, v0, u1, v1], "texture": 0}
            be: dict = {
                "name": el["name"],
                "box_uv": False,
                "rescale": False,
                "locked": False,
                "from": el["from"],
                "to": el["to"],
                "autouv": 0,
                "color": 0,
                "origin": el["rotation"]["origin"] if "rotation" in el else [8, 8, 8],
                "faces": faces,
                "type": "cube",
                "uuid": uid,
            }
            if "rotation" in el:
                ang = el["rotation"]["angle"]
                ax = el["rotation"]["axis"]
                be["rotation"] = [
                    ang if ax == "x" else 0,
                    ang if ax == "y" else 0,
                    ang if ax == "z" else 0,
                ]
            bb_elements.append(be)

        outliner.append({
            "name": name,
            "origin": [8, 8, 8],
            "color": 0,
            "uuid": str(uuid.uuid4()),
            "export": True,
            "mirror_uv": False,
            "isOpen": False,
            "locked": False,
            "visibility": True,
            "autouv": 0,
            "children": children,
        })

    with open(tex_path, "rb") as tf:
        b64 = base64.b64encode(tf.read()).decode("ascii")

    bb = {
        "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
        "name": "t90m_proryv",
        "model_identifier": "t90m",
        "visible_box": [8, 4, 0],
        "variable_placeholders": "",
        "variable_placeholder_buttons": [],
        "timeline_setups": [],
        "unhandled_root_fields": {},
        "resolution": {"width": TEX_W, "height": TEX_H},
        "elements": bb_elements,
        "outliner": outliner,
        "textures": [{
            "path": tex_path,
            "name": "t90m.png",
            "folder": "item",
            "namespace": "minecraft",
            "id": "0",
            "width": TEX_W,
            "height": TEX_H,
            "uv_width": TEX_W,
            "uv_height": TEX_H,
            "particle": True,
            "use_as_default": True,
            "layers_enabled": False,
            "sync_to_project": "",
            "render_mode": "default",
            "render_sides": "auto",
            "frame_time": 1,
            "frame_order_type": "loop",
            "frame_order": "",
            "frame_interpolate": False,
            "visible": True,
            "saved": True,
            "uuid": str(uuid.uuid4()),
            "source": f"data:image/png;base64,{b64}",
        }],
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(bb, f)


def main() -> None:
    atlas = TextureAtlas()
    atlas.build()

    tex_path = os.path.join(TEX_DIR, "t90m.png")
    atlas.write_png(tex_path)
    shutil.copyfile(tex_path, os.path.join(TEX_DIR_NS, "t90m.png"))

    wreck_tex_path = os.path.join(TEX_DIR, "t90m_wreck.png")
    atlas.write_png(wreck_tex_path, atlas.make_wreck_buffer())
    shutil.copyfile(wreck_tex_path, os.path.join(TEX_DIR_NS, "t90m_wreck.png"))

    parts = {
        "hull": build_hull(atlas),
        "turret": build_turret(atlas),
        "gun": build_gun(atlas),
        "wheel": build_wheel(atlas),
    }
    for p in range(4):
        parts[f"track_{p}"] = build_track_frame(atlas, p)

    for name, els in parts.items():
        print(f"  {name}: {len(els)} cubes")
        write_mc_model(os.path.join(ITEM_MODEL_DIR, f"{name}.json"), els, "t90m")
        write_items_def(os.path.join(ITEMS_DEF_DIR, f"{name}.json"), f"t90m:item/{name}")

    # Wreck (burned/charred) variants for destroyed tank state
    wreck_map = {
        "hull_wreck": parts["hull"],
        "turret_wreck": parts["turret"],
        "gun_wreck": parts["gun"],
        "wheel_wreck": parts["wheel"],
        "track_wreck": parts["track_0"],
    }
    for name, els in wreck_map.items():
        write_mc_model(os.path.join(ITEM_MODEL_DIR, f"{name}.json"), els, "t90m_wreck")
        write_items_def(os.path.join(ITEMS_DEF_DIR, f"{name}.json"), f"t90m:item/{name}")

    mcmeta = {
        "pack": {
            "description": "T-90M Proryv Tank Pack (Minecraft 26.3)",
            "min_format": [84, 0],
            "max_format": [97, 0],
        }
    }
    with open(os.path.join(RP_DIR, "pack.mcmeta"), "w", encoding="utf-8") as f:
        json.dump(mcmeta, f, indent=2)

    bb_path = os.path.join(MODELS_DIR, "t90m.bbmodel")
    write_bbmodel(bb_path, {
        "hull": parts["hull"],
        "turret": parts["turret"],
        "gun": parts["gun"],
        "wheel": parts["wheel"],
        "track": parts["track_0"],
    }, tex_path)

    zip_path = os.path.join(ROOT, "t90m_resourcepack.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        for base, _, files in os.walk(RP_DIR):
            for fn in files:
                full = os.path.join(base, fn)
                zf.write(full, os.path.relpath(full, RP_DIR))

    print(f"Generated Blockbench model: {bb_path}")
    print(f"Generated resourcepack zip: {zip_path}")


if __name__ == "__main__":
    main()
