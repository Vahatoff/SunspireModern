#!/usr/bin/env python3
"""
Generates:
1. 128x128 pixel-art texture for T-90M (t90m.png) with high-contrast steel track cleats & wheel spokes
2. Detailed Blockbench project file (models/t90m.bbmodel)
3. Minecraft 26.3 resourcepack (resourcepack/ and t90m_resourcepack.zip):
   - hull.json (with exposed lower wheels & front/rear track sprockets)
   - turret.json (centered at (8,8,8), proper turret height)
   - gun.json (long 2A46M-5 cannon extending 23.8 JSON units forward of trunnion pivot (8,8,8))
   - wheel.json (high-contrast spinning road wheel)
   - track_0.json .. track_3.json (animated tracks with visible bright steel cleats!)
"""

import base64
import json
import os
import random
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


def write_png(path: str, width: int, height: int, pixels: list[tuple[int, int, int, int]]) -> None:
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        row_start = y * width
        for x in range(width):
            r, g, b, a = pixels[row_start + x]
            raw.extend((r, g, b, a))

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw), 9)
    png_bytes = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png_bytes)


def generate_texture(path: str) -> None:
    rng = random.Random(90)
    w, h = 128, 128
    px = [(0, 0, 0, 255)] * (w * h)

    def clamp(v: int) -> int:
        return max(0, min(255, v))

    def put(x: int, y: int, c: tuple[int, int, int, int]) -> None:
        if 0 <= x < w and 0 <= y < h:
            px[y * w + x] = c

    for y in range(h):
        for x in range(w):
            n = rng.randint(-5, 5)
            # 1. Armor 4BO (0..63, 0..63)
            if x < 64 and y < 64:
                base = (72 + n, 88 + n, 54 + n, 255)
                if x % 16 == 0 or y % 16 == 0:
                    base = (52 + n, 64 + n, 40 + n, 255)
                elif (x % 16 == 1 and y % 16 == 1) or (x % 16 == 14 and y % 16 == 14):
                    base = (94 + n, 110 + n, 72 + n, 255)
                put(x, y, tuple(clamp(c) for c in base))

            # 2. Relikt ERA tiles (64..127, 0..31)
            elif x >= 64 and y < 32:
                lx, ly = x % 8, y % 8
                if lx == 0 or ly == 0:
                    c = (40, 50, 32, 255)
                elif (lx == 2 and ly == 2) or (lx == 6 and ly == 6):
                    c = (108, 122, 86, 255)
                else:
                    c = (66 + n, 82 + n, 50 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 3. Tracks (64..95, 32..63)
            elif 64 <= x < 96 and 32 <= y < 64:
                if y % 4 == 0:
                    c = (20, 20, 22, 255)
                elif y % 4 == 1:
                    c = (85, 88, 92, 255)
                else:
                    c = (38 + n, 38 + n, 40 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 4. Road wheels (96..127, 32..63)
            elif x >= 96 and 32 <= y < 64:
                dx = (x - 96) - 15.5
                dy = (y - 32) - 15.5
                dist = (dx * dx + dy * dy) ** 0.5
                spoke = (abs(dx) < 2.3 or abs(dy) < 2.3)
                if dist > 13.5:
                    c = (22, 22, 24, 255)
                elif dist > 11.0:
                    c = (48, 50, 48, 255)
                elif dist > 4.2:
                    c = (115, 130, 88, 255) if spoke else (62 + n, 76 + n, 48 + n, 255)
                else:
                    c = (36, 42, 30, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 5. Engine grille (0..63, 64..95)
            elif x < 64 and 64 <= y < 96:
                if (x % 4 == 0) or (y % 3 == 0):
                    c = (22, 26, 20, 255)
                else:
                    c = (60 + n, 72 + n, 48 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 6. Gun barrel & thermal sleeve (64..95, 64..95)
            elif 64 <= x < 96 and 64 <= y < 96:
                if x % 8 == 0:
                    c = (46, 56, 38, 255)
                else:
                    c = (72 + n, 88 + n, 56 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 7. Optics Sosna-U (96..127, 64..95)
            elif x >= 96 and 64 <= y < 96:
                lx, ly = x - 96, y - 64
                if 5 <= lx <= 26 and 5 <= ly <= 26:
                    c = (55, 195, 215, 255) if (lx + ly < 24) else (20, 105, 130, 255)
                else:
                    c = (36 + n, 40 + n, 34 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 8. Dark steel / bore / bright steel cleats (0..63, 96..127)
            elif x < 64 and y >= 96:
                if x >= 32:
                    c = (118 + n, 122 + n, 126 + n, 255)  # bright steel cleat for track visibility
                else:
                    c = (30 + n, 32 + n, 32 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

            # 9. Stowage / fuel drums / markings (64..127, 96..127)
            else:
                if 108 <= y <= 116 and 80 <= x <= 112:
                    c = (215, 215, 205, 255)
                else:
                    c = (62 + n, 74 + n, 48 + n, 255)
                put(x, y, tuple(clamp(v) for v in c))

    write_png(path, w, h, px)


UV_ARMOR = [0.2, 0.2, 7.8, 7.8]
UV_RELIKT = [8.2, 0.2, 15.8, 3.8]
UV_TRACK = [8.2, 4.2, 11.8, 7.8]
UV_WHEEL = [12.0, 4.0, 16.0, 8.0]
UV_GRILLE = [0.2, 8.2, 7.8, 11.8]
UV_BARREL = [8.2, 8.2, 11.8, 11.8]
UV_OPTIC = [12.2, 8.2, 15.8, 11.8]
UV_DARK = [0.2, 12.2, 3.8, 15.8]
UV_STEEL = [4.2, 12.2, 7.8, 15.8]
UV_STOWAGE = [8.2, 12.2, 15.8, 15.8]


def make_box(
    name: str,
    f: list[float],
    t: list[float],
    uv: list[float],
    rot: tuple[float, str, list[float]] | None = None,
) -> dict:
    for val in f + t:
        if val < -16.0 or val > 32.0:
            raise ValueError(f"Box '{name}' has coordinate {val} outside Minecraft [-16, 32] limit!")
    faces = {face: {"uv": uv, "texture": "#0"} for face in ("north", "east", "south", "west", "up", "down")}
    el = {
        "name": name,
        "from": [round(v, 4) for v in f],
        "to": [round(v, 4) for v in t],
        "faces": faces,
    }
    if rot is not None:
        angle, axis, origin = rot
        el["rotation"] = {
            "angle": angle,
            "axis": axis,
            "origin": [round(v, 4) for v in origin],
        }
    return el


def build_t90m_parts() -> tuple[list[dict], list[dict], list[dict], list[dict], list[list[dict]]]:
    """
    Scale in game: MODEL_SCALE = 3.2 (16 JSON units = 3.2 blocks, 1 unit = 0.20 blocks).
    - Hull length: z in [-10.0, 26.0] = 36 units = 7.2 blocks!
    - Hull width:  x in [-1.8, 17.8] = 19.6 units = 3.92 blocks!
    - Turret centered at (8, 8, 8); front mantlet slot at z ~ 1.0, y ~ 9.2.
    - Gun pivoted in TankEntity at the turret mantlet (offset forward -7.0 JSON units, up +1.2 JSON units),
      so in gun.json the entire barrel from z=10.5 (inside mantlet) to z=-15.8 extends 23.8 JSON units
      = 4.76 BLOCKS clear in front of the turret!
    """
    hull: list[dict] = []
    turret: list[dict] = []
    gun: list[dict] = []

    # ================== HULL ==================
    hull.append(make_box("lower_hull", [2.5, 2.0, -7.5], [13.5, 5.4, 23.5], UV_ARMOR))
    hull.append(make_box("upper_hull_deck", [0.4, 5.4, -5.5], [15.6, 7.4, 22.5], UV_ARMOR))
    # Sloped VLD + Relikt ERA
    hull.append(make_box("vld_plate", [1.5, 4.8, -10.0], [14.5, 6.6, -4.5], UV_ARMOR, rot=(22.5, "x", [8, 5.6, -6.5])))
    hull.append(make_box("vld_relikt_left", [2.0, 5.7, -9.8], [7.8, 6.8, -5.2], UV_RELIKT, rot=(22.5, "x", [8, 5.6, -6.5])))
    hull.append(make_box("vld_relikt_right", [8.2, 5.7, -9.8], [14.0, 6.8, -5.2], UV_RELIKT, rot=(22.5, "x", [8, 5.6, -6.5])))
    hull.append(make_box("nld_plate", [2.5, 2.4, -9.6], [13.5, 4.5, -7.2], UV_RELIKT, rot=(-22.5, "x", [8, 3.5, -8.0])))
    # Driver hatch & periscope
    hull.append(make_box("driver_hatch", [6.2, 7.4, -5.2], [9.8, 7.9, -2.0], UV_DARK))
    hull.append(make_box("driver_periscope", [7.0, 7.9, -5.0], [9.0, 8.4, -4.2], UV_OPTIC))
    # Headlights
    hull.append(make_box("headlight_left", [1.0, 6.4, -8.2], [2.4, 7.4, -7.2], UV_OPTIC))
    hull.append(make_box("headlight_right", [13.6, 6.4, -8.2], [15.0, 7.4, -7.2], UV_OPTIC))
    # Raised side skirts so lower wheels & track runs stay clearly visible!
    hull.append(make_box("skirt_left_front", [-1.8, 4.4, -5.0], [0.2, 7.2, 12.0], UV_RELIKT))
    hull.append(make_box("skirt_left_rear", [-1.7, 4.5, 12.0], [0.2, 7.0, 21.2], UV_ARMOR))
    hull.append(make_box("skirt_right_front", [15.8, 4.4, -5.0], [17.8, 7.2, 12.0], UV_RELIKT))
    hull.append(make_box("skirt_right_rear", [15.8, 4.5, 12.0], [17.7, 7.0, 21.2], UV_ARMOR))
    # Engine deck grilles & exhaust
    hull.append(make_box("engine_grille_main", [2.5, 7.4, 13.0], [13.5, 7.8, 21.5], UV_GRILLE))
    hull.append(make_box("exhaust_left", [-1.9, 5.6, 16.0], [-0.4, 6.6, 19.5], UV_DARK))
    # Fuel drums & unditching log
    hull.append(make_box("fuel_drum_left", [2.2, 5.8, 23.4], [6.8, 8.4, 25.8], UV_STOWAGE))
    hull.append(make_box("fuel_drum_right", [9.2, 5.8, 23.4], [13.8, 8.4, 25.8], UV_STOWAGE))
    hull.append(make_box("unditching_log", [1.5, 4.0, 23.5], [14.5, 5.5, 25.0], UV_STOWAGE))

    # ================== TURRET (sits flush on hull roof y=7.4..12.6) ==================
    turret.append(make_box("turret_core", [2.4, 7.0, 2.2], [13.6, 12.0, 14.5], UV_ARMOR))
    turret.append(make_box("turret_roof", [3.2, 12.0, 3.0], [12.8, 12.7, 13.8], UV_ARMOR))
    # Front wedge Relikt cheeks leaving center slot (x=6.0..10.0) open for gun mantlet!
    turret.append(make_box("turret_cheek_l", [1.2, 7.2, -1.2], [6.0, 11.6, 3.8], UV_RELIKT, rot=(22.5, "y", [5.0, 9.2, 1.5])))
    turret.append(make_box("turret_cheek_r", [10.0, 7.2, -1.2], [14.8, 11.6, 3.8], UV_RELIKT, rot=(-22.5, "y", [11.0, 9.2, 1.5])))
    turret.append(make_box("turret_side_l", [0.6, 7.4, 3.5], [2.4, 11.4, 13.5], UV_RELIKT))
    turret.append(make_box("turret_side_r", [13.6, 7.4, 3.5], [15.4, 11.4, 13.5], UV_RELIKT))
    # Rear bustle ammo rack
    turret.append(make_box("turret_bustle", [3.0, 7.4, 14.5], [13.0, 11.8, 21.8], UV_ARMOR))
    turret.append(make_box("turret_bustle_top", [3.5, 11.8, 14.8], [12.5, 12.4, 21.4], UV_RELIKT))
    turret.append(make_box("turret_cage_rear", [2.6, 7.2, 21.8], [13.4, 11.6, 22.4], UV_GRILLE))
    # Sosna-U gunner sight
    turret.append(make_box("sosna_u_housing", [3.6, 12.6, 3.2], [5.8, 14.4, 5.6], UV_ARMOR))
    turret.append(make_box("sosna_u_glass", [3.9, 12.9, 2.9], [5.5, 14.1, 3.3], UV_OPTIC))
    # Commander panoramic sight PK PAN
    turret.append(make_box("pk_pan_base", [10.0, 12.6, 6.5], [12.2, 14.0, 8.7], UV_ARMOR))
    turret.append(make_box("pk_pan_head", [10.3, 14.0, 6.8], [11.9, 15.2, 8.4], UV_OPTIC))
    # Hatches & RWS
    turret.append(make_box("hatch_gunner", [4.2, 12.6, 7.2], [7.2, 13.1, 10.2], UV_DARK))
    turret.append(make_box("hatch_commander", [8.8, 12.6, 9.2], [11.8, 13.1, 12.2], UV_DARK))
    turret.append(make_box("rws_mount", [9.2, 13.1, 10.0], [11.2, 14.8, 12.0], UV_DARK))
    turret.append(make_box("rws_gun", [9.9, 14.3, 5.0], [10.5, 14.9, 11.5], UV_DARK))
    # Smoke launchers 902V Tucha
    turret.append(make_box("tucha_left", [0.0, 8.8, 3.0], [1.0, 10.4, 6.2], UV_DARK, rot=(22.5, "x", [0.5, 9.6, 4.5])))
    turret.append(make_box("tucha_right", [15.0, 8.8, 3.0], [16.0, 10.4, 6.2], UV_DARK, rot=(22.5, "x", [15.5, 9.6, 4.5])))
    turret.append(make_box("antenna_mast", [12.2, 12.6, 13.5], [12.5, 22.5, 13.8], UV_DARK))

    # ================== GUN 2A46M-5 (centered at trunnion (8, 8, 8), placed at turret front!) ==================
    # Trunnion sits in turret mantlet slot (y=9.4, z=1.5 in turret space), so barrel z in [11.5 .. -15.8] extends far forward!
    gun.append(make_box("gun_mantlet", [5.8, 6.4, 6.0], [10.2, 9.6, 10.5], UV_ARMOR))
    gun.append(make_box("barrel_base", [6.9, 6.9, -0.5], [9.1, 9.1, 6.5], UV_BARREL))
    gun.append(make_box("bore_evacuator", [6.4, 6.4, -5.5], [9.6, 9.6, -0.3], UV_BARREL))
    gun.append(make_box("barrel_front", [7.1, 7.1, -14.8], [8.9, 8.9, -5.5], UV_BARREL))
    gun.append(make_box("muzzle_tip", [6.8, 6.8, -15.8], [9.2, 9.2, -14.6], UV_DARK))
    gun.append(make_box("muzzle_sensor", [7.75, 9.2, -15.7], [8.25, 10.0, -14.9], UV_DARK))

    # ================== WHEEL (centered at (8,8,8)) ==================
    wheel: list[dict] = [
        make_box("wheel_tire", [6.2, 6.0, 6.0], [9.8, 10.0, 10.0], UV_WHEEL),
        make_box("wheel_rim_bar1", [6.0, 7.3, 6.1], [10.0, 8.7, 9.9], UV_STEEL),
        make_box("wheel_rim_bar2", [6.0, 6.1, 7.3], [10.0, 9.9, 8.7], UV_STEEL),
        make_box("wheel_hub", [5.8, 7.1, 7.1], [10.2, 8.9, 8.9], UV_ARMOR),
    ]

    # ================== ANIMATED TRACK (4 frames with high-contrast bright steel cleats!) ==================
    track_frames: list[list[dict]] = []
    step = 2.4
    for phase in range(4):
        offset = (phase / 4.0) * step
        tf: list[dict] = [
            make_box("track_top", [6.2, 4.9, -8.2], [9.8, 5.7, 23.2], UV_TRACK),
            make_box("track_bottom", [6.2, 0.0, -6.5], [9.8, 0.8, 21.5], UV_TRACK),
            make_box("track_front", [6.2, 0.8, -8.4], [9.8, 5.1, -6.4], UV_TRACK, rot=(22.5, "x", [8.0, 3.0, -7.4])),
            make_box("track_rear", [6.2, 0.8, 21.4], [9.8, 5.1, 23.4], UV_TRACK, rot=(-22.5, "x", [8.0, 3.0, 22.4])),
        ]
        # Top run cleats (visible from front/rear and side gaps)
        z = -7.8 + (step - offset)
        idx = 0
        while z < 22.6:
            tf.append(make_box(f"cleat_top_{idx}", [6.0, 5.6, z], [10.0, 6.1, z + 0.85], UV_STEEL))
            z += step
            idx += 1

        # Bottom run cleats
        zb = -6.0 + offset
        idx = 0
        while zb < 21.0:
            tf.append(make_box(f"cleat_bot_{idx}", [6.0, -0.2, zb], [10.0, 0.25, zb + 0.85], UV_STEEL))
            zb += step
            idx += 1

        # Front & rear slope cleats (super visible from outside!)
        fy = 1.0 + (phase / 4.0) * 1.1
        fidx = 0
        while fy < 4.9:
            fz = -6.8 - (fy - 1.0) * 0.42
            tf.append(make_box(f"cleat_front_{fidx}", [6.0, fy, fz - 0.5], [10.0, fy + 0.55, fz + 0.2], UV_STEEL))
            fy += 1.2
            fidx += 1

        ry = 4.9 - (phase / 4.0) * 1.1
        ridx = 0
        while ry > 1.0:
            rz = 21.8 + (ry - 1.0) * 0.42
            tf.append(make_box(f"cleat_rear_{ridx}", [6.0, ry - 0.55, rz - 0.2], [10.0, ry, rz + 0.5], UV_STEEL))
            ry -= 1.2
            ridx += 1

        track_frames.append(tf)

    return hull, turret, gun, wheel, track_frames


def write_mc_model(path: str, elements: list[dict]) -> None:
    model = {
        "credit": "T-90M Proryv Animated Model",
        "texture_size": [128, 128],
        "textures": {"0": "minecraft:item/t90m", "particle": "minecraft:item/t90m"},
        "elements": elements,
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(model, f, indent=2)


def write_items_def(path: str, model_key: str) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"model": {"type": "minecraft:model", "model": model_key}}, f, indent=2)


def write_bbmodel(
    path: str,
    hull: list[dict],
    turret: list[dict],
    gun: list[dict],
    wheel: list[dict],
    track_frame: list[dict],
) -> None:
    bb_elements = []

    def convert_group(name: str, origin: list[float], els: list[dict], shift_x: float = 0.0, shift_yz: tuple[float, float] = (0.0, 0.0)) -> dict:
        children = []
        for el in els:
            uid = str(uuid.uuid4())
            children.append(uid)
            faces = {}
            for fname, fdata in el["faces"].items():
                u0, v0, u1, v1 = [c * 8.0 for c in fdata["uv"]]
                faces[fname] = {"uv": [u0, v0, u1, v1], "texture": 0}
            f_pos = [el["from"][0] + shift_x, el["from"][1] + shift_yz[0], el["from"][2] + shift_yz[1]]
            t_pos = [el["to"][0] + shift_x, el["to"][1] + shift_yz[0], el["to"][2] + shift_yz[1]]
            bb_el = {
                "name": el["name"],
                "box_uv": False,
                "rescale": False,
                "locked": False,
                "from": f_pos,
                "to": t_pos,
                "autouv": 0,
                "color": 0,
                "origin": el["rotation"]["origin"] if "rotation" in el else origin,
                "faces": faces,
                "type": "cube",
                "uuid": uid,
            }
            if "rotation" in el:
                ang = el["rotation"]["angle"]
                ax = el["rotation"]["axis"]
                bb_el["rotation"] = [ang if ax == "x" else 0, ang if ax == "y" else 0, ang if ax == "z" else 0]
            bb_elements.append(bb_el)
        return {
            "name": name,
            "origin": origin,
            "color": 0,
            "uuid": str(uuid.uuid4()),
            "export": True,
            "mirror_uv": False,
            "isOpen": True,
            "locked": False,
            "visibility": True,
            "autouv": 0,
            "children": children,
        }

    outliner = [
        convert_group("hull", [8, 0, 8], hull),
        convert_group("turret", [8, 8, 8], turret),
        convert_group("gun", [8, 9.4, 1.5], gun, shift_yz=(1.4, -6.5)),
        convert_group("track_left", [0.6, 0, 8], track_frame, shift_x=-7.4),
        convert_group("track_right", [15.4, 0, 8], track_frame, shift_x=7.4),
    ]
    wheel_z = [-6.8, -2.6, 1.8, 6.2, 10.6, 15.0, 19.4, 22.0]
    for idx, wz in enumerate(wheel_z):
        cy = 3.2 if idx in (0, 7) else 2.3
        outliner.append(convert_group(f"wheel_l_{idx}", [0.6, cy, wz], wheel, shift_x=-7.4, shift_yz=(cy - 8.0, wz - 8.0)))
        outliner.append(convert_group(f"wheel_r_{idx}", [15.4, cy, wz], wheel, shift_x=7.4, shift_yz=(cy - 8.0, wz - 8.0)))

    tex_path = os.path.join(TEX_DIR, "t90m.png")
    with open(tex_path, "rb") as tf:
        b64 = base64.b64encode(tf.read()).decode("ascii")

    bb = {
        "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
        "name": "t90m_proryv",
        "model_identifier": "t90m",
        "visible_box": [3, 3, 0],
        "variable_placeholders": "",
        "variable_placeholder_buttons": [],
        "timeline_setups": [],
        "unhandled_root_fields": {},
        "resolution": {"width": 128, "height": 128},
        "elements": bb_elements,
        "outliner": outliner,
        "textures": [{
            "path": tex_path,
            "name": "t90m.png",
            "folder": "item",
            "namespace": "minecraft",
            "id": "0",
            "width": 128,
            "height": 128,
            "uv_width": 128,
            "uv_height": 128,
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
        json.dump(bb, f, indent=2)


def main() -> None:
    tex_path = os.path.join(TEX_DIR, "t90m.png")
    generate_texture(tex_path)
    shutil.copyfile(tex_path, os.path.join(TEX_DIR_NS, "t90m.png"))

    hull, turret, gun, wheel, track_frames = build_t90m_parts()

    models = {
        "hull": hull,
        "turret": turret,
        "gun": gun,
        "wheel": wheel,
        "track_0": track_frames[0],
        "track_1": track_frames[1],
        "track_2": track_frames[2],
        "track_3": track_frames[3],
    }

    for name, els in models.items():
        write_mc_model(os.path.join(ITEM_MODEL_DIR, f"{name}.json"), els)
        write_items_def(os.path.join(ITEMS_DEF_DIR, f"{name}.json"), f"t90m:item/{name}")

    mcmeta = {
        "pack": {
            "description": "T-90M Proryv Tank Resource Pack (Minecraft 26.3)",
            "min_format": [84, 0],
            "max_format": [97, 0],
        }
    }
    with open(os.path.join(RP_DIR, "pack.mcmeta"), "w", encoding="utf-8") as f:
        json.dump(mcmeta, f, indent=2)

    bb_path = os.path.join(MODELS_DIR, "t90m.bbmodel")
    write_bbmodel(bb_path, hull, turret, gun, wheel, track_frames[0])

    zip_path = os.path.join(ROOT, "t90m_resourcepack.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
        for base, _, files in os.walk(RP_DIR):
            for fn in files:
                full = os.path.join(base, fn)
                zf.write(full, os.path.relpath(full, RP_DIR))

    print(f"All models validated within [-16, 32].")
    print(f"Generated Blockbench model: {bb_path}")
    print(f"Generated resourcepack zip: {zip_path}")


if __name__ == "__main__":
    main()
