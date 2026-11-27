#!/usr/bin/env python3
"""
Converts the detailed Sketchfab T-90M OBJ model (/ref_model/obj/MBT_T-90M_[CH].obj)
and its real diffuse JPG textures into a voxelized + greedy-meshed Minecraft 26.3
resource pack (hull, turret, gun, wheel, track_0..3) and Blockbench .bbmodel.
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
from collections import defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OBJ_DIR = os.path.join(ROOT, "ref_model", "obj")
OBJ_PATH = os.path.join(OBJ_DIR, "MBT_T-90M_[CH].obj")
MTL_PATH = os.path.join(OBJ_DIR, "MBT_T-90M_[CH].mtl")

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


def load_image_rgb(path: str, size: int = 256) -> tuple[int, int, bytes]:
    """Uses ffmpeg to decode any JPG/PNG to raw RGB24 resized to size x size."""
    cmd = [
        "ffmpeg", "-v", "error", "-y", "-i", path,
        "-vf", f"scale={size}:{size}", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"
    ]
    res = subprocess.run(cmd, check=True, stdout=subprocess.PIPE)
    return size, size, res.stdout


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


def parse_mtl(mtl_path: str) -> dict[str, tuple[int, int, bytes]]:
    mats = {}
    cur = None
    with open(mtl_path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line.startswith("newmtl "):
                cur = line.split(None, 1)[1]
            elif line.startswith("map_Kd ") and cur:
                rel = line.split(None, 1)[1].replace("\\", "/")
                full = os.path.join(OBJ_DIR, rel)
                if os.path.exists(full):
                    mats[cur] = load_image_rgb(full, 256)
    return mats


def classify_object(obj_name: str) -> str:
    low = obj_name.lower()
    if "above_tracks" in low:
        return "hull"
    if "combat tower" in low or "antenna" in low or "machine gun" in low or "object001" in low or "object004" in low:
        return "turret"
    if "trunk" in low or "object005" in low:
        return "gun"
    if "wheels_02" in low:
        return "wheel_sample"
    if "t90_track_l_16" in low:
        return "track_sample"
    return "ignore"


def parse_obj(obj_path: str):
    verts: list[tuple[float, float, float]] = []
    uvs: list[tuple[float, float]] = []
    parts: dict[str, list[tuple]] = defaultdict(list)

    cur_part = "ignore"
    cur_mtl = None

    with open(obj_path, "r", encoding="utf-8") as f:
        for line in f:
            if line.startswith("v "):
                _, x, y, z = line.split()[:4]
                verts.append((float(x), float(y), float(z)))
            elif line.startswith("vt "):
                _, u, v = line.split()[:3]
                uvs.append((float(u), float(v)))
            elif line.startswith("o "):
                cur_part = classify_object(line[2:].strip())
            elif line.startswith("usemtl "):
                cur_mtl = line.split(None, 1)[1].strip()
            elif line.startswith("f ") and cur_part != "ignore":
                toks = line.split()[1:]
                tri_v = []
                tri_vt = []
                for tok in toks:
                    sp = tok.split("/")
                    vi = int(sp[0]) - 1
                    vti = int(sp[1]) - 1 if len(sp) > 1 and sp[1] else -1
                    tri_v.append(verts[vi])
                    tri_vt.append(uvs[vti] if 0 <= vti < len(uvs) else (0.5, 0.5))
                for i in range(1, len(tri_v) - 1):
                    parts[cur_part].append((
                        (tri_v[0], tri_v[i], tri_v[i + 1]),
                        (tri_vt[0], tri_vt[i], tri_vt[i + 1]),
                        cur_mtl,
                    ))
    return parts


def sample_texture(tex: tuple[int, int, bytes], u: float, v: float) -> tuple[int, int, int]:
    w, h, data = tex
    u = u % 1.0
    v = 1.0 - (v % 1.0)
    px = min(w - 1, max(0, int(u * w)))
    py = min(h - 1, max(0, int(v * h)))
    idx = (py * w + px) * 3
    return data[idx], data[idx + 1], data[idx + 2]


def quantize_color(rgb: tuple[int, int, int]) -> tuple[int, int, int]:
    # Quantize to 28-step palette so greedy meshing merges large flat/sloped regions cleanly
    r = min(255, ((rgb[0] + 14) // 28) * 28)
    g = min(255, ((rgb[1] + 14) // 28) * 28)
    b = min(255, ((rgb[2] + 14) // 28) * 28)
    return (r, g, b)


def voxelize_triangles(
    tris: list[tuple],
    mats: dict[str, tuple[int, int, bytes]],
    step_m: float,
    x_filter=None,
) -> dict[tuple[int, int, int], tuple[int, int, int]]:
    """
    Rasterizes mesh triangles into a 3D voxel grid of resolution step_m (meters).
    """
    grid: dict[tuple[int, int, int], tuple[int, int, int]] = {}
    for (v0, v1, v2), (uv0, uv1, uv2), mtl in tris:
        if x_filter is not None:
            cx = (v0[0] + v1[0] + v2[0]) / 3.0
            if not x_filter(cx):
                continue

        # Estimate triangle edge lengths to pick sample count
        e01 = math.dist(v0, v1)
        e12 = math.dist(v1, v2)
        e20 = math.dist(v2, v0)
        max_e = max(e01, e12, e20)
        steps = max(2, min(28, int(math.ceil(max_e / (step_m * 0.65)))))

        tex = mats.get(mtl)
        for i in range(steps + 1):
            for j in range(steps + 1 - i):
                w1 = i / steps
                w2 = j / steps
                w0 = 1.0 - w1 - w2
                px = w0 * v0[0] + w1 * v1[0] + w2 * v2[0]
                py = w0 * v0[1] + w1 * v1[1] + w2 * v2[1]
                pz = w0 * v0[2] + w1 * v1[2] + w2 * v2[2]

                ix = round(px / step_m)
                iy = round(py / step_m)
                iz = round(pz / step_m)
                key = (ix, iy, iz)
                if key in grid:
                    continue

                if tex is not None:
                    u = w0 * uv0[0] + w1 * uv1[0] + w2 * uv2[0]
                    v = w0 * uv0[1] + w1 * uv1[1] + w2 * uv2[1]
                    rgb = sample_texture(tex, u, v)
                else:
                    rgb = (75, 88, 56)
                grid[key] = quantize_color(rgb)
    return grid


def greedy_mesh(grid: dict[tuple[int, int, int], tuple[int, int, int]]) -> list[tuple[int, int, int, int, int, int, tuple[int, int, int]]]:
    """
    Merges adjacent voxels of the same quantized color into maximal axis-aligned boxes.
    Returns list of (x0, y0, z0, x1_excl, y1_excl, z1_excl, rgb).
    """
    visited = set()
    boxes = []
    # Sort keys for deterministic merging
    for key in sorted(grid.keys()):
        if key in visited:
            continue
        color = grid[key]
        x, y, z = key

        # Expand along X
        x_end = x + 1
        while (x_end, y, z) not in visited and grid.get((x_end, y, z)) == color:
            x_end += 1

        # Expand along Z
        z_end = z + 1
        while True:
            ok = all((xx, y, z_end) not in visited and grid.get((xx, y, z_end)) == color for xx in range(x, x_end))
            if not ok:
                break
            z_end += 1

        # Expand along Y
        y_end = y + 1
        while True:
            ok = all(
                (xx, y_end, zz) not in visited and grid.get((xx, y_end, zz)) == color
                for xx in range(x, x_end) for zz in range(z, z_end)
            )
            if not ok:
                break
            y_end += 1

        for xx in range(x, x_end):
            for yy in range(y, y_end):
                for zz in range(z, z_end):
                    visited.add((xx, yy, zz))

        boxes.append((x, y, z, x_end, y_end, z_end, color))
    return boxes


def build_palette_and_uv(all_boxes: list[list[tuple]]):
    colors = set()
    for boxes in all_boxes:
        for b in boxes:
            colors.add(b[6])
    palette = sorted(colors)
    if len(palette) > 4096:
        raise RuntimeError(f"Palette overflow: {len(palette)} colors")

    # 64x64 texture -> 1 pixel per color, each pixel cell = 16/64 = 0.25 UV units!
    tex_size = 64
    pixels = [(68, 82, 52, 255)] * (tex_size * tex_size)
    uv_map: dict[tuple[int, int, int], list[float]] = {}
    cell_uv = 16.0 / tex_size  # 0.25
    for idx, rgb in enumerate(palette):
        px = idx % tex_size
        py = idx // tex_size
        pixels[py * tex_size + px] = (rgb[0], rgb[1], rgb[2], 255)
        u0 = px * cell_uv + 0.05
        v0 = py * cell_uv + 0.05
        u1 = (px + 1) * cell_uv - 0.05
        v1 = (py + 1) * cell_uv - 0.05
        uv_map[rgb] = [round(u0, 4), round(v0, 4), round(u1, 4), round(v1, 4)]

    return tex_size, pixels, uv_map


def boxes_to_elements(
    boxes: list[tuple],
    step_m: float,
    scale_units_per_m: float,
    pivot_m: tuple[float, float, float],
    uv_map: dict[tuple[int, int, int], list[float]],
    prefix: str,
) -> list[dict]:
    """
    Maps OBJ meters relative to pivot_m -> Minecraft JSON coordinates centered at (8, 8, 8).
    """
    elements = []
    px, py, pz = pivot_m
    for idx, (x0, y0, z0, x1, y1, z1, rgb) in enumerate(boxes):
        fx = 8.0 + ((x0 - 0.5) * step_m - px) * scale_units_per_m
        fy = 8.0 + ((y0 - 0.5) * step_m - py) * scale_units_per_m
        fz = 8.0 + ((z0 - 0.5) * step_m - pz) * scale_units_per_m
        tx = 8.0 + ((x1 - 0.5) * step_m - px) * scale_units_per_m
        ty = 8.0 + ((y1 - 0.5) * step_m - py) * scale_units_per_m
        tz = 8.0 + ((z1 - 0.5) * step_m - pz) * scale_units_per_m

        # Clamp strictly inside [-16, 32]
        fx = max(-15.9, min(31.9, fx))
        fy = max(-15.9, min(31.9, fy))
        fz = max(-15.9, min(31.9, fz))
        tx = max(-15.9, min(31.9, tx))
        ty = max(-15.9, min(31.9, ty))
        tz = max(-15.9, min(31.9, tz))
        if tx <= fx or ty <= fy or tz <= fz:
            continue

        uv = uv_map[rgb]
        faces = {face: {"uv": uv, "texture": "#0"} for face in ("north", "east", "south", "west", "up", "down")}
        elements.append({
            "name": f"{prefix}_{idx}",
            "from": [round(fx, 3), round(fy, 3), round(fz, 3)],
            "to": [round(tx, 3), round(ty, 3), round(tz, 3)],
            "faces": faces,
        })
    return elements


def write_mc_model(path: str, elements: list[dict]) -> None:
    model = {
        "credit": "Converted from MBT_T-90M_[CH].obj",
        "texture_size": [64, 64],
        "textures": {"0": "minecraft:item/t90m", "particle": "minecraft:item/t90m"},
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
    for name, els in part_elements.items():
        children = []
        for el in els:
            uid = str(uuid.uuid4())
            children.append(uid)
            faces = {}
            for fname, fdata in el["faces"].items():
                u0, v0, u1, v1 = [c * 4.0 for c in fdata["uv"]]  # 16 -> 64
                faces[fname] = {"uv": [u0, v0, u1, v1], "texture": 0}
            bb_elements.append({
                "name": el["name"],
                "box_uv": False,
                "rescale": False,
                "locked": False,
                "from": el["from"],
                "to": el["to"],
                "autouv": 0,
                "color": 0,
                "origin": [8, 8, 8],
                "faces": faces,
                "type": "cube",
                "uuid": uid,
            })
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
        "name": "t90m_proryv_obj",
        "model_identifier": "t90m",
        "visible_box": [4, 4, 0],
        "variable_placeholders": "",
        "variable_placeholder_buttons": [],
        "timeline_setups": [],
        "unhandled_root_fields": {},
        "resolution": {"width": 64, "height": 64},
        "elements": bb_elements,
        "outliner": outliner,
        "textures": [{
            "path": tex_path,
            "name": "t90m.png",
            "folder": "item",
            "namespace": "minecraft",
            "id": "0",
            "width": 64,
            "height": 64,
            "uv_width": 64,
            "uv_height": 64,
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
    print("Loading textures from MTL...")
    mats = parse_mtl(MTL_PATH)
    print(f"Loaded {len(mats)} diffuse textures.")

    print("Parsing OBJ geometry...")
    parts = parse_obj(OBJ_PATH)
    for k, v in parts.items():
        print(f"  {k}: {len(v)} triangles")

    # Scale: 1 meter in OBJ = 4.4 JSON units.
    # In-game MODEL_SCALE = 3.636 -> 16 JSON units = 3.636 blocks -> 4.4 JSON units = 1.0 block (or 3.8f -> ~1.05x real scale!).
    # Wait: let's check max Z for hull: [-3.96, +3.71] -> relative to pivot_m (0, 1.5, -0.25):
    # z_min = -3.71 * 4.4 + 8 = -8.32, z_max = +3.96 * 4.4 + 8 = +25.42 (strictly inside [-16, 32]!).
    # Gun: Z in [1.13, 6.56] -> relative to trunnion (0.0, 1.73, 1.37):
    # z_min = -0.24 * 4.4 + 8 = 6.94, z_max = +5.19 * 4.4 + 8 = +30.84 (strictly inside [-16, 32]!).
    SCALE_U = 4.4
    STEP_BODY = 0.12
    STEP_FINE = 0.08

    # Common pivot for hull & turret: turret ring center (0.0, 1.50, -0.25)
    HULL_PIVOT = (0.0, 1.50, -0.25)
    # Gun trunnion pivot in OBJ meters: (0.0, 1.73, 1.37)
    GUN_PIVOT = (0.0, 1.73, 1.37)
    # Left road wheel sample (wheels_02, X > 0) center: X=1.35, Y=0.445, Z=2.515
    WHEEL_PIVOT = (1.35, 0.445, 2.515)
    # Left track center: X=1.365, Y=1.50, Z=-0.25
    TRACK_PIVOT = (1.365, 1.50, -0.25)

    print("Voxelizing hull...")
    hull_grid = voxelize_triangles(parts["hull"], mats, STEP_BODY)
    print("Voxelizing turret...")
    turret_grid = voxelize_triangles(parts["turret"], mats, STEP_BODY)
    print("Voxelizing gun...")
    gun_grid = voxelize_triangles(parts["gun"], mats, STEP_FINE)
    print("Voxelizing wheel...")
    wheel_grid = voxelize_triangles(parts["wheel_sample"], mats, 0.08, x_filter=lambda x: x > 0.5)
    print("Voxelizing track...")
    track_base_grid = voxelize_triangles(parts["track_sample"], mats, STEP_FINE)

    # Create 4 animated track frames by adding high-contrast steel cleats moving along the track loop!
    track_grids = []
    for phase in range(4):
        tg = dict(track_base_grid)
        # Top run Y ~ 1.15m, bottom run Y ~ 0.03m, Z in [-2.6, 3.3]
        ix_l = round(1.12 / STEP_FINE)
        ix_r = round(1.61 / STEP_FINE)
        step_z = 5
        for iz in range(round(-2.5 / STEP_FINE), round(3.2 / STEP_FINE)):
            # Top cleats move forward (+Z)
            if ((iz - phase) % step_z + step_z) % step_z == 0:
                iy_top = round(1.19 / STEP_FINE)
                for ix in range(ix_l, ix_r + 1):
                    tg[(ix, iy_top, iz)] = (128, 128, 128)
            # Bottom cleats move backward (-Z)
            if ((iz + phase) % step_z + step_z) % step_z == 0:
                iy_bot = round(0.01 / STEP_FINE)
                for ix in range(ix_l, ix_r + 1):
                    tg[(ix, iy_bot, iz)] = (128, 128, 128)
        # Front & rear curved slope cleats
        for k in range(3):
            y_f = 0.25 + k * 0.30 + (phase * 0.075)
            z_f = 2.95 + (y_f - 0.2) * 0.55
            iy_f = round(y_f / STEP_FINE)
            iz_f = round(z_f / STEP_FINE)
            for ix in range(ix_l, ix_r + 1):
                tg[(ix, iy_f, iz_f)] = (144, 144, 144)

            y_r = 1.05 - k * 0.28 - (phase * 0.07)
            z_r = -2.35 - (y_r - 0.2) * 0.45
            iy_r = round(y_r / STEP_FINE)
            iz_r = round(z_r / STEP_FINE)
            for ix in range(ix_l, ix_r + 1):
                tg[(ix, iy_r, iz_r)] = (144, 144, 144)
        track_grids.append(tg)

    print("Running 3D greedy meshing...")
    hull_boxes = greedy_mesh(hull_grid)
    turret_boxes = greedy_mesh(turret_grid)
    gun_boxes = greedy_mesh(gun_grid)
    wheel_boxes = greedy_mesh(wheel_grid)
    track_boxes_list = [greedy_mesh(tg) for tg in track_grids]

    print(f"Cube counts -> hull:{len(hull_boxes)}, turret:{len(turret_boxes)}, gun:{len(gun_boxes)}, wheel:{len(wheel_boxes)}, track:{len(track_boxes_list[0])}")

    tex_size, pixels, uv_map = build_palette_and_uv(
        [hull_boxes, turret_boxes, gun_boxes, wheel_boxes] + track_boxes_list
    )

    tex_path = os.path.join(TEX_DIR, "t90m.png")
    write_png(tex_path, tex_size, tex_size, pixels)
    shutil.copyfile(tex_path, os.path.join(TEX_DIR_NS, "t90m.png"))

    models_els = {
        "hull": boxes_to_elements(hull_boxes, STEP_BODY, SCALE_U, HULL_PIVOT, uv_map, "hull"),
        "turret": boxes_to_elements(turret_boxes, STEP_BODY, SCALE_U, HULL_PIVOT, uv_map, "turret"),
        "gun": boxes_to_elements(gun_boxes, STEP_FINE, SCALE_U, GUN_PIVOT, uv_map, "gun"),
        "wheel": boxes_to_elements(wheel_boxes, 0.08, SCALE_U, WHEEL_PIVOT, uv_map, "wheel"),
    }
    for i, tb in enumerate(track_boxes_list):
        models_els[f"track_{i}"] = boxes_to_elements(tb, STEP_FINE, SCALE_U, TRACK_PIVOT, uv_map, f"trk{i}")

    for name, els in models_els.items():
        write_mc_model(os.path.join(ITEM_MODEL_DIR, f"{name}.json"), els)
        write_items_def(os.path.join(ITEMS_DEF_DIR, f"{name}.json"), f"t90m:item/{name}")

    mcmeta = {
        "pack": {
            "description": "T-90M Proryv OBJ-Voxel Tank Pack (Minecraft 26.3)",
            "min_format": [84, 0],
            "max_format": [97, 0],
        }
    }
    with open(os.path.join(RP_DIR, "pack.mcmeta"), "w", encoding="utf-8") as f:
        json.dump(mcmeta, f, indent=2)

    bb_path = os.path.join(MODELS_DIR, "t90m.bbmodel")
    write_bbmodel(bb_path, {
        "hull": models_els["hull"],
        "turret": models_els["turret"],
        "gun": models_els["gun"],
        "wheel": models_els["wheel"],
        "track": models_els["track_0"],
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
