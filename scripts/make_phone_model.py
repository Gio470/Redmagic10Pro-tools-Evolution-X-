"""Builds the 3D model of the phone that the app draws: a RedMagic 10 Pro, in every finish it came in.

Usage: python make_phone_model.py <output.glb>

Every part is geometry made by the code below, from measurements of the phone. Nothing is scanned,
traced or imported, and there are no textures: detail is polygons, and what lights up, spins or
slides is a material or node the app's renderer drives. The same code always gives the same file.

One file holds all the finishes. What every phone shares is drawn for each of them; a material with
`only` belongs to some, and FINISHES says which those are and what else is painted differently. An
ordinary glTF viewer knows none of this and shows the lot at once.

The app finds parts by name (ui/phone3d), so a node or material renamed here needs renaming there.
Units are millimetres, which the root node scales to metres. The screen faces +Z and the top is +Y.
"""
import json
import math
import struct
import sys

# ---- The phone, in millimetres -----------------------------------------------------------------

W, H, T = 76.14, 163.42, 8.9           # the official size
HW, HH, HT = W / 2, H / 2, T / 2
R = 4.7                                # corner radius of the outline
LIP_BACK, LIP_FRONT = 1.0, 0.9         # frame showing round the back glass and round the screen
CHAMFER = 0.45
ARC = 12                               # segments in a corner
RING = 64                              # segments round a camera or the fan
LIFT = 0.04                            # how far print and inlays sit off the glass


def bx(x):
    """Across the back from its left edge, as you look at the back, to model X."""
    return HW - x


def by(y):
    """Down from the top edge to model Y."""
    return HH - y


COLUMN_X = bx(13.65)                   # the cameras and the fan share a column
SIDE_X = bx(29.7)                      # the flash and the small camera share another
CAM1 = (COLUMN_X, by(10.9))
CAM2 = (COLUMN_X, by(26.8))
FAN = (COLUMN_X, by(43.1))
FLASH = (SIDE_X, by(11.0))
CAM3 = (SIDE_X, by(26.7))
CAM_R, FAN_R, FLASH_R, CAM3_R = 6.15, 6.4, 2.2, 2.1

# The Magic Key's slot on the right side, and how far the key slides in it. It rests at the end
# nearer the bottom of the phone; pushed towards the cameras it is on.
KEY_SLOT = by(101.0)
KEY_TRAVEL = 1.35

# The air duct runs across the phone from the vent on one side to the vent on the other, with the
# fan standing in it: where its middle is down the phone, half its size that way, and half its depth.
DUCT_Y, DUCT_HALF, DUCT_DEEP = by(42.5), 7.8, 2.1
WALL = 1.4                             # how thick the frame is where the vents go through it

# The back glass is cut into a grid so that each opening has a cell to itself.
X_CUTS = [-(HW - R), 4.0, 12.7, 16.5, 32.3, HW - R]
Y_CUTS = [-(HH - R), 31.0, 46.9, 62.9, HH - R]

# ---- Materials ---------------------------------------------------------------------------------
# base colour is linear RGB + alpha. `kind` tells the app's shader what the material does. `only`
# names the group a part is in, for one that not every finish has: "solid" for what is on an opaque
# back, "sunk" for what any see-through one needs, "clear" and "saga" for what is behind each kind.

MATERIALS = {}


def material(name, base, metal=0.0, rough=0.5, kind="plain", blend=False, only=None):
    MATERIALS[name] = {"base": base, "metal": metal, "rough": rough, "kind": kind, "blend": blend, "only": only}


material("back", (0.93, 0.93, 0.94, 1), 0.0, 0.5, only="solid")
material("frame", (0.80, 0.81, 0.83, 1), 1.0, 0.34)
material("frame_polish", (0.86, 0.87, 0.89, 1), 1.0, 0.10)
material("antenna", (0.50, 0.50, 0.52, 1), 0.0, 0.6)
material("cam_rim", (0.86, 0.87, 0.89, 1), 1.0, 0.10)
material("fan_rim", (0.86, 0.87, 0.89, 1), 1.0, 0.10)
material("power", (0.80, 0.81, 0.83, 1), 1.0, 0.34)
material("power_polish", (0.86, 0.87, 0.89, 1), 1.0, 0.10)
material("power_turned", (0.80, 0.81, 0.83, 1), 1.0, 0.24, kind="turned")
material("cam_ring", (0.045, 0.045, 0.05, 1), 1.0, 0.42)
material("cam_dark", (0.008, 0.008, 0.01, 1), 0.0, 0.75)
material("cam_barrel", (0.10, 0.10, 0.11, 1), 1.0, 0.28)
material("lens", (0.10, 0.24, 0.62, 1), 1.0, 0.06)
material("flash", (0.92, 0.88, 0.74, 1), 0.0, 0.5)
material("flash_led", (1.0, 0.80, 0.30, 1), 0.0, 0.35)
material("fan_bezel", (0.035, 0.035, 0.04, 1), 1.0, 0.36)
material("fan_well", (0.012, 0.012, 0.016, 1), 0.0, 0.8, kind="fan_cavity")
material("fan_blade", (0.20, 0.20, 0.22, 1), 1.0, 0.36, kind="fan_cavity")
material("fan_hub", (0.70, 0.015, 0.02, 1), 0.1, 0.28, kind="fan_cavity")
material("duct", (0.09, 0.09, 0.095, 1), 0.0, 0.55, kind="duct")
material("fan_side", (0.30, 0.30, 0.32, 1), 0.6, 0.36, kind="duct")
material("fan_core", (0.70, 0.015, 0.02, 1), 0.1, 0.30, kind="duct")
material("led_fan", (0.62, 0.62, 0.64, 1), 0.0, 0.45, kind="led_fan")
material("led_logo", (0.70, 0.71, 0.73, 1), 1.0, 0.30, kind="led_logo", only="solid")
material("led_badge", (0.70, 0.71, 0.73, 1), 1.0, 0.30, kind="led_logo", only="solid")
material("print", (0.56, 0.56, 0.58, 1), 0.0, 0.6, only="solid")
material("screen", (0.004, 0.004, 0.005, 1), 0.0, 0.05)
material("display", (0.0, 0.0, 0.0, 1), 0.0, 0.05, kind="display")
material("trigger_pad", (0.66, 0.665, 0.685, 1), 0.75, 0.30)
material("trigger_edge", (0.20, 0.20, 0.21, 1), 0.0, 0.5)
material("trigger", (0.36, 0.36, 0.37, 1), 0.0, 0.42, kind="led_trigger")
material("vent", (0.008, 0.008, 0.008, 1), 0.0, 0.9)
material("slider", (0.78, 0.02, 0.025, 1), 0.2, 0.35)
material("slider_low", (0.30, 0.006, 0.009, 1), 0.2, 0.45)
material("port", (0.02, 0.02, 0.02, 1), 0.0, 0.6)
material("window", (0.02, 0.004, 0.006, 1), 0.0, 0.07)
# Behind the glass of a see-through back. The colours are Moonlight's, and FINISHES has the others.
material("mask", (0.66, 0.665, 0.68, 1), 0.0, 0.35, only="sunk")
material("cloth", (0.63, 0.645, 0.69, 1), 0.0, 0.5, kind="cloth", only="clear")
material("plate", (0.76, 0.765, 0.78, 1), 0.35, 0.45, kind="under", only="clear")
material("shroud", (0.80, 0.805, 0.82, 1), 0.6, 0.42, kind="brushed", only="clear")
material("coil", (0.80, 0.81, 0.84, 1), 0.35, 0.40, kind="coil", only="clear")
material("board", (0.64, 0.645, 0.67, 1), 0.2, 0.50, kind="under", only="clear")
material("trace", (0.38, 0.385, 0.41, 1), 0.2, 0.45, kind="under", only="clear")
material("chip", (0.55, 0.56, 0.60, 1), 0.6, 0.36, only="clear")
material("component", (0.01, 0.01, 0.012, 1), 0.0, 0.5, kind="under", only="clear")
material("contact", (0.80, 0.80, 0.82, 1), 0.3, 0.40, kind="under", only="clear")
material("dots", (0.20, 0.205, 0.22, 1), 0.0, 0.5, kind="under", only="clear")
material("brand", (0.33, 0.335, 0.36, 1), 0.1, 0.5, kind="under", only="clear")
material("small_ring", (0.62, 0.625, 0.64, 1), 0.35, 0.45, kind="under", only="clear")
material("cam_collar", (0.17, 0.17, 0.18, 1), 1.0, 0.26, kind="spun", only="clear")
material("badge", (0.82, 0.82, 0.84, 1), 0.2, 0.45, kind="under", only="clear")
material("etch", (0.30, 0.305, 0.33, 1), 0.1, 0.5, kind="under", only="clear")
material("seam", (0.03, 0.03, 0.035, 1), 0.0, 0.7, kind="under", only="clear")
material("fan_wall", (0.02, 0.02, 0.023, 1), 0.6, 0.40, only="sunk")
material("cam_wall", (0.02, 0.02, 0.023, 1), 0.6, 0.40, only="sunk")
material("socket", (0.02, 0.02, 0.022, 1), 0.0, 0.6, only="clear")
material("screw", (0.72, 0.72, 0.74, 1), 1.0, 0.26, kind="spun", only="clear")
material("fan_tab", (0.02, 0.02, 0.023, 1), 0.6, 0.40, kind="under", only="sunk")
material("led_logo_clear", (0.97, 0.975, 0.99, 1), 0.0, 0.30, kind="led_logo", only="clear")
material("panel", (0.004, 0.004, 0.005, 1), 0.0, 0.20, kind="under", only="saga")
material("carbon", (0.013, 0.013, 0.015, 1), 0.0, 0.34, kind="carbon", only="saga")
material("shroud_saga", (0.58, 0.585, 0.60, 1), 1.0, 0.30, kind="brushed", only="saga")
material("seam_saga", (0.02, 0.02, 0.022, 1), 0.0, 0.7, kind="under", only="saga")
material("screw_saga", (0.32, 0.32, 0.33, 1), 1.0, 0.28, kind="spun", only="saga")
material("socket_saga", (0.02, 0.02, 0.022, 1), 0.0, 0.6, only="saga")
material("gilt", (0.60, 0.34, 0.09, 1), 0.8, 0.30, only="saga")
material("led_logo_saga", (0.83, 0.55, 0.22, 1), 1.0, 0.22, kind="led_logo", only="saga")
# Drawn blended, after everything solid. Invisible in an ordinary viewer except the glass.
material("fan_blur", (0.2, 0.2, 0.22, 0), 0.0, 0.4, kind="fan_blur", blend=True)
material("glass_back", (1, 1, 1, 0.05), 0.0, 0.03, kind="cover", blend=True, only="sunk")
material("glow_fan", (1, 1, 1, 0), 0.0, 1.0, kind="glow_fan", blend=True)
material("glow_logo", (1, 1, 1, 0), 0.0, 1.0, kind="glow_logo", blend=True, only="solid")
material("glow_logo_clear", (1, 1, 1, 0), 0.0, 1.0, kind="glow_logo", blend=True, only="clear")
material("glow_logo_saga", (1, 1, 1, 0), 0.0, 1.0, kind="glow_logo", blend=True, only="saga")
material("glow_trigger", (1, 1, 1, 0), 0.0, 1.0, kind="glow_trigger", blend=True)
material("glass", (1, 1, 1, 0.06), 0.0, 0.03, kind="glass", blend=True)


# ---- Finishes ----------------------------------------------------------------------------------
# In the order the app offers them. `show` is the groups of parts a finish has, and `paint` what it
# colours otherwise: base, metal, rough and, where the material does something else, its kind.
# `focus` is where the app looks for what it lights, where that is not where an opaque back has it;
# None is for a phone without it. Colours are by eye from REDMAGIC's own pictures of each.

def _frame(base, polish, rough=0.36, antenna=None):
    """The metal all round, and everything let into it that is made of the same."""
    return {
        "frame": (base, 1.0, rough), "power": (base, 1.0, rough), "power_turned": (base, 1.0, 0.26),
        "frame_polish": (polish, 1.0, 0.14), "power_polish": (polish, 1.0, 0.14),
        "antenna": (antenna or tuple(c * 0.55 for c in base), 0.0, 0.6),
    }


FINISHES = [
    {"id": "lightspeed", "show": ["solid"], "paint": {}},
    {"id": "shadow", "show": ["solid"], "paint": dict(
        _frame((0.105, 0.107, 0.115), (0.20, 0.205, 0.22), 0.42),
        back=((0.020, 0.020, 0.022), 0.0, 0.24, "facets"),
        cam_rim=((0.13, 0.132, 0.14), 1.0, 0.24),
        fan_rim=((0.13, 0.132, 0.14), 1.0, 0.24),
        trigger=((0.058, 0.059, 0.063), 0.0, 0.42), trigger_pad=((0.070, 0.072, 0.078), 0.75, 0.32), trigger_edge=((0.012, 0.012, 0.013), 0.0, 0.5),
        led_fan=((0.05, 0.05, 0.055), 0.0, 0.45),
        led_logo=((0.74, 0.75, 0.77), 1.0, 0.26),
        led_badge=((0.11, 0.112, 0.12), 1.0, 0.34),
        print=((0.003, 0.008, 0.009), 0.0, 0.5),
    )},
    {"id": "moonlight", "show": ["sunk", "clear"], "focus": {"logo": (13.7, 152.2), "emblem": (53.7, 19.2)}, "paint": dict(
        _frame((0.66, 0.67, 0.69), (0.80, 0.81, 0.83), 0.32),
        cam_rim=((0.035, 0.035, 0.04), 1.0, 0.36),
        fan_rim=((0.02, 0.02, 0.023), 1.0, 0.40),
        trigger=((0.30, 0.302, 0.31), 0.0, 0.42), trigger_pad=((0.54, 0.55, 0.57), 0.75, 0.30), trigger_edge=((0.15, 0.15, 0.16), 0.0, 0.5),
        led_fan=((0.016, 0.016, 0.018), 0.0, 0.45),
        flash=((0.74, 0.72, 0.68), 0.7, 0.30), flash_led=((0.86, 0.66, 0.34), 0.5, 0.32),
    )},
    {"id": "dusk", "show": ["sunk", "clear"], "focus": {"logo": (13.7, 152.2), "emblem": (53.7, 19.2)}, "paint": dict(
        _frame((0.050, 0.051, 0.056), (0.115, 0.118, 0.13), 0.40),
        cam_rim=((0.045, 0.045, 0.05), 1.0, 0.34),
        fan_rim=((0.02, 0.02, 0.023), 1.0, 0.40),
        trigger=((0.036, 0.0365, 0.039), 0.0, 0.42), trigger_pad=((0.036, 0.037, 0.041), 0.75, 0.32), trigger_edge=((0.006, 0.006, 0.007), 0.0, 0.5),
        led_fan=((0.014, 0.014, 0.016), 0.0, 0.45),
        mask=((0.005, 0.005, 0.006), 0.0, 0.30),
        cloth=((0.0175, 0.018, 0.0195), 0.0, 0.5, "cloth"),
        plate=((0.022, 0.0225, 0.0245), 0.3, 0.45, "under"),
        shroud=((0.115, 0.117, 0.122), 1.0, 0.38, "brushed"),
        coil=((0.055, 0.056, 0.06), 0.7, 0.42, "coil"),
        board=((0.028, 0.0285, 0.031), 0.2, 0.5, "under"),
        trace=((0.006, 0.006, 0.007), 0.0, 0.5, "under"),
        chip=((0.006, 0.006, 0.007), 0.2, 0.26),
        contact=((0.62, 0.62, 0.62), 0.3, 0.4, "under"),
        dots=((0.17, 0.172, 0.18), 0.0, 0.5, "under"),
        brand=((0.0025, 0.0025, 0.003), 0.0, 0.35, "under"),
        small_ring=((0.075, 0.078, 0.088), 0.4, 0.40, "under"),
        cam_collar=((0.085, 0.086, 0.092), 1.0, 0.28, "spun"),
        flash=((0.74, 0.72, 0.68), 0.7, 0.30), flash_led=((0.86, 0.66, 0.34), 0.5, 0.32),
        badge=((0.075, 0.076, 0.081), 0.3, 0.45, "under"),
        etch=((0.0035, 0.0035, 0.004), 0.0, 0.45, "under"),
        screw=((0.12, 0.12, 0.127), 1.0, 0.30, "spun"),
        led_logo_clear=((0.56, 0.57, 0.59), 0.6, 0.32),
        seam=((0.003, 0.003, 0.003), 0.0, 0.7, "under"),
    )},
    {"id": "golden", "show": ["sunk", "saga"], "focus": {"logo": (38.07, 140.0), "emblem": None}, "paint": dict(
        _frame((0.60, 0.605, 0.62), (0.82, 0.83, 0.85), 0.20),
        power=((0.80, 0.50, 0.18), 1.0, 0.28), power_turned=((0.80, 0.50, 0.18), 1.0, 0.24), power_polish=((0.86, 0.58, 0.25), 1.0, 0.16),
        cam_rim=((0.06, 0.06, 0.065), 1.0, 0.28),
        fan_rim=((0.80, 0.50, 0.18), 1.0, 0.24),
        fan_bezel=((0.80, 0.50, 0.18), 1.0, 0.30),
        fan_tab=((0.80, 0.50, 0.18), 1.0, 0.26, "under"),
        fan_wall=((0.80, 0.50, 0.18), 1.0, 0.26),
        fan_hub=((0.72, 0.42, 0.13), 0.9, 0.28, "fan_cavity"),
        led_fan=((0.03, 0.03, 0.033), 0.0, 0.45),
        flash=((0.16, 0.16, 0.165), 0.6, 0.35), flash_led=((0.45, 0.42, 0.36), 0.3, 0.35),
        trigger=((0.28, 0.282, 0.29), 0.0, 0.42), trigger_pad=((0.50, 0.505, 0.525), 0.75, 0.26), trigger_edge=((0.14, 0.14, 0.15), 0.0, 0.5),
        mask=((0.004, 0.004, 0.005), 0.0, 0.25),
        slider=((0.10, 0.10, 0.105), 1.0, 0.35), slider_low=((0.02, 0.02, 0.022), 1.0, 0.5),
        fan_core=((0.72, 0.42, 0.13), 0.9, 0.28, "duct"),
    )},
]


# ---- Meshes ------------------------------------------------------------------------------------

class Mesh:
    def __init__(self):
        self.p, self.n, self.t, self.i = [], [], [], []

    def v(self, pos, nrm, uv=(0.0, 0.0)):
        self.p.append(tuple(float(c) for c in pos))
        self.n.append(tuple(float(c) for c in nrm))
        self.t.append(tuple(float(c) for c in uv))
        return len(self.p) - 1

    def tri(self, a, b, c):
        """Wound so that the face looks the way its vertices' normals do."""
        pa, pb, pc = self.p[a], self.p[b], self.p[c]
        u = (pb[0] - pa[0], pb[1] - pa[1], pb[2] - pa[2])
        w = (pc[0] - pa[0], pc[1] - pa[1], pc[2] - pa[2])
        face = (u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0])
        if face[0] ** 2 + face[1] ** 2 + face[2] ** 2 < 1e-16:
            return
        na, nb, nc = self.n[a], self.n[b], self.n[c]
        facing = sum(face[k] * (na[k] + nb[k] + nc[k]) for k in range(3))
        self.i += [a, b, c] if facing >= 0 else [a, c, b]

    def quad(self, a, b, c, d):
        self.tri(a, b, c)
        self.tri(a, c, d)


PARTS = {}


def part(node, mat):
    assert mat in MATERIALS, mat
    return PARTS.setdefault((node, mat), Mesh())


def body(mat):
    return part("body", mat)


# ---- Shapes ------------------------------------------------------------------------------------

def outline():
    """The phone's outline: points and outward normals, counter-clockwise seen from the front.

    The straight edges carry a point wherever the back glass's grid meets them, so that the frame
    and the glass share every vertex along their seam.
    """
    pts = []
    xs, ys = X_CUTS[1:-1], Y_CUTS[1:-1]
    corners = [
        (HW - R, HH - R, 0, [((x, HH), (0, 1)) for x in sorted(xs, reverse=True)]),
        (-(HW - R), HH - R, 90, [((-HW, y), (-1, 0)) for y in sorted(ys, reverse=True)]),
        (-(HW - R), -(HH - R), 180, [((x, -HH), (0, -1)) for x in sorted(xs)]),
        (HW - R, -(HH - R), 270, [((HW, y), (1, 0)) for y in sorted(ys)]),
    ]
    for cx, cy, start, edge in corners:
        for k in range(ARC + 1):
            a = math.radians(start + 90 * k / ARC)
            pts.append(((cx + R * math.cos(a), cy + R * math.sin(a)), (math.cos(a), math.sin(a))))
        pts += edge
    return pts


def sweep(contour, profile, flat=None):
    """Carries `profile`, a list of (inset, z, material), round the contour. One hard-edged strip
    per step of the profile; each step takes the material named at its start. Step `flat` is left
    out along the straight edges, where build_walls puts a wall with openings in it instead."""
    count = len(contour)
    for j in range(len(profile) - 1):
        d0, z0, mat = profile[j]
        d1, z1, _ = profile[j + 1]
        mesh = body(mat)
        dr, dz = -(d1 - d0), z1 - z0
        nr, nz = dz, -dr
        length = math.hypot(nr, nz)
        nr, nz = nr / length, nz / length
        # Facing away from the middle of the frame's section, which is inboard at mid thickness.
        if nr * (3.0 - (d0 + d1) / 2) + nz * ((z0 + z1) / 2) < 0:
            nr, nz = -nr, -nz
        ring = []
        for (x, y), (nx, ny) in contour:
            normal = (nx * nr, ny * nr, nz)
            ring.append((mesh.v((x - nx * d0, y - ny * d0, z0), normal),
                         mesh.v((x - nx * d1, y - ny * d1, z1), normal)))
        for k in range(count):
            (a0, b0), (a1, b1) = ring[k], ring[(k + 1) % count]
            if j == flat:
                (nx0, ny0), (nx1, ny1) = contour[k][1], contour[(k + 1) % count][1]
                if abs(nx0 - nx1) < 1e-9 and abs(ny0 - ny1) < 1e-9:
                    continue
            mesh.quad(a0, a1, b1, b0)


def collar(mesh, rim, corners):
    """Triangles between a ring of vertices, counter-clockwise from due east, and the corners of
    the cell round it, given as (x0, y0), (x1, y0), (x1, y1), (x0, y1). Each corner takes the
    quarter of the ring that faces it, all of which it can see however close the cell's sides are."""
    count = len(rim)
    quarter = count // 4
    facing = (corners[2], corners[3], corners[0], corners[1])
    for q in range(4):
        for k in range(q * quarter, (q + 1) * quarter):
            mesh.tri(rim[k], facing[q], rim[(k + 1) % count])
        # What is left against the side of the cell this quarter ends at.
        mesh.tri(rim[(q + 1) * quarter % count], facing[q], facing[(q + 1) % 4])


def fan_fill(mesh, points, normal, uvs=None):
    """A flat convex polygon."""
    ids = [mesh.v(p, normal, uvs[k] if uvs else (0, 0)) for k, p in enumerate(points)]
    for k in range(1, len(ids) - 1):
        mesh.tri(ids[0], ids[k], ids[k + 1])


def lathe(mesh, centre, profile, zs=-HT, out=-1.0, seg=RING, uv=False):
    """Turns `profile`, a list of (radius, height), round an axis through `centre`.

    Height is measured out of the surface at z = zs: `out` is -1 on the back, where out is -Z. Each
    step is a hard-edged strip that faces out of the surface; a wall needs a slight draft so that
    which way it faces is not left to chance.
    """
    cx, cy = centre
    for j in range(len(profile) - 1):
        (r0, h0), (r1, h1) = profile[j], profile[j + 1]
        dr, dh = r1 - r0, h1 - h0
        nr, nh = dh, -dr
        if nh < 0:
            nr, nh = -nr, -nh
        length = math.hypot(nr, nh)
        nr, nh = nr / length, nh / length
        cols = []
        for k in range(seg + 1):
            a = 2 * math.pi * k / seg
            c, s = math.cos(a), math.sin(a)
            normal = (nr * c, nr * s, out * nh)
            u = k / seg
            cols.append((mesh.v((cx + r0 * c, cy + r0 * s, zs + out * h0), normal, (u, 0.0) if uv else (0, 0)),
                         mesh.v((cx + r1 * c, cy + r1 * s, zs + out * h1), normal, (u, 1.0) if uv else (0, 0))))
        for k in range(seg):
            (a0, b0), (a1, b1) = cols[k], cols[k + 1]
            mesh.quad(a0, a1, b1, b0)


def dome(mesh, centre, radius, h_edge, h_top, rings=6, seg=40):
    """A shallow spherical cap, for a lens."""
    cx, cy = centre
    rise = h_top - h_edge
    sphere = (radius * radius + rise * rise) / (2 * rise)
    grid = []
    for j in range(rings + 1):
        r = radius * j / rings
        h = h_top - (sphere - math.sqrt(sphere * sphere - r * r))
        row = []
        for k in range(seg + 1):
            a = 2 * math.pi * k / seg
            c, s = math.cos(a), math.sin(a)
            row.append(mesh.v((cx + r * c, cy + r * s, -HT - h), (r * c / sphere, r * s / sphere, -math.sqrt(max(0.0, 1 - (r / sphere) ** 2)))))
        grid.append(row)
    for j in range(rings):
        for k in range(seg):
            mesh.quad(grid[j][k], grid[j][k + 1], grid[j + 1][k + 1], grid[j + 1][k])


def on_back(mesh, points, lift=LIFT, uvs=None):
    """A flat convex polygon lying on the back glass. `points` are model (x, y)."""
    fan_fill(mesh, [(x, y, -HT - lift) for x, y in points], (0, 0, -1), uvs)


def ears(points):
    """Triangles, as index triples, that cover any simple polygon. Ear clipping: slow, and plenty
    for outlines of a few dozen points."""
    def cross(o, a, b):
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    count = len(points)
    left = list(range(count))
    if sum(points[k][0] * points[(k + 1) % count][1] - points[(k + 1) % count][0] * points[k][1]
           for k in range(count)) < 0:
        left.reverse()                   # anticlockwise from here on
    out = []
    while len(left) > 3:
        for k in range(len(left)):
            a, b, c = left[k - 1], left[k], left[(k + 1) % len(left)]
            pa, pb, pc = points[a], points[b], points[c]
            turn = cross(pa, pb, pc)
            if abs(turn) < 1e-12:        # on a straight run: nothing to cut off
                del left[k]
                break
            if turn < 0:
                continue                 # a hollow, not an ear
            if any(cross(pa, pb, points[m]) >= 0 and cross(pb, pc, points[m]) >= 0 and cross(pc, pa, points[m]) >= 0
                   for m in left if m not in (a, b, c)):
                continue                 # something else is inside it
            out.append((a, b, c))
            del left[k]
            break
        else:
            raise ValueError("the outline crosses itself")
    out.append(tuple(left))
    return out


def fill_on_back(mesh, points, lift=LIFT):
    """Any simple polygon lying on the back glass, hollows and all. `points` are model (x, y)."""
    ids = [mesh.v((x, y, -HT - lift), (0, 0, -1)) for x, y in points]
    for a, b, c in ears(points):
        mesh.tri(ids[a], ids[b], ids[c])


def stroke(mesh, points, width, lift=LIFT, closed=False):
    """A line of the given width along `points`, model (x, y), on the back glass. Mitred corners."""
    count = len(points)
    half = width / 2
    left, right = [], []
    for k in range(count):
        px, py = points[k]
        before = points[(k - 1) % count] if (closed or k > 0) else None
        after = points[(k + 1) % count] if (closed or k < count - 1) else None

        def unit(a, b):
            dx, dy = b[0] - a[0], b[1] - a[1]
            length = math.hypot(dx, dy)
            return dx / length, dy / length

        d_in = unit(before, points[k]) if before else unit(points[k], after)
        d_out = unit(points[k], after) if after else d_in
        tx, ty = d_in[0] + d_out[0], d_in[1] + d_out[1]
        length = math.hypot(tx, ty)
        if length < 1e-9:
            tx, ty = d_out
        else:
            tx, ty = tx / length, ty / length
        nx, ny = -ty, tx
        # A mitre grows as the corner sharpens; past 2.5 widths it is cut short instead.
        cos_half = max(0.4, nx * -d_out[1] + ny * d_out[0])
        reach = half / cos_half
        left.append(mesh.v((px + nx * reach, py + ny * reach, -HT - lift), (0, 0, -1)))
        right.append(mesh.v((px - nx * reach, py - ny * reach, -HT - lift), (0, 0, -1)))
    for k in range(count if closed else count - 1):
        n = (k + 1) % count
        mesh.quad(left[k], left[n], right[n], right[k])


def pill(length, width, seg=24):
    """A pill outline of `seg` points, a multiple of four: counter-clockwise from its +u end, with
    a point where each axis crosses it, which is what an opening needs of its outline. A circle
    is a pill no longer than it is wide."""
    assert seg % 4 == 0
    r = width / 2
    half = max(0.0, length / 2 - r)
    pts = []
    for k in range(seg):
        a = 2 * math.pi * k / seg
        c, s = math.cos(a), math.sin(a)
        shift = 0.0 if k % (seg // 2) == seg // 4 else math.copysign(half, c)
        pts.append((shift + r * c, r * s))
    return pts


def bar(length, width):
    """A rectangle as eight points, corners and the middles of its sides, in the same order."""
    a, b = length / 2, width / 2
    return [(a, 0.0), (a, b), (0.0, b), (-a, b), (-a, 0.0), (-a, -b), (0.0, -b), (a, -b)]


def box(length, width):
    return [(length / 2, -width / 2), (length / 2, width / 2), (-length / 2, width / 2), (-length / 2, -width / 2)]


def washer(mesh, outline, hole, place, normal):
    """The flat between an outline and a hole in it: lists of (a, b), both counter-clockwise, that
    `place` takes to the model. Every point of the outline has to see the middle of the hole."""
    ca = sum(a for a, _ in hole) / len(hole)
    cb = sum(b for _, b in hole) / len(hole)

    def ring(points):
        """Its vertices and how far round the hole's middle each is, starting from due east."""
        turns = [math.atan2(b - cb, a - ca) % (2 * math.pi) for a, b in points]
        first = turns.index(min(turns))
        order = [(first + k) % len(points) for k in range(len(points))]
        return [mesh.v(place(*points[k]), normal) for k in order], [turns[k] for k in order] + [turns[first] + 2 * math.pi]

    (outer, outer_at), (inner, inner_at) = ring(outline), ring(hole)
    j = k = 0
    while j < len(outer) or k < len(inner):
        # Whichever ring's next point comes first takes the step.
        if k == len(inner) or (j < len(outer) and outer_at[j + 1] <= inner_at[k + 1]):
            mesh.tri(outer[j], outer[(j + 1) % len(outer)], inner[k % len(inner)])
            j += 1
        else:
            mesh.tri(outer[j % len(outer)], inner[(k + 1) % len(inner)], inner[k])
            k += 1


# u runs along the edge, v through the thickness, n out of the phone.
SIDES = {
    "right": ((HW, 0, 0), (0, 1, 0), (0, 0, 1), (1, 0, 0)),
    "left": ((-HW, 0, 0), (0, 1, 0), (0, 0, 1), (-1, 0, 0)),
    "bottom": ((0, -HH, 0), (1, 0, 0), (0, 0, 1), (0, -1, 0)),
    "top": ((0, HH, 0), (1, 0, 0), (0, 0, 1), (0, 1, 0)),
}

# What each side's wall has to be opened for: (along, across, outline), one to a pocket.
OPENINGS = {side: [] for side in SIDES}


def placer(side, along, across, node=None):
    """Takes a point on a side to the model: `along` the edge, `across` the thickness from its
    middle, and out of the side. For a part with a node of its own, to that node instead."""
    origin, u, v, n = SIDES[side]
    if node:
        origin = tuple(origin[k] - NODES[node][k] for k in range(3))
    return lambda a, b, h: tuple(origin[k] + u[k] * (along + a) + v[k] * (across + b) + n[k] * h for k in range(3))


def stack(side, along, across, steps, mats, cap, node=None, sharp=False, hole=None):
    """Outlines piled on one of the four sides. `steps` are (outline, height out of the side); each
    is joined to the next by a band of the material `mats` names for it, and a flat `cap` closes the
    last, unless it is None. A button's steps go up and a pocket's go down. `sharp` keeps an
    outline's corners. `hole` is an opening to leave in the cap: (along, across, outline), measured
    from the stack's middle."""
    n = SIDES[side][3]
    place = placer(side, along, across, node)
    for j in range(len(steps) - 1):
        (shape0, h0), (shape1, h1) = steps[j], steps[j + 1]
        assert len(shape0) == len(shape1)
        mesh = part(node or "body", mats[j])
        low = [place(a, b, h0) for a, b in shape0]
        high = [place(a, b, h1) for a, b in shape1]
        count = len(low)
        middle = [sum(p[k] for p in low) / count for k in range(3)]

        def facing(before, after, k):
            """Which way the band faces at point k, where the outline runs from `before` to `after`."""
            t = [low[after][i] - low[before][i] for i in range(3)]
            w = [high[k][i] - low[k][i] for i in range(3)]
            normal = (t[1] * w[2] - t[2] * w[1], t[2] * w[0] - t[0] * w[2], t[0] * w[1] - t[1] * w[0])
            length = math.sqrt(sum(c * c for c in normal))
            normal = tuple(c / length for c in normal)
            out = sum(normal[i] * n[i] for i in range(3))
            if abs(out) < 1e-4:
                # Upright: going up it faces away from the middle, going down towards it.
                out = (h1 - h0) * sum(normal[i] * ((low[before][i] + low[after][i]) / 2 - middle[i]) for i in range(3))
            return normal if out > 0 else tuple(-c for c in normal)

        if sharp:
            for k in range(count):
                after = (k + 1) % count
                normal = facing(k, after, k)
                mesh.quad(mesh.v(low[k], normal), mesh.v(low[after], normal),
                          mesh.v(high[after], normal), mesh.v(high[k], normal))
        else:
            ring = []
            for k in range(count):
                normal = facing((k - 1) % count, (k + 1) % count, k)
                ring.append((mesh.v(low[k], normal), mesh.v(high[k], normal)))
            for k in range(count):
                (a0, b0), (a1, b1) = ring[k], ring[(k + 1) % count]
                mesh.quad(a0, a1, b1, b0)
    shape, height = steps[-1]
    if cap is None:
        return
    if hole:
        da, db, opening = hole
        washer(part(node or "body", cap), shape, [(da + a, db + b) for a, b in opening],
               lambda a, b: place(a, b, height), n)
    else:
        fan_fill(part(node or "body", cap), [place(a, b, height) for a, b in shape], n)


def pocket(side, along, across, steps, mats, floor):
    """A stack let into a side, and the opening the side's wall needs for it. Its first outline is
    the opening: one from pill, level with the side."""
    assert steps[0][1] == 0.0
    OPENINGS[side].append((along, across, steps[0][0]))
    stack(side, along, across, steps, mats, floor)


def spun(mat, side, along, points):
    """Turns `points`, a list of (radius, height, how far its normal leans outwards), round an axis
    out of a side. The surface is smooth. uv is how far a point is from the axis, along and across."""
    mesh, place = body(mat), placer(side, along, 0.0)
    _, u, v, n = SIDES[side]
    rows = []
    for r, h, lean in points:
        up = math.sqrt(1 - lean * lean)
        row = []
        for k in range(49):
            c, s = math.cos(2 * math.pi * k / 48), math.sin(2 * math.pi * k / 48)
            normal = tuple(lean * (u[i] * c + v[i] * s) + up * n[i] for i in range(3))
            row.append(mesh.v(place(r * c, r * s, h), normal, (r * c, r * s)))
        rows.append(row)
    for a, b in zip(rows, rows[1:]):
        for k in range(48):
            mesh.quad(a[k], a[k + 1], b[k + 1], b[k])


def cushion(mat, side, along, length, width, base, roll, crown, lift=0.0, steps=9):
    """The rolled-over rim of a pad on one of the four sides, a pill `length` by `width` at its foot.
    It starts straight up from `base` and has levelled off `crown` higher and `roll` further in: a
    superellipse, which has no edge to catch the light where one curve would meet another. What is
    inside it is left open. `lift` holds it that far off, for a skin over a pad. The surface is
    smooth. uv is how far a point is from the pad's middle, along and across."""
    mesh, place = body(mat), placer(side, along, 0.0)
    _, u, v, n = SIDES[side]
    rows = []
    for j in range(steps + 1):
        turn = math.pi / 2 * j / steps
        x, y = max(math.cos(turn), 0.0) ** (2 / 3), math.sin(turn) ** (2 / 3)
        lean, up = x * x / roll, y * y / crown
        size = math.hypot(lean, up)
        lean, up = lean / size, up / size
        inset = roll * (1 - x)
        row = []
        for k, (a, b) in enumerate(pill(length - 2 * inset, width - 2 * inset, 48)):
            c, s = math.cos(2 * math.pi * k / 48), math.sin(2 * math.pi * k / 48)
            a, b = a + lift * lean * c, b + lift * lean * s
            row.append(mesh.v(place(a, b, base + crown * y + lift * up),
                              tuple(lean * (u[i] * c + v[i] * s) + up * n[i] for i in range(3)), (a, b)))
        rows.append(row)
    for low, high in zip(rows, rows[1:]):
        for k in range(48):
            mesh.quad(low[k], low[(k + 1) % 48], high[(k + 1) % 48], high[k])


def rib(length, width, middle, half, lean, steps=5):
    """The outline of a slanting band across a pill `length` by `width`: `middle` is where along the
    pill it crosses, `half` is half how wide it is, and `lean` its angle to the pill. The same number
    of points whatever the size, so that a smaller one can be stacked on it."""
    r, straight = width / 2, (length - width) / 2
    d, across = (math.cos(lean), -math.sin(lean)), (math.sin(lean), math.cos(lean))

    def inside(a, b):
        return math.hypot(max(abs(a) - straight, 0.0), b) <= r

    ends = []
    for k in range(steps + 1):
        s = middle * across[0] + half * (2 * k / steps - 1)
        a, b = s * across[0], s * across[1]
        # The nearest point of this line to the pill's own middle line, and out from it both ways.
        t = max(-r * 2, min(r * 2, b / -d[1]))
        t = min((t + 0.02 * j for j in range(-120, 121)),
                key=lambda t: math.hypot(max(abs(a + d[0] * t) - straight, 0.0), b + d[1] * t))
        assert inside(a + d[0] * t, b + d[1] * t), "a rib misses the key"
        pair = []
        for way in (-1, 1):
            low, high = 0.0, length + width
            for _ in range(40):
                mid = (low + high) / 2
                low, high = (mid, high) if inside(a + d[0] * (t + way * mid), b + d[1] * (t + way * mid)) else (low, mid)
            pair.append((a + d[0] * (t + way * low), b + d[1] * (t + way * low)))
        ends.append(pair)
    return [near for near, _ in ends] + [far for _, far in reversed(ends)]


# ---- The body ----------------------------------------------------------------------------------

def build_frame(contour):
    sweep(contour, [
        (LIP_BACK, -HT, "frame"),
        (CHAMFER, -HT, "frame_polish"),
        (0.0, -HT + CHAMFER, "frame"),
        (0.0, HT - CHAMFER, "frame_polish"),
        (CHAMFER, HT, "frame"),
        (LIP_FRONT, HT, "frame"),
    ], flat=2)


def build_back_glass():
    """The back, as a grid of cells with the camera and fan openings cut out of the cells they sit in."""
    mesh = body("back")
    hwp, hhp, rp = HW - LIP_BACK, HH - LIP_BACK, R - LIP_BACK
    xs = [-hwp] + X_CUTS + [hwp]
    ys = [-hhp] + Y_CUTS + [hhp]
    holes = [(CAM1, CAM_R), (CAM2, CAM_R), (FAN, FAN_R), (FLASH, FLASH_R), (CAM3, CAM3_R)]
    z, normal = -HT, (0, 0, -1)
    for i in range(len(xs) - 1):
        for j in range(len(ys) - 1):
            x0, x1, y0, y1 = xs[i], xs[i + 1], ys[j], ys[j + 1]
            at_x_edge, at_y_edge = i in (0, len(xs) - 2), j in (0, len(ys) - 2)
            if at_x_edge and at_y_edge:
                # A corner: a quarter disc about the corner's own centre.
                cx = x1 if i == 0 else x0
                cy = y1 if j == 0 else y0
                start = {(False, False): 0, (True, False): 90, (True, True): 180, (False, True): 270}[(i == 0, j == 0)]
                pts = [(cx, cy, z)]
                for k in range(ARC + 1):
                    a = math.radians(start + 90 * k / ARC)
                    pts.append((cx + rp * math.cos(a), cy + rp * math.sin(a), z))
                fan_fill(mesh, pts, normal)
                continue
            inside = [(c, r) for c, r in holes if x0 < c[0] < x1 and y0 < c[1] < y1]
            corners = [mesh.v((x, y, z), normal) for x, y in ((x0, y0), (x1, y0), (x1, y1), (x0, y1))]
            if not inside:
                mesh.quad(*corners)
                continue
            assert len(inside) == 1, "one opening to a cell"
            (cx, cy), radius = inside[0]
            assert x0 < cx - radius and cx + radius < x1 and y0 < cy - radius and cy + radius < y1
            rim = [mesh.v((cx + radius * math.cos(2 * math.pi * k / RING), cy + radius * math.sin(2 * math.pi * k / RING), z), normal)
                   for k in range(RING)]
            collar(mesh, rim, corners)


def build_camera(centre):
    """A main camera: a dark ring stepping down into a well, the barrel and its lens, glass over the top."""
    lathe(body("cam_rim"), centre, [(CAM_R, 0.0), (6.0, 0.0)])
    lathe(body("cam_ring"), centre, [(6.0, 0.0), (5.55, -0.08), (5.5, -0.17), (5.05, -0.25), (5.0, -0.34), (4.5, -0.42)])
    lathe(body("cam_dark"), centre, [(4.5, -0.42), (4.3, -1.6), (3.3, -1.6)])
    lathe(body("cam_barrel"), centre, [(3.3, -1.6), (3.2, -1.1), (2.3, -1.1), (2.1, -1.5)])
    dome(body("lens"), centre, 2.1, -1.5, -1.15)
    lathe(body("glass"), centre, [(6.0, 0.0), (0.0, 0.0)])


def build_small_camera(centre):
    lathe(body("cam_rim"), centre, [(CAM3_R, 0.0), (1.95, 0.0)], seg=40)
    lathe(body("cam_dark"), centre, [(1.95, 0.0), (1.25, -0.6), (1.0, -0.6)], seg=40)
    dome(body("lens"), centre, 1.0, -0.6, -0.42, rings=4, seg=28)
    lathe(body("glass"), centre, [(1.95, 0.0), (0.0, 0.0)], seg=40)


def build_flash(centre):
    lathe(body("cam_rim"), centre, [(FLASH_R, 0.0), (2.05, 0.0)], seg=40)
    lathe(body("flash"), centre, [(2.05, 0.0), (1.9, -0.25), (0.0, -0.25)], seg=40)
    lathe(body("flash_led"), centre, [(0.75, -0.22), (0.0, -0.22)], seg=24)
    lathe(body("glass"), centre, [(2.05, 0.0), (0.0, 0.0)], seg=40)


def build_fan():
    """The fan's window: bezel, the light ring with its two struts, the well, and glass over it.
    What turns is the `fan_rotor` node, which sits in the well."""
    lathe(body("fan_rim"), FAN, [(FAN_R, 0.0), (6.2, 0.0)])
    lathe(body("fan_bezel"), FAN, [(6.2, 0.0), (5.42, -0.18)])
    # u runs round the ring and v across it, for the shader to colour by.
    lathe(body("led_fan"), FAN, [(5.42, -0.3), (4.19, -0.3)], uv=True)
    lathe(body("fan_bezel"), FAN, [(5.42, -0.18), (5.40, -0.3)])
    lathe(body("fan_well"), FAN, [(4.19, -0.3), (4.12, -2.2), (0.0, -2.2)])
    # The struts at twelve and six o'clock that split the ring in two.
    for sign in (1, -1):
        y0, y1 = FAN[1] + sign * 4.0, FAN[1] + sign * 5.6
        fan_fill(body("fan_bezel"), [(FAN[0] - 0.65, y0, -HT + 0.2), (FAN[0] + 0.65, y0, -HT + 0.2),
                                     (FAN[0] + 0.65, y1, -HT + 0.2), (FAN[0] - 0.65, y1, -HT + 0.2)], (0, 0, -1))
    lathe(body("glass"), FAN, [(6.2, 0.0), (0.0, 0.0)])

    # The rotor, about its own axis. Its z is depth into the phone: 0 is the back glass.
    vanes, inner, outer, top, bottom = 31, 1.6, 3.95, 1.0, 1.8
    blade = part("fan_rotor", "fan_blade")
    pitch = 2 * math.pi / vanes
    steps = 6
    for v in range(vanes):
        rows = []
        for s in range(steps + 1):
            r = inner + (outer - inner) * s / steps
            lean = v * pitch - 0.5 * (r - inner) / (outer - inner)
            lead = (r * math.cos(lean), r * math.sin(lean), top)
            trail = (r * math.cos(lean + 0.62 * pitch), r * math.sin(lean + 0.62 * pitch), bottom)
            rows.append((lead, trail))
        for s in range(steps):
            (a, b), (c, d) = rows[s], rows[s + 1]
            e1 = (c[0] - a[0], c[1] - a[1], c[2] - a[2])
            e2 = (b[0] - a[0], b[1] - a[1], b[2] - a[2])
            n = (e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0])
            length = math.sqrt(n[0] ** 2 + n[1] ** 2 + n[2] ** 2)
            n = tuple(c / length for c in n)
            if n[2] > 0:
                n = tuple(-c for c in n)
            blade.quad(blade.v(a, n), blade.v(c, n), blade.v(d, n), blade.v(b, n))
    origin = (0.0, 0.0)
    lathe(blade, origin, [(4.05, -1.95), (1.5, -1.95)], zs=0.0, seg=48)
    lathe(blade, origin, [(4.05, -1.0), (3.85, -1.0)], zs=0.0, seg=48)
    lathe(part("fan_rotor", "fan_hub"), origin, [(1.5, -2.0), (1.42, -0.95), (1.22, -0.8), (0.0, -0.8)], zs=0.0, seg=32)

    build_duct()

    # What the rotor fades into at speed, and the light the ring throws on the glass round it.
    lathe(body("fan_blur"), FAN, [(4.05, -0.9), (1.4, -0.9)], uv=True)
    lathe(body("glow_fan"), FAN, [(14.0, 0.07), (5.42, 0.07)], uv=True)


def build_duct():
    """The air duct under the fan's well, which the vents open into, and the fan's sides, which are
    seen through them. The fan is let into it between two rings that carry its light."""
    duct = body("duct")
    end, deep = HW - WALL, DUCT_DEEP
    y0, y1 = DUCT_Y - DUCT_HALF, DUCT_Y + DUCT_HALF
    for z in (-deep, deep):
        duct.quad(*(duct.v((x, y, z), (0, 0, math.copysign(1, -z))) for x, y in ((-end, y0), (end, y0), (end, y1), (-end, y1))))
    for y, facing in ((y0, 1), (y1, -1)):
        duct.quad(*(duct.v((x, y, z), (0, facing, 0)) for x, z in ((-end, -deep), (end, -deep), (end, deep), (-end, deep))))
    # The housing closes the duct to either side of the fan, so that all the air goes through it.
    # What can be seen from both sides, here and below, is there twice: only fronts are drawn.
    x = FAN[0] - 2.1
    for low, high in ((y0, FAN[1] - 5.85), (FAN[1] + 5.85, y1)):
        for facing in (1, -1):
            duct.quad(*(duct.v((x, y, z), (facing, 0, 0)) for y, z in ((low, -deep), (high, -deep), (high, deep), (low, deep))))

    # From the back's side to the screen's: a ring of light, the rotor, and another ring. Heights
    # are from the middle of the phone. A wall drafted this little faces outwards. It is all wider
    # than the window in the back, and phone.frag has the same two sizes.
    ring, rotor = 6.8, 6.1
    for way in (-1, 1):
        def turned(mat, node, *points, **more):
            """A lathe about the fan's axis whose heights go from the phone's middle outwards."""
            centre, drop = ((0.0, 0.0), HT) if node == "fan_rotor" else (FAN, 0.0)
            lathe(part(node, mat), centre, list(points), zs=drop, out=float(way), seg=48, **more)

        lathe(body("fan_side"), FAN, [(rotor + 0.07, -1.6), (ring, -1.6)], zs=0.0, out=float(-way), seg=48)
        turned("led_fan", "body", (ring + 0.001, 1.6), (ring, 1.95), uv=True)
        turned("fan_side", "body", (ring + 0.001, 1.95), (ring, deep + 0.02))
        turned("fan_side", "fan_rotor", (rotor + 0.001, 1.42), (rotor, 1.63))
        turned("fan_side", "fan_rotor", (rotor, 1.42), (3.9, 1.42))
        lathe(part("fan_rotor", "fan_side"), (0.0, 0.0), [(rotor, -1.42), (3.9, -1.42)], zs=HT, out=float(-way), seg=48)
        turned("fan_core", "fan_rotor", (4.001, 0.0), (4.0, 1.42))
        turned("fan_blur", "body", (rotor + 0.011, 0.0), (rotor + 0.01, 1.42), uv=True)

    # The vanes sweep back as they go out, so that from the side each is a slat.
    vane = part("fan_rotor", "fan_side")
    vanes, steps = 31, 4
    for k, side in ((k, side) for k in range(vanes) for side in (1, -1)):
        rows = []
        for s in range(steps + 1):
            r, a = 4.1 + (rotor - 4.15) * s / steps, 2 * math.pi * k / vanes - 0.4 * s / steps
            run, turn = rotor - 4.15, -0.4 * r         # how far it goes out, and round, for each step
            size = side * math.hypot(run, turn)
            normal = ((-turn * math.cos(a) - run * math.sin(a)) / size, (-turn * math.sin(a) + run * math.cos(a)) / size, 0.0)
            rows.append([vane.v((r * math.cos(a), r * math.sin(a), HT + z), normal) for z in (-1.42, 1.42)])
        for (a, b), (c, d) in zip(rows, rows[1:]):
            vane.quad(a, c, d, b)


# ---- Print and inlays on the back --------------------------------------------------------------

def mirrored(centre, points):
    """Points drawn as you see them on the back, x to the right, to model (x, y)."""
    return [(centre[0] - x, centre[1] + y) for x, y in points]


def glow(centre, mat="glow_logo"):
    """The light a lit inlay throws on the glass round it: a soft patch the shader shapes."""
    gw, gh = 12.5, 13.5
    corners = [(-gw, -gh), (gw, -gh), (gw, gh), (-gw, gh)]
    on_back(body(mat), mirrored(centre, corners), lift=0.07, uvs=[(0, 0), (1, 0), (1, 1), (0, 1)])


def build_emblem():
    """The X on the upper right: a needle one way, a hollow skewed bar the other. It lights with
    the badge, so it is made of the same material."""
    centre = (bx(55.0), by(19.2))
    mesh = body("led_logo")
    needle = [(-4.9, 6.25), (0.42, 0.33), (4.9, -6.25), (-0.42, -0.33)]
    on_back(mesh, mirrored(centre, needle[:3]))
    on_back(mesh, mirrored(centre, [needle[0], needle[2], needle[3]]))
    bar = [(-3.18, -6.02), (4.97, 1.61), (4.97, 6.32), (-3.18, -1.44)]
    stroke(mesh, mirrored(centre, _inset(bar, 0.5)), 1.0, closed=True)
    glow(centre)


def _inset(points, by_mm):
    """A convex outline moved inwards by `by_mm`, so that a stroke along it ends on the original."""
    count = len(points)
    cx = sum(p[0] for p in points) / count
    cy = sum(p[1] for p in points) / count
    lines = []
    for k in range(count):
        a, b = points[k], points[(k + 1) % count]
        dx, dy = b[0] - a[0], b[1] - a[1]
        length = math.hypot(dx, dy)
        nx, ny = -dy / length, dx / length
        if nx * (cx - a[0]) + ny * (cy - a[1]) < 0:
            nx, ny = -nx, -ny
        lines.append(((a[0] + nx * by_mm, a[1] + ny * by_mm), (dx, dy)))
    out = []
    for k in range(count):
        (p, d), (q, e) = lines[k - 1], lines[k]
        det = d[0] * e[1] - d[1] * e[0]
        s = ((q[0] - p[0]) * e[1] - (q[1] - p[1]) * e[0]) / det
        out.append((p[0] + d[0] * s, p[1] + d[1] * s))
    return out


# The badge, in millimetres from its middle as it is seen on the back, 8.13 wide and 11.2 tall. Half
# of it: one of the two outer pieces, and the left side of the middle piece, from the centre line
# under the crossing round to the centre line over it. The other half is the same, mirrored.
LOGO_SIDE = [
    (-3.117, 3.834), (-2.245, 3.238), (-2.248, 1.289), (-3.095, 1.531), (-2.253, 0.115),
    (-2.242, -1.605), (-2.204, -2.290), (-2.118, -2.990), (-2.029, -3.409), (-1.935, -3.744),
    (-2.204, -3.470), (-2.438, -3.113), (-2.646, -2.684), (-2.846, -2.105), (-2.967, -1.605),
    (-3.054, -1.007), (-3.124, 0.451), (-4.066, 2.162), (-3.126, 1.894),
]
LOGO_CORE = [
    (0.0, 0.541), (-0.557, 0.362), (-0.548, -3.324), (-0.464, -4.447), (-0.313, -5.594),
    (-0.426, -5.459), (-0.631, -5.133), (-0.980, -4.451), (-1.271, -3.662), (-1.388, -3.228),
    (-1.451, -2.888), (-1.506, -2.480), (-1.526, -2.057), (-1.525, 0.334), (-0.515, 0.698),
    (-1.525, 1.063), (-1.525, 5.607), (-0.560, 4.928), (-0.560, 1.035), (0.0, 0.863),
]


def build_logo(centre=(bx(13.65), by(149.5)), mat="led_badge", lift=LIFT, light="glow_logo"):
    """The badge near the bottom that lights up."""
    mesh = body(mat)

    def across(points):
        return [(-x, y) for x, y in points]

    # Up the left of the middle piece, then back down its right.
    core = LOGO_CORE + across(LOGO_CORE)[-2:0:-1]
    for piece in (LOGO_SIDE, across(LOGO_SIDE), core):
        fill_on_back(mesh, mirrored(centre, piece), lift)
    glow(centre, light)


# Letters on a unit square, as strokes. Thin and wide, like the wordmark's.
LETTERS = {
    "R": [[(0, 0), (0, 1), (0.82, 1), (1, 0.84), (1, 0.62), (0.82, 0.46), (0, 0.46)], [(0.5, 0.46), (1, 0)]],
    "E": [[(1, 1), (0, 1), (0, 0), (1, 0)], [(0, 0.5), (0.8, 0.5)]],
    "D": [[(0, 0), (0, 1), (0.74, 1), (1, 0.76), (1, 0.24), (0.74, 0), (0, 0)]],
    "M": [[(0, 0), (0, 1), (0.5, 0.36), (1, 1), (1, 0)]],
    "A": [[(0, 0), (0.5, 1), (1, 0)], [(0.21, 0.38), (0.79, 0.38)]],
    "G": [[(1, 0.8), (0.8, 1), (0.2, 1), (0, 0.8), (0, 0.2), (0.2, 0), (0.8, 0), (1, 0.2), (1, 0.5), (0.55, 0.5)]],
    "I": [[(0.5, 0), (0.5, 1)]],
    "C": [[(1, 0.8), (0.8, 1), (0.2, 1), (0, 0.8), (0, 0.2), (0.2, 0), (0.8, 0), (1, 0.2)]],
    "O": [[(0.8, 1), (0.2, 1), (0, 0.8), (0, 0.2), (0.2, 0), (0.8, 0), (1, 0.2), (1, 0.8), (0.8, 1)]],
    "L": [[(0, 1), (0, 0), (1, 0)]],
    "N": [[(0, 0), (0, 1), (1, 0), (1, 1)]],
    "S": [[(1, 0.85), (0.85, 1), (0.15, 1), (0, 0.85), (0, 0.62), (0.15, 0.5), (0.85, 0.5), (1, 0.38), (1, 0.15),
           (0.85, 0), (0.15, 0), (0, 0.15)]],
}

# What is written on the cooling band is made of dots, five high.
DOTTED = {
    "C": (".#####", "#.....", "#.....", "#.....", ".#####"),
    "O": (".####.", "#....#", "#....#", "#....#", ".####."),
    "L": ("#....", "#....", "#....", "#....", "#####"),
    "I": ("#", "#", "#", "#", "#"),
    "N": ("#....#", "##...#", "#.#..#", "#..#.#", "#...##"),
    "G": (".#####", "#.....", "#.....", "#....#", ".#####"),
    "S": (".####.", "#.....", ".####.", ".....#", ".####."),
    "Y": ("#...#", "#...#", ".#.#.", "..#..", "..#.."),
    "T": ("#####", "..#..", "..#..", "..#..", "..#.."),
    "E": ("######", "#.....", "######", "#.....", "######"),
    "M": ("#...#", "##.##", "#.#.#", "#...#", "#...#"),
}


def bend(centre_x, start, end, steps=8):
    """Half of the wordmark's round letters: from `start` to `end`, in degrees."""
    return [(centre_x + 1.1 * math.cos(math.radians(start + (end - start) * k / steps)),
             1.1 + 1.1 * math.sin(math.radians(start + (end - start) * k / steps))) for k in range(steps + 1)]


# The wordmark on the battery, in millimetres: how far up the back each letter starts, and its strokes,
# along it and up from its foot. The R and the E are open at the back, and the A has no bar.
BRAND = [
    (92.6, [[(0, 2.2), (2.4, 2.2), (2.95, 1.9), (2.95, 1.4), (2.4, 1.1), (0, 1.1), (0, 0)], [(1.9, 1.1), (2.95, 0)]]),
    (87.9, [[(0, 2.2), (3.1, 2.2)], [(3.1, 1.1), (0, 1.1), (0, 0), (3.1, 0)]]),
    (83.1, [[(1.4, 0), (0, 0), (0, 2.2)] + bend(1.7, 90, -90) + [(1.4, 0)]]),
    (78.5, [[(0, 0), (0, 2.2), (1.55, 0.05), (3.1, 2.2), (3.1, 0)]]),
    (73.75, [[(0, 0), (1.45, 2.2), (2.9, 0)]]),
    (69.9, [[(2.9, 2.2)] + bend(1.1, 90, 270) + [(2.8, 0), (2.8, 1.1)]]),
    (65.5, [[(0, 0), (0, 2.2)]]),
    (64.1, [[(2.9, 2.2)] + bend(1.1, 90, 270) + [(2.9, 0)]]),
]


def lettering(mesh, text, x, y, cap, wide, gap, weight, lift):
    """`text` as strokes, from (x, y) in millimetres from the back's top left corner: the foot of its
    first letter."""
    along = 0.0
    for letter in text:
        if letter == " ":
            along += wide * 0.8
            continue
        width = 0.0 if letter == "I" else wide
        for line in LETTERS[letter]:
            pts = [(along + (0.0 if letter == "I" else a * width), b * cap) for a, b in line]
            stroke(mesh, [(bx(x + a), by(y - b)) for a, b in pts], weight, lift)
        along += width + gap


def dotted(mesh, text, x, y, pitch, size, lift):
    """`text` in dots, reading up the back: `x` is its letters' tops, and `y` where it starts."""
    for letter in text:
        rows = DOTTED[letter]
        for down, row in enumerate(rows):
            for along, dot in enumerate(row):
                if dot == "#":
                    cx, cy = x + down * pitch, y - along * pitch
                    on_back(mesh, flat(rectangle(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)), lift)
        y -= (len(rows[0]) - 1) * pitch + 0.6


def curve(points, steps=5):
    """A smooth line through `points` (Catmull-Rom), which starts at the first and ends at the last."""
    ends = [points[0]] + list(points) + [points[-1]]
    out = [points[0]]
    for a, b, c, d in zip(ends, ends[1:], ends[2:], ends[3:]):
        for k in range(1, steps + 1):
            t = k / steps
            out.append(tuple(0.5 * (2 * b[i] + (c[i] - a[i]) * t + (2 * a[i] - 5 * b[i] + 4 * c[i] - d[i]) * t * t
                                    + (3 * b[i] - a[i] - 3 * c[i] + d[i]) * t ** 3) for i in (0, 1)))
    return out


def oval(cx, cy, rx, ry, start=0, end=360, steps=20):
    """Part of an oval, from `start` to `end` in degrees: 0 is to the right, and 90 is down."""
    return [(cx + rx * math.cos(math.radians(start + (end - start) * k / steps)),
             cy + ry * math.sin(math.radians(start + (end - start) * k / steps))) for k in range(steps + 1)]


def build_plate(mesh, lift):
    """The chip maker's plate on the cooling band: its name, the chip's, and its flame.

    The name Snapdragon and the flame are Qualcomm's trademarks. They are drawn because the phone
    has them there, and no right to them is passed on."""
    sheet("badge", rectangle(58.4, 38.3, 69.45, 49.2), lift - 0.04)

    def line(points, width, closed=False):
        stroke(mesh, flat(points[:-1] if closed else points), width, lift, closed=closed)

    # The name: small letters from `top` to `foot`, whose bowls are ovals.
    weight, top, foot = 0.17, 39.54, 40.27
    middle, tall, wide = (top + foot) / 2, (foot - top) / 2, 0.34

    def arch(x, right):
        """The letter n."""
        line([(x, top - 0.08), (x, foot + 0.08)], weight)
        half = (right - x) / 2
        line(oval(x + half, top + half, half, half, 180, 360, 10) + [(right, foot + 0.08)], weight)

    line(curve([(60.12, 39.32), (59.95, 39.19), (59.72, 39.18), (59.52, 39.34), (59.55, 39.56), (59.8, 39.71),
                (60.05, 39.85), (60.12, 40.06), (59.95, 40.25), (59.7, 40.28), (59.46, 40.13)], 3), weight)
    arch(60.5, 61.1)
    for x in (61.83, 63.83, 65.4, 66.4, 67.42):
        line(oval(x, middle, wide, tall), weight, closed=True)
    for x in (62.19, 65.76):
        line([(x, top - 0.08), (x, foot + 0.08)], weight)
    line([(62.51, top - 0.08), (62.51, 40.72)], weight)
    line(oval(62.87, middle, wide, tall), weight, closed=True)
    line([(64.19, 39.1), (64.19, foot + 0.08)], weight)
    line([(64.52, top - 0.08), (64.52, foot + 0.08)], weight)
    line(curve([(64.52, 39.82), (64.64, 39.62), (64.88, top)], 3), weight)
    line([(66.76, top - 0.08), (66.76, 40.36)] + oval(66.42, 40.36, 0.34, 0.33, 0, 150, 8)[1:], weight)
    arch(68.03, 68.65)

    # The chip.
    line(oval(60.12, 45.08, 0.6, 0.5), 0.23, closed=True)
    line(oval(60.14, 46.13, 0.73, 0.54), 0.23, closed=True)
    weight = 0.15
    line([(59.98, 47.28), (59.41, 47.28), (59.41, 48.2), (59.98, 48.2)], weight)
    line([(59.41, 47.73), (59.92, 47.73)], weight)
    line([(60.34, 47.18), (60.34, 48.27)], weight)
    line([(60.73, 47.52), (60.73, 48.27)], weight)
    line([(60.73, 47.19), (60.73, 47.35)], weight)
    line([(61.14, 47.28), (61.14, 48.05), (61.22, 48.2), (61.38, 48.2)], weight)
    line([(60.98, 47.58), (61.37, 47.58)], weight)
    line([(61.58, 47.87)] + oval(61.89, 47.87, 0.31, 0.34, 0, -320, 16), weight)

    # The flame: its sweeps, and the corners where they meet.
    flame = [curve(run) for run in (
        [(69.05, 41.5), (68.2, 41.48), (67.6, 41.6), (67.0, 41.9), (66.5, 42.23), (66.1, 42.58), (65.8, 42.95), (65.47, 43.3)],
        [(65.38, 42.7), (65.1, 42.95), (64.8, 43.35), (64.6, 43.8), (64.53, 44.25), (64.62, 44.7), (64.85, 45.13),
         (65.2, 45.46), (65.7, 45.77), (66.2, 46.06), (66.62, 46.42), (66.93, 46.85), (67.1, 47.35), (67.14, 47.9), (67.04, 48.55)],
        [(66.96, 48.3), (66.76, 47.86), (66.5, 47.43), (66.17, 47.1), (65.7, 46.83), (65.0, 46.6), (64.5, 46.35), (64.2, 45.95)],
        [(64.3, 46.6), (64.6, 47.3), (65.0, 47.95), (65.4, 48.5), (65.85, 49.0)],
        [(69.45, 49.0), (69.45, 45.27)],
        [(69.0, 45.07), (68.5, 44.82), (68.0, 44.57), (67.5, 44.25), (67.15, 43.87), (66.97, 43.4), (66.91, 42.9),
         (66.98, 42.48), (67.2, 42.1), (67.55, 41.82), (68.1, 41.63)],
    )]
    fill_on_back(mesh, flat([point for run in flame for point in run]), lift)


def build_print():
    """The wordmark reading up the back, the chevrons under it, and the line down to the badge."""
    mesh = body("print")
    cap, wide, gap, weight = 1.85, 1.95, 0.76, 0.26
    x_base = bx(13.6) - cap / 2          # letters stand towards +X, which is to the left on the back
    y = by(73.7)                         # the wordmark starts at its lowest point and reads upwards
    for letter in "REDMAGIC":
        width = 0.3 if letter == "I" else wide
        for line in LETTERS[letter]:
            pts = [(x_base + b * cap, y + (a if letter != "I" else 0.5) * width) for a, b in line]
            stroke(mesh, pts, weight)
        y += width + gap
    x = bx(13.6)
    for k, tip in enumerate((77.0, 78.25, 79.5)):
        stroke(mesh, [(x + 0.8, by(tip - 0.8)), (x, by(tip)), (x - 0.8, by(tip - 0.8))], 0.2 - 0.03 * k)
    stroke(mesh, [(x, by(83.0)), (x, by(142.8))], 0.3)
    stroke(mesh, [(x, by(156.6)), (x, by(162.2))], 0.3)


# ---- Behind a see-through back -----------------------------------------------------------------
# Measured in millimetres from the back's top left corner, as you look at it. The glass is where the
# opaque back is, with a painted border; everything here is on a floor under it, so that it moves
# against the border as the phone turns. The floor has no openings: the shader leaves out of it, and
# of what lies on it, whatever is inside HOLES.

HOLES = [(CAM1, CAM_R), (CAM2, CAM_R), (FAN, FAN_R), (FLASH, FLASH_R), (CAM3, CAM3_R)]
FLOOR = -0.62
WINDOW = [(3.58, 3.46), (72.8, 3.46), (72.8, 160.4), (3.58, 160.4), (3.58, 113.5), (5.3, 111.5), (5.3, 92.6), (3.58, 90.6)]
SHROUD_TOP = 34.65


def flat(points):
    return [(bx(x), by(y)) for x, y in points]


def rectangle(x0, y0, x1, y1):
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]


def rounded(points, radius, steps=6):
    """The outline with its corners taken off, `steps` + 1 points to a corner."""
    count, out = len(points), []
    for k in range(count):
        a, b, c = points[k - 1], points[k], points[(k + 1) % count]
        ends = []
        for other in (a, c):
            length = math.hypot(other[0] - b[0], other[1] - b[1])
            cut = min(radius, length * 0.49) / length
            ends.append((b[0] + (other[0] - b[0]) * cut, b[1] + (other[1] - b[1]) * cut))
        for s in range(steps + 1):
            u = s / steps
            out.append(tuple((1 - u) ** 2 * ends[0][i] + 2 * u * (1 - u) * b[i] + u * u * ends[1][i] for i in range(2)))
    return out


def sheet(mat, points, lift, edge=None, of=""):
    """A flat part, with a dark line round it if `edge` says how wide. `of` ends the names of the
    materials that Golden Saga has its own of."""
    fill_on_back(body(mat), flat(points), lift)
    if edge:
        stroke(body("seam" + of), flat(points), edge, lift + 0.03, closed=True)


def build_window(contour):
    """The painted border, the edge it has down to the floor, and the glass over all of it."""
    window = rounded(WINDOW, 0.6, 3)
    hole = flat(window)[::-1]
    # Counter-clockwise from the front, as the frame's own outline is, whose points it shares.
    if sum(hole[k][0] * hole[(k + 1) % len(hole)][1] - hole[(k + 1) % len(hole)][0] * hole[k][1] for k in range(len(hole))) < 0:
        hole.reverse()
    rim = [(x - nx * LIP_BACK, y - ny * LIP_BACK) for (x, y), (nx, ny) in contour]
    # The opening has a hollow in it, so the border is cut into two plain shapes, through the
    # corners at its top left and bottom right, rather than fanned round its middle.
    mesh = body("mask")

    def arc(points, start, end):
        return [points[(start + k) % len(points)] for k in range((end - start) % len(points) + 1)]

    def corner(points, x, y):
        return min(range(len(points)), key=lambda k: math.hypot(points[k][0] - x, points[k][1] - y))

    (o0, i0), (o1, i1) = ((corner(rim, x, y), corner(hole, x, y)) for x, y in ((HW, HH), (-HW, -HH)))
    for (oa, ia), (ob, ib) in (((o0, i0), (o1, i1)), ((o1, i1), (o0, i0))):
        fill_on_back(mesh, arc(rim, oa, ob) + arc(hole, ia, ib)[::-1], 0.0)
    for k in range(len(hole)):
        (x0, y0), (x1, y1) = hole[k], hole[(k + 1) % len(hole)]
        length = math.hypot(x1 - x0, y1 - y0)
        if length < 1e-6:
            continue
        normal = (-(y1 - y0) / length, (x1 - x0) / length, 0.0)
        mesh.quad(*(mesh.v(p, normal) for p in (
            (x0, y0, -HT), (x1, y1, -HT), (x1, y1, -HT - FLOOR), (x0, y0, -HT - FLOOR))))
    fill_on_back(body("glass_back"), hole, 0.02)
    # What comes up through the floor has sides, now that they can be seen.
    for centre, radius in HOLES:
        lathe(body("fan_wall" if centre == FAN else "cam_wall"), centre, [(radius + 0.04, FLOOR), (radius, 0.0)],
              seg=RING if radius > 3 else 40)


def block(mat, points, lift, height):
    """A flat part that stands up from what is under it: its top, and its sides."""
    corners = flat(points)
    fill_on_back(body(mat), corners, lift + height)
    mesh, count = body(mat), len(corners)
    cx, cy = (sum(p[i] for p in corners) / count for i in (0, 1))
    for (x0, y0), (x1, y1) in zip(corners, corners[1:] + corners[:1]):
        length = math.hypot(x1 - x0, y1 - y0)
        normal = ((y1 - y0) / length, (x0 - x1) / length, 0.0)
        if normal[0] * (x0 + x1 - 2 * cx) + normal[1] * (y0 + y1 - 2 * cy) < 0:
            normal = (-normal[0], -normal[1], 0.0)
        mesh.quad(*(mesh.v(p, normal) for p in (
            (x0, y0, -HT - lift), (x1, y1, -HT - lift), (x1, y1, -HT - lift - height), (x0, y0, -HT - lift - height))))


def turned_disc(mat, centre, profile, seg):
    """A lathe on the back whose material is told how far each point is from the middle, across and
    up, for the sheen that turned metal has. `profile` goes inwards, and may end at 0."""
    mesh = body(mat)
    for (r0, h0), (r1, h1) in zip(profile, profile[1:]):
        length = math.hypot(r0 - r1, h1 - h0)
        out, back = (h1 - h0) / length, (r0 - r1) / length
        rows = []
        for k in range(seg + 1):
            c, s = math.cos(2 * math.pi * k / seg), math.sin(2 * math.pi * k / seg)
            # At the very middle it still has a direction, or the sheen would have none there.
            rows.append([mesh.v((centre[0] + r * c, centre[1] + r * s, -HT - h), (out * c, out * s, -back), (max(r, 0.05) * c, max(r, 0.05) * s))
                         for r, h in ((r0, h0), (r1, h1))])
        for (a, b), (c, d) in zip(rows, rows[1:]):
            mesh.quad(a, c, d, b)


def build_screw(x, y, lift=-0.44, of=""):
    """A turned head in its seat, with a six-pointed socket."""
    centre = (bx(x), by(y))
    lathe(body("seam" + of), centre, [(1.5, lift), (1.38, lift)], seg=24)
    turned_disc("screw" + of, centre, [(1.4, lift), (1.24, lift + 0.12), (0.0, lift + 0.12)], 24)
    star = [(0.52 + 0.13 * math.cos(6 * a), a) for a in (2 * math.pi * k / 36 for k in range(36))]
    fill_on_back(body("socket" + of), [(centre[0] + r * math.sin(a), centre[1] + r * math.cos(a)) for r, a in star], lift + 0.14)


def build_shroud(points, of=""):
    """The metal over the fan's duct, and the three tabs that hold the fan's housing to it."""
    sheet("shroud" + of, points, -0.50, 0.14, of)
    if of:
        return
    for angle in (30, 150, 270):
        c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
        corners = [(6.2, -1.15), (6.66, -0.68), (7.35, -0.68), (7.35, 0.68), (6.66, 0.68), (6.2, 1.15)]
        fill_on_back(body("fan_tab"), [(FAN[0] + r * c - w * s, FAN[1] + r * s + w * c) for r, w in corners], -0.40)


def build_clear():
    """Moonlight and Dusk: the antenna coil with the chip in it, the cooling band, the battery."""
    sheet("cloth", rectangle(3.0, 3.0, 73.4, 161.0), FLOOR)

    # The two cameras' brackets.
    sheet("plate", rectangle(6.6, 3.8, 20.7, 18.3), -0.52, 0.12)
    sheet("plate", rectangle(4.75, 18.3, 22.3, SHROUD_TOP), -0.52, 0.12)

    # Round each main camera, a turned rim that lies on the glass.
    for centre in (CAM1, CAM2):
        turned_disc("cam_collar", centre, [(6.72, 0.02), (6.62, 0.05), (5.98, 0.05), (5.90, 0.0)], RING)

    # The coil. The shader draws its turns, from where the board and its own outer edge are.
    coil = rounded([(24.3, 5.5), (70.0, 5.5), (70.0, 31.6), (66.4, 34.25), (46.0, 34.25), (42.8, 32.05), (24.3, 32.05)], 5.2, 7)
    sheet("coil", coil, -0.50, 0.14)

    # What the flash and the small camera stand in.
    for centre, radius in ((FLASH, FLASH_R), (CAM3, CAM3_R)):
        lathe(body("plate"), centre, [(4.05, -0.44), (2.75, -0.44)], seg=40)
        lathe(body("small_ring"), centre, [(2.75, -0.42), (radius, -0.42)], seg=40)

    # The board, let into the coil, with the lines and the parts on it.
    board = rounded(rectangle(35.9, 10.85, 65.3, 27.7), 1.0, 3)
    sheet("board", board, -0.44, 0.22)
    trace, low = body("trace"), -0.41
    for y0, y1 in ((17.75, 18.9), (18.72, 19.9), (19.7, 20.9), (20.6, 21.85)):
        stroke(trace, flat([(40.0, y0), (42.5 - 0.3 * (y0 - 17.75), y0), (43.8, y1), (46.6, y1)]), 0.15, low)
    stroke(trace, flat([(38.3, 21.75), (42.3, 21.75), (43.7, 22.9), (46.6, 22.9)]), 0.15, low)
    stroke(trace, flat([(41.3, 24.6), (43.2, 23.9), (46.6, 23.9)]), 0.15, low)
    for y0 in (18.05, 18.98, 19.9, 20.83, 21.75):
        stroke(trace, flat([(36.1, y0), (37.4, y0)]), 0.15, low)
    stroke(trace, flat([(36.1, 24.6), (37.0, 24.6)]), 0.15, low)
    for y0, y1 in ((16.0, 15.7), (17.1, 16.6), (18.2, 17.55), (19.2, 18.45)):
        stroke(trace, flat([(60.7, y0), (61.6, y0), (62.4, y1), (63.6, y1)]), 0.15, low)
    stroke(trace, flat([(60.7, 20.3), (63.3, 20.3), (63.3, 21.6), (60.7, 21.6)]), 0.15, low)
    stroke(trace, flat([(60.7, 22.7), (62.4, 22.7), (62.4, 23.4), (63.1, 24.2), (63.9, 24.2), (63.9, 25.4)]), 0.15, low)
    for x in (38.2, 39.25, 40.3, 41.35, 42.4):
        stroke(trace, [(bx(x) + 0.27 * math.cos(2 * math.pi * k / 12), by(14.35) + 0.27 * math.sin(2 * math.pi * k / 12)) for k in range(12)],
               0.08, low, closed=True)

    def component(x, y, length, width, across):
        """A part on the board, and the contact at each of its ends."""
        half, thick = length / 2, width / 2
        end = min(0.3, length * 0.3)
        for mat, a, b, size, height in (("component", -half + end, half - end, thick, 0.13),
                                        ("contact", -half, -half + end, thick, 0.15), ("contact", half - end, half, thick, 0.15)):
            corners = [(a, -size), (b, -size), (b, size), (a, size)]
            block(mat, [(x + u, y + v) if across else (x + v, y + u) for u, v in corners], -0.44, height)

    for k in range(5):
        component(38.3 + 1.04 * k, 12.95, 0.95, 0.42, False)
        component(38.1 + 1.04 * k, 15.6, 0.95, 0.42, False)
        component(37.85, 18.05 + 0.925 * k, 1.05, 0.44, True)
        for y in (24.05, 25.25):
            component(37.55 + 0.68 * k, y, 0.62, 0.36, False)
    for k in range(4):
        component(39.65, 17.75 + 0.95 * k, 1.05, 0.44, True)
    for k in range(6):
        component(63.95, 14.8 + 0.9 * k, 0.85, 0.42, True)
    for x, y, length in ((44.7, 12.25, 0.9), (44.7, 13.05, 0.9), (63.2, 12.6, 0.8), (64.0, 22.6, 0.6), (63.1, 26.1, 0.6), (64.0, 25.75, 0.6)):
        component(x, y, length, 0.44, True)

    # The chip stands on it, on a row of contacts to each side.
    for k in range(11):
        for y in (12.55, 25.95):
            on_back(trace, flat(rectangle(48.0 + k - 0.3, y - 0.2, 48.0 + k + 0.3, y + 0.2)), low)
    for k in range(9):
        for x in (46.3, 61.0):
            if x < 50 and k < 2:
                continue                 # the screw is there
            on_back(body("badge"), flat(rectangle(x - 0.25, 15.9 + k - 0.2, x + 0.25, 15.9 + k + 0.2)), -0.405)
    block("chip", rounded(rectangle(46.5, 12.75, 60.8, 25.75), 0.4, 2), -0.44, 0.17)
    stroke(body("small_ring"), flat([(46.9, 12.86), (60.4, 12.86)]), 0.12, -0.26)

    # The X on the chip, which lights: two bent pieces, one the other turned half round.
    centre, piece = (bx(53.7), by(19.17)), [
        (-5.4, 3.32), (-1.1, 3.32), (0.38, 1.6), (-0.3, 1.0), (-1.6, 2.36), (-3.2, 2.36), (0.0, -0.85), (-5.2, -4.75), (-1.65, -0.72)]
    for way in (1, -1):
        fill_on_back(body("led_logo_clear"), mirrored(centre, [(way * x, way * y) for x, y in piece]), -0.24)
    glow(centre, "glow_logo_clear")

    # The band over the fan's duct, and what is written on it.
    build_shroud([(3.0, SHROUD_TOP), (66.4, SHROUD_TOP), (69.6, 32.5), (73.4, 32.5), (73.4, 57.7), (3.0, 57.7)])
    etch = body("etch")
    dotted(body("dots"), "COOLING", 28.55, 48.5, 0.22, 0.15, -0.46)
    dotted(body("dots"), "SYSTEM", 30.17, 48.04, 0.22, 0.15, -0.46)
    build_plate(etch, -0.42)

    # The battery: its two halves outlined, and the brand up its side.
    lift = FLOOR + 0.04
    for line in (
        [(7.95, 59.35), (7.95, 134.6), (12.8, 139.8), (37.95, 139.8), (37.95, 123.2)],
        [(11.1, 61.65), (13.3, 59.45), (37.95, 59.45), (37.95, 75.0)],
        [(68.4, 59.45), (39.15, 59.45), (39.15, 73.5)],
        [(39.15, 122.0), (39.15, 139.8), (65.8, 139.8)],
        [(8.0, 136.4), (8.0, 139.8), (11.3, 139.8)],
        [(68.4, 102.0), (68.4, 137.2)],
        [(68.4, 138.1), (68.4, 139.8), (66.7, 139.8)],
    ):
        stroke(etch, flat(line), 0.26, lift)
    stroke(etch, flat([(37.95, 77.85), (39.15, 76.6), (39.15, 118.95), (37.95, 120.2)]), 0.26, lift, closed=True)
    for piece in (
        [(9.2, 59.35), (11.4, 59.35), (9.2, 61.6)],
        [(37.82, 74.2), (39.28, 72.95), (39.28, 74.55), (37.82, 75.8)],
        [(37.82, 122.1), (39.28, 120.85), (39.28, 122.5), (37.82, 123.75)],
        [(67.2, 94.8), (68.53, 96.2), (68.53, 102.0), (67.2, 100.6)],
    ):
        on_back(etch, flat(piece), lift)
    for y, strokes in BRAND:
        for line in strokes:
            stroke(body("brand"), [(bx(68.4 - up), by(y - along)) for along, up in line], 0.38, lift)

    # The cover over the speaker, and the badge on it.
    stroke(body("seam"), flat([(3.0, 142.26), (73.4, 142.26)]), 0.16, lift)
    build_logo((bx(13.7), by(152.2)), "led_logo_clear", lift, "glow_logo_clear")
    for x, y in ((4.63, 6.0), (31.8, 6.3), (43.4, 4.2), (71.1, 6.0), (23.8, 20.0), (45.0, 16.6), (33.7, 33.4), (71.6, 30.7),
                 (3.9, 32.7), (4.1, 52.8), (20.9, 51.3), (68.8, 50.9), (32.6, 144.7), (51.7, 144.7), (71.6, 144.9),
                 (31.4, 158.3), (44.9, 158.3), (71.7, 159.2), (4.4, 146.2), (4.4, 159.0)):
        build_screw(x, y, -0.38 if (x, y) in ((31.8, 6.3), (23.8, 20.0), (45.0, 16.6), (33.7, 33.4)) else -0.44)


def build_saga():
    """Golden Saga: black over the cameras, the silver band with its name on it, and carbon fibre."""
    sheet("panel", rectangle(3.0, 3.0, 73.4, SHROUD_TOP + 3.0), FLOOR + 0.02)
    sheet("carbon", rectangle(3.0, 55.0, 73.4, 161.0), FLOOR)
    build_shroud([(3.0, SHROUD_TOP), (73.4, SHROUD_TOP), (73.4, 56.4), (24.6, 56.4), (22.9, 58.1), (3.0, 58.1)], "_saga")
    lettering(body("gilt"), "GOLDEN SAGA", 36.0, 53.9, 2.0, 1.75, 0.55, 0.36, -0.44)
    build_screw(20.9, 51.3, of="_saga")
    build_screw(68.5, 52.4, of="_saga")
    build_screw(4.1, 52.8, of="_saga")
    build_logo((bx(38.07), by(140.0)), "led_logo_saga", -0.52, "glow_logo_saga")


# ---- The front and the sides -------------------------------------------------------------------

def build_front(contour):
    glass = body("screen")
    pts = [(x - nx * LIP_FRONT, y - ny * LIP_FRONT, HT) for (x, y), (nx, ny) in contour]
    fan_fill(glass, [(0.0, 0.0, HT)] + pts + [pts[0]], (0, 0, 1))
    # The lit area, inset by the black border and a touch more at the bottom.
    x1, y1, y0, r = HW - 1.9, HH - 1.9, -HH + 2.1, 2.9
    pts, uvs = [], []
    for cx, cy, start in ((x1 - r, y1 - r, 0), (-(x1 - r), y1 - r, 90), (-(x1 - r), y0 + r, 180), (x1 - r, y0 + r, 270)):
        for k in range(ARC + 1):
            a = math.radians(start + 90 * k / ARC)
            px, py = cx + r * math.cos(a), cy + r * math.sin(a)
            pts.append((px, py, HT + 0.03))
            uvs.append(((px + x1) / (2 * x1), (py - y0) / (y1 - y0)))
    fan_fill(body("display"), pts, (0, 0, 1), uvs)


def build_sides():
    """Everything on the four sides. What goes into the frame is a pocket, so that it has depth to
    look into, and what stands out of it stands in a pocket of its own, as a button does."""
    span = T - 2 * CHAMFER - 0.1

    def mark(side, along, width):
        """An antenna break: a band of plastic across the frame."""
        place = placer(side, along, 0.0)
        fan_fill(body("antenna"), [place(a, b, 0.02) for a, b in box(width, span)], SIDES[side][3])

    def drilled(side, along, across, width):
        """A hole that narrows as it goes in: a microphone's, or one of a speaker's row."""
        pocket(side, along, across,
               [(pill(width, width, 16), 0.0), (pill(width * 0.6, width * 0.6, 16), -width * 0.75)],
               ["vent"], "vent")

    # Right: what your fingers find. A shoulder trigger at each end: a pad that fills its opening but
    # for a hair of a seam. Its face comes up level with the frame and no further, and its edge rolls
    # down into the seam. Along the middle a frosted slit is let into it, which is where its light shows.
    # What that throws on the pad and the frame is a skin over both, which the shader shapes: its uv
    # is how far a point is from the slit's middle, along and across, in millimetres.
    long, wide = 15.48, 5.18
    roll, crown, level = 1.85, 0.32, -0.01
    foot = level - crown
    slit, slot = pill(7.4, 1.24, 48), pill(7.5, 1.34, 48)
    top = pill(long - 2 * roll, wide - 2 * roll, 48)
    for y in (14.0, H - 14.0):
        pocket("right", by(y), 0.0,
               [(pill(15.8, 5.5, 48), 0.0), (pill(15.7, 5.4, 48), -0.09), (pill(15.7, 5.4, 48), -0.6)],
               ["frame_polish", "vent"], "vent")
        stack("right", by(y), 0.0, [(pill(long, wide, 48), -0.6), (pill(long, wide, 48), foot)], ["trigger_pad"], None)
        cushion("trigger_pad", "right", by(y), long, wide, foot, roll, crown)
        place, out = placer("right", by(y), 0.0), SIDES["right"][3]
        # Point to point: the slit comes so close to this ring that washer would cut across its ends.
        flat = body("trigger_pad")
        inner, outer = ([flat.v(place(a, b, level), out) for a, b in shape] for shape in (slot, top))
        for k in range(48):
            flat.quad(inner[k], inner[(k + 1) % 48], outer[(k + 1) % 48], outer[k])
        stack("right", by(y), 0.0, [(slot, level), (slit, level - 0.07)], ["trigger_edge"], None)
        cushion("trigger", "right", by(y), 7.4, 1.24, level - 0.07, 0.45, 0.06)
        fan_fill(body("trigger"), [place(a, b, level - 0.01) for a, b in pill(6.5, 0.34, 48)], out)
        skin = body("glow_trigger")
        cushion("glow_trigger", "right", by(y), long, wide, foot, roll, crown, lift=LIFT)
        inner, outer = ([skin.v(place(a, b, LIFT), out, (a, b)) for a, b in shape] for shape in
                        (pill(15.8, 5.5, 48), pill(16.4, 7.9, 48)))
        for k in range(48):
            skin.quad(inner[k], inner[(k + 1) % 48], outer[(k + 1) % 48], outer[k])
        inner, outer = ([skin.v(place(a, b, level + LIFT), out, (a, b)) for a, b in shape] for shape in (slot, top))
        for k in range(48):
            skin.quad(inner[k], inner[(k + 1) % 48], outer[(k + 1) % 48], outer[k])
    # Where the fan's air goes in and out, on both sides: an opening right through to the duct, with
    # a bar along its middle that three pairs of bridges hold, set back from the frame's face.
    corner = 0.3
    for side in ("right", "left"):
        opening = pill(15.4, 3.9, 32)
        pocket(side, DUCT_Y, 0.0, [(pill(15.8, 4.3, 32), 0.0), (pill(15.5, 4.0, 32), -0.15), (opening, -WALL)],
               ["frame_polish", "duct"], None)
        washer(body("duct"), bar(2 * DUCT_HALF, 2 * DUCT_DEEP), opening,
               lambda a, b, place=placer(side, DUCT_Y, 0.0): place(a, b, -WALL), tuple(-c for c in SIDES[side][3]))
        stack(side, DUCT_Y, 0.0, [(pill(13.1, 1.5, 32), -WALL), (pill(13.1, 1.5, 32), -0.1), (pill(12.9, 1.3, 32), 0.0)],
              ["duct", "frame_polish"], "frame")
        fan_fill(body("duct"), [placer(side, DUCT_Y, 0.0)(a, b, -WALL) for a, b in pill(13.1, 1.5, 32)],
                 tuple(-c for c in SIDES[side][3]))
        for a in (-4.87, 0.0, 4.87):
            for way in (-1, 1):
                stack(side, DUCT_Y + a, way * 1.35, [(box(0.6, 1.24), -WALL), (box(0.6, 1.24), -0.4)],
                      ["duct"], "frame", sharp=True)
                # What rounds the corners of the openings either side of it.
                for da in (-1, 1):
                    for edge in (0.74, 1.955):
                        lean = corner if edge < 1 else -corner
                        fillet = [(da * 0.29, way * edge), (da * (0.3 + corner), way * edge), (da * 0.29, way * (edge + lean))]
                        middle = [sum(p[i] for p in fillet) / 3 for i in range(2)]
                        fillet.sort(key=lambda p: math.atan2(p[1] - middle[1], p[0] - middle[0]))
                        stack(side, DUCT_Y + a, 0.0, [(fillet, -WALL), (fillet, -0.4)], ["duct"], "frame", sharp=True)
    # Volume.
    pocket("right", by(65.05), 0.0, [(pill(20.3, 3.0, 32), 0.0), (pill(20.24, 2.94, 32), -0.35)], ["vent"], "vent")
    stack("right", by(65.05), 0.0,
          [(pill(19.9, 2.6, 32), -0.35), (pill(19.84, 2.54, 32), 0.4), (pill(19.5, 2.2, 32), 0.6)],
          ["frame", "frame_polish"], "frame")
    # Power: round, its face turned on a lathe, with a dish in the middle for a fingertip.
    pocket("right", by(84.4), 0.0, [(pill(5.84, 5.84, 32), 0.0), (pill(5.78, 5.78, 32), -0.35)], ["vent"], "vent")
    stack("right", by(84.4), 0.0,
          [(pill(5.5, 5.5, 48), -0.35), (pill(5.46, 5.46, 48), 0.34), (pill(5.3, 5.3, 48), 0.46), (pill(5.0, 5.0, 48), 0.52)],
          ["power", "power_polish", "power_polish"], None)
    spun("power_turned", "right", by(84.4), [(2.5, 0.52, 0.0), (1.16, 0.52, 0.0)])
    spun("power_polish", "right", by(84.4), [(1.16, 0.52, -0.3), (1.08, 0.46, -0.6)])
    dish = [1.08 * (1 - k / 7) for k in range(7)] + [0.001]
    spun("power", "right", by(84.4), [(r, 0.18 + 0.28 * (r / 1.08) ** 2, -math.sin(math.atan(0.56 * r / 1.08 ** 2))) for r in dish])
    # The Magic Key: a slot, and the red key that slides in it, which is a node of its own. Ribs
    # slant across the key from edge to edge, with darker grooves between them.
    pocket("right", KEY_SLOT, 0.0,
           [(pill(10.2, 3.0, 32), 0.0), (pill(10.04, 2.84, 32), -0.1), (pill(10.0, 2.8, 32), -0.7)],
           ["frame_polish", "vent"], "frame")
    rest = NODES["magic_key"][1]
    long, wide = 8.55, 2.5
    stack("right", rest, 0.0,
          [(pill(long, wide, 32), -0.7), (pill(long, wide, 32), 0.12), (pill(long - 0.16, wide - 0.16, 32), 0.2)],
          ["slider", "slider"], "slider_low", node="magic_key")
    for k in range(-2, 3):
        stack("right", rest, 0.0,
              [(rib(long - 0.04 - 2 * cut, wide - 0.04 - 2 * cut, k * 1.86, half, math.radians(54)), height)
               for cut, half, height in ((0.0, 0.52, 0.12), (0.03, 0.46, 0.38), (0.12, 0.36, 0.5), (0.24, 0.2, 0.55))],
              ["slider"] * 3, "slider", node="magic_key", sharp=True)
    drilled("right", by(131.0), 0.0, 0.8)
    for side, marks in (("right", (27.0, 112.0)), ("left", (19.0, 53.5))):
        for y in marks:
            mark(side, by(y), 1.1)

    # Bottom, from the side the buttons are on: the speaker's six holes, the charging port with
    # its tongue between two antenna breaks, a microphone, and the SIM tray with its pinhole.
    for k in range(6):
        drilled("bottom", 30.05 - k * 2.4, 0.0, 1.9)
    pocket("bottom", 0.0, 0.0,
           [(pill(9.8, 3.5, 32), 0.0), (pill(9.3, 3.0, 32), -0.25), (pill(9.1, 2.8, 32), -2.0)],
           ["frame_polish", "port"], "port")
    stack("bottom", 0.0, 0.0, [(bar(6.9, 0.8), -2.0), (bar(6.8, 0.7), -0.55)], ["cam_barrel"], "cam_barrel", sharp=True)
    drilled("bottom", -12.9, 0.0, 1.2)
    tray, pin = -22.55, -6.0
    pocket("bottom", tray, 0.0, [(pill(15.8, 3.5, 32), 0.0), (pill(15.76, 3.46, 32), -0.25)], ["vent"], "vent")
    stack("bottom", tray, 0.0, [(pill(15.44, 3.14, 32), -0.25), (pill(15.4, 3.1, 32), -0.03)], ["frame"], "frame",
          hole=(pin, 0.0, pill(1.3, 1.3, 16)))
    stack("bottom", tray + pin, 0.0,
          [(pill(1.3, 1.3, 16), -0.03), (pill(0.7, 0.7, 16), -0.33), (pill(0.6, 0.6, 16), -0.9)],
          ["frame_polish", "port"], "port")
    for x in (-10.55, 10.55):
        mark("bottom", x, 1.7)

    # Top, from the same side: the headphone socket, the infrared window, the speaker's six holes,
    # and a microphone out by the corner, nearer the screen.
    pocket("top", 15.5, 0.0,
           [(pill(4.7, 4.7, 32), 0.0), (pill(4.5, 4.5, 32), -0.1), (pill(4.4, 4.4, 32), -0.9),
            (pill(3.6, 3.6, 32), -0.9), (pill(3.5, 3.5, 32), -3.2)],
           ["frame_polish", "port", "cam_barrel", "port"], "port")
    pocket("top", 9.35, 0.0, [(pill(2.6, 2.6, 24), 0.0), (pill(2.4, 2.4, 24), -0.1)], ["frame_polish"], "window")
    for k in range(6):
        drilled("top", -6.7 - k * 2.43, 0.0, 1.9)
    drilled("top", -30.65, 1.7, 1.3)
    for x in (-28.25, 28.25):
        mark("top", x, 1.7)


def build_walls():
    """The four flat sides of the frame, each opened wherever a pocket was let into it.

    A side is a row of cells with one opening to a cell, inside a border. The border takes up the
    difference between where the cells meet and where the frame's own vertices are, so that no
    edge anywhere ends part of the way along another.
    """
    reach, border = HT - CHAMFER, 0.35
    inner = reach - border
    for side, (origin, u, v, n) in SIDES.items():
        mesh = body("frame")

        def at(a, b):
            return mesh.v(tuple(origin[k] + u[k] * a + v[k] * b for k in range(3)), n)

        def zip_up(upper, lower):
            """Triangles between two rows of (along, vertex) that run the same way."""
            i = j = 0
            while i < len(upper) - 1 or j < len(lower) - 1:
                if j == len(lower) - 1 or (i < len(upper) - 1 and upper[i + 1][0] <= lower[j + 1][0]):
                    mesh.tri(upper[i][1], lower[j][1], upper[i + 1][1])
                    i += 1
                else:
                    mesh.tri(upper[i][1], lower[j][1], lower[j + 1][1])
                    j += 1

        cuts = Y_CUTS if side in ("right", "left") else X_CUTS
        holes = sorted(OPENINGS[side], key=lambda hole: hole[0])
        low, high = cuts[0] + border, cuts[-1] - border
        edges = [low]
        for (a0, _, shape0), (a1, _, shape1) in zip(holes, holes[1:]):
            end, start = a0 + max(p[0] for p in shape0), a1 + min(p[0] for p in shape1)
            assert start - end > 0.2, "openings too close on the %s side" % side
            edges.append((end + start) / 2)
        edges.append(high)
        for k in range(len(edges) - 1):
            x0, x1 = edges[k], edges[k + 1]
            corners = [at(x0, -inner), at(x1, -inner), at(x1, inner), at(x0, inner)]
            if not holes:
                mesh.quad(*corners)
                continue
            along, across, shape = holes[k]
            assert all(x0 + 0.1 < along + a < x1 - 0.1 and abs(across + b) < inner - 0.1 for a, b in shape), side
            collar(mesh, [at(along + a, across + b) for a, b in shape], corners)
        zip_up([(c, at(c, reach)) for c in cuts], [(e, at(e, inner)) for e in edges])
        zip_up([(e, at(e, -inner)) for e in edges], [(c, at(c, -reach)) for c in cuts])
        for end, step in ((cuts[0], low), (cuts[-1], high)):
            mesh.quad(at(end, -reach), at(step, -inner), at(step, inner), at(end, reach))


def build():
    contour = outline()
    build_frame(contour)
    build_back_glass()
    build_camera(CAM1)
    build_camera(CAM2)
    build_small_camera(CAM3)
    build_flash(FLASH)
    build_fan()
    build_emblem()
    build_logo()
    build_print()
    build_window(contour)
    build_clear()
    build_saga()
    build_front(contour)
    build_sides()
    build_walls()


# ---- Writing the file --------------------------------------------------------------------------

# Where each part that moves on its own sits, and how far the ones that slide go: the app moves
# them that far, in millimetres, as what they show goes from off to on.
NODES = {"body": (0.0, 0.0, 0.0), "fan_rotor": (FAN[0], FAN[1], -HT), "magic_key": (HW, KEY_SLOT - KEY_TRAVEL / 2, 0.0)}
SLIDES = {"magic_key": (0.0, KEY_TRAVEL, 0.0)}


def write_glb(path):
    blob = bytearray()
    views, accessors, meshes = [], [], {}
    names = list(MATERIALS)

    def view(data, target):
        while len(blob) % 4:
            blob.append(0)
        views.append({"buffer": 0, "byteOffset": len(blob), "byteLength": len(data), "target": target})
        blob.extend(data)
        return len(views) - 1

    def accessor(view_index, component, count, kind, bounds=None):
        entry = {"bufferView": view_index, "componentType": component, "count": count, "type": kind}
        if bounds:
            entry["min"], entry["max"] = bounds
        accessors.append(entry)
        return len(accessors) - 1

    # Solid parts first, then the blended ones in the order they have to be drawn.
    order = sorted(PARTS, key=lambda key: (MATERIALS[key[1]]["blend"], names.index(key[1])))
    for node, mat in order:
        mesh = PARTS[(node, mat)]
        if not mesh.i:
            continue
        count = len(mesh.p)
        flat = [c for p in mesh.p for c in p]
        lows = [min(p[k] for p in mesh.p) for k in range(3)]
        highs = [max(p[k] for p in mesh.p) for k in range(3)]
        pos = accessor(view(struct.pack("<%df" % len(flat), *flat), 34962), 5126, count, "VEC3", (lows, highs))
        flat = [c for n in mesh.n for c in n]
        nrm = accessor(view(struct.pack("<%df" % len(flat), *flat), 34962), 5126, count, "VEC3")
        flat = [c for t in mesh.t for c in t]
        tex = accessor(view(struct.pack("<%df" % len(flat), *flat), 34962), 5126, count, "VEC2")
        wide = count > 65535
        idx = accessor(view(struct.pack("<%d%s" % (len(mesh.i), "I" if wide else "H"), *mesh.i), 34963),
                       5125 if wide else 5123, len(mesh.i), "SCALAR")
        meshes.setdefault(node, []).append({
            "attributes": {"POSITION": pos, "NORMAL": nrm, "TEXCOORD_0": tex},
            "indices": idx, "material": names.index(mat),
        })

    node_names = [name for name in NODES if name in meshes]
    def finish(look):
        """A finish as the app reads it: colours by material, and places in the model's own terms."""
        paint = {}
        for name, (base, metal, rough, *kind) in look["paint"].items():
            paint[name] = {"base": list(base) + [MATERIALS[name]["base"][3]], "metal": metal, "rough": rough,
                           "kind": kind[0] if kind else MATERIALS[name]["kind"]}
        focus = {name: [bx(at[0]), by(at[1])] if at else None for name, at in look.get("focus", {}).items()}
        return {"id": look["id"], "show": look["show"], "paint": paint, "focus": focus}

    gltf = {
        "extras": {"finishes": [finish(look) for look in FINISHES], "holes": [[x, y, r] for (x, y), r in HOLES]},
        "asset": {"version": "2.0", "generator": "Redmagic Tools make_phone_model.py"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"name": "rm10pro", "scale": [0.001, 0.001, 0.001], "children": list(range(1, len(node_names) + 1))}] + [
            dict({"name": name, "mesh": k, "translation": list(NODES[name])},
                 **({"extras": {"slide": list(SLIDES[name])}} if name in SLIDES else {}))
            for k, name in enumerate(node_names)],
        "meshes": [{"name": name, "primitives": meshes[name]} for name in node_names],
        "materials": [{
            "name": name,
            "pbrMetallicRoughness": {"baseColorFactor": list(m["base"]), "metallicFactor": m["metal"], "roughnessFactor": m["rough"]},
            "alphaMode": "BLEND" if m["blend"] else "OPAQUE",
            "doubleSided": True,
            "extras": dict({"kind": m["kind"]}, **({"only": m["only"]} if m["only"] else {})),
        } for name, m in MATERIALS.items()],
        "accessors": accessors,
        "bufferViews": views,
        "buffers": [{"byteLength": len(blob)}],
    }
    while len(blob) % 4:
        blob.append(0)
    gltf["buffers"][0]["byteLength"] = len(blob)
    text = json.dumps(gltf, separators=(",", ":")).encode("utf-8")
    text += b" " * (-len(text) % 4)
    with open(path, "wb") as out:
        out.write(struct.pack("<4sII", b"glTF", 2, 12 + 8 + len(text) + 8 + len(blob)))
        out.write(struct.pack("<I4s", len(text), b"JSON"))
        out.write(text)
        out.write(struct.pack("<I4s", len(blob), b"BIN\0"))
        out.write(blob)
    vertices = sum(len(m.p) for m in PARTS.values())
    triangles = sum(len(m.i) for m in PARTS.values()) // 3
    print("%s: %d parts, %d vertices, %d triangles, %d bytes" % (
        path, len([m for m in PARTS.values() if m.i]), vertices, triangles, 28 + len(text) + len(blob)))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    build()
    write_glb(sys.argv[1])
