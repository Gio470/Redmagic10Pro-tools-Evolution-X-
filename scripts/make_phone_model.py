"""Builds the 3D model of the phone that the app draws: a RedMagic 10 Pro in the Lightspeed finish.

Usage: python make_phone_model.py <output.glb>

Every part is geometry made by the code below, from measurements of the phone. Nothing is scanned,
traced or imported, and there are no textures: detail is polygons, and what lights up, spins or
slides is a material or node the app's renderer drives. The same code always gives the same file.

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
KEY_TRAVEL = 3.5

# The back glass is cut into a grid so that each opening has a cell to itself.
X_CUTS = [-(HW - R), 4.0, 12.7, 16.5, 32.3, HW - R]
Y_CUTS = [-(HH - R), 31.0, 46.9, 62.9, HH - R]

# ---- Materials ---------------------------------------------------------------------------------
# base colour is linear RGB + alpha. `kind` tells the app's shader what the material does.

MATERIALS = {}


def material(name, base, metal=0.0, rough=0.5, kind="plain", blend=False):
    MATERIALS[name] = {"base": base, "metal": metal, "rough": rough, "kind": kind, "blend": blend}


material("back", (0.93, 0.93, 0.94, 1), 0.0, 0.5)
material("frame", (0.80, 0.81, 0.83, 1), 1.0, 0.34)
material("frame_polish", (0.86, 0.87, 0.89, 1), 1.0, 0.10)
material("antenna", (0.50, 0.50, 0.52, 1), 0.0, 0.6)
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
material("led_fan", (0.62, 0.62, 0.64, 1), 0.0, 0.45, kind="led_fan")
material("led_logo", (0.70, 0.71, 0.73, 1), 1.0, 0.30, kind="led_logo")
material("print", (0.56, 0.56, 0.58, 1), 0.0, 0.6)
material("screen", (0.004, 0.004, 0.005, 1), 0.0, 0.05)
material("display", (0.0, 0.0, 0.0, 1), 0.0, 0.05, kind="display")
material("trigger", (0.93, 0.94, 0.96, 1), 1.0, 0.2, kind="led_trigger")
material("vent", (0.008, 0.008, 0.008, 1), 0.0, 0.9)
material("slider", (0.78, 0.02, 0.025, 1), 0.2, 0.35)
material("port", (0.02, 0.02, 0.02, 1), 0.0, 0.6)
material("window", (0.02, 0.004, 0.006, 1), 0.0, 0.07)
# Drawn blended, after everything solid. Invisible in an ordinary viewer except the glass.
material("fan_blur", (0.2, 0.2, 0.22, 0), 0.0, 0.4, kind="fan_blur", blend=True)
material("glow_fan", (1, 1, 1, 0), 0.0, 1.0, kind="glow_fan", blend=True)
material("glow_logo", (1, 1, 1, 0), 0.0, 1.0, kind="glow_logo", blend=True)
material("glow_trigger", (1, 1, 1, 0), 0.0, 1.0, kind="glow_trigger", blend=True)
material("glass", (1, 1, 1, 0.06), 0.0, 0.03, kind="glass", blend=True)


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


def scoop(rim, length, width):
    """The floor of a scoop, as one point for each point of its rim, which is a pill's outline: a
    `length` by `width` strip. The pill's rounded ends come down to the strip's ends and its long
    sides to the strip's, so that the scoop is two slopes with a rounded one closing each end."""
    reach = max(b for a, b in rim if abs(a) > 1e-9)
    return [(0.0 if abs(a) < 1e-9 else math.copysign(length / 2, a), width / 2 * max(-1.0, min(1.0, b / reach)))
            for a, b in rim]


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
    last. A button's steps go up and a pocket's go down. `sharp` keeps an outline's corners. `hole`
    is an opening to leave in the cap: (along, across, outline), measured from the stack's middle."""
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
    lathe(body("frame_polish"), centre, [(CAM_R, 0.0), (6.0, 0.0)])
    lathe(body("cam_ring"), centre, [(6.0, 0.0), (5.55, -0.08), (5.5, -0.17), (5.05, -0.25), (5.0, -0.34), (4.5, -0.42)])
    lathe(body("cam_dark"), centre, [(4.5, -0.42), (4.3, -1.6), (3.3, -1.6)])
    lathe(body("cam_barrel"), centre, [(3.3, -1.6), (3.2, -1.1), (2.3, -1.1), (2.1, -1.5)])
    dome(body("lens"), centre, 2.1, -1.5, -1.15)
    lathe(body("glass"), centre, [(6.0, 0.0), (0.0, 0.0)])


def build_small_camera(centre):
    lathe(body("frame_polish"), centre, [(CAM3_R, 0.0), (1.95, 0.0)], seg=40)
    lathe(body("cam_dark"), centre, [(1.95, 0.0), (1.25, -0.6), (1.0, -0.6)], seg=40)
    dome(body("lens"), centre, 1.0, -0.6, -0.42, rings=4, seg=28)
    lathe(body("glass"), centre, [(1.95, 0.0), (0.0, 0.0)], seg=40)


def build_flash(centre):
    lathe(body("frame_polish"), centre, [(FLASH_R, 0.0), (2.05, 0.0)], seg=40)
    lathe(body("flash"), centre, [(2.05, 0.0), (1.9, -0.25), (0.0, -0.25)], seg=40)
    lathe(body("flash_led"), centre, [(0.75, -0.22), (0.0, -0.22)], seg=24)
    lathe(body("glass"), centre, [(2.05, 0.0), (0.0, 0.0)], seg=40)


def build_fan():
    """The fan's window: bezel, the light ring with its two struts, the well, and glass over it.
    What turns is the `fan_rotor` node, which sits in the well."""
    lathe(body("frame_polish"), FAN, [(FAN_R, 0.0), (6.2, 0.0)])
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

    # What the rotor fades into at speed, and the light the ring throws on the glass round it.
    lathe(body("fan_blur"), FAN, [(4.05, -0.9), (1.4, -0.9)], uv=True)
    lathe(body("glow_fan"), FAN, [(11.5, 0.07), (5.42, 0.07)], uv=True)


# ---- Print and inlays on the back --------------------------------------------------------------

def mirrored(centre, points):
    """Points drawn as you see them on the back, x to the right, to model (x, y)."""
    return [(centre[0] - x, centre[1] + y) for x, y in points]


def glow(centre):
    """The light a lit inlay throws on the glass round it: a soft patch the shader shapes."""
    gw, gh = 9.5, 10.5
    corners = [(-gw, -gh), (gw, -gh), (gw, gh), (-gw, gh)]
    on_back(body("glow_logo"), mirrored(centre, corners), lift=0.07, uvs=[(0, 0), (1, 0), (1, 1), (0, 1)])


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


def build_logo():
    """The badge near the bottom that lights up."""
    centre = (bx(13.65), by(149.5))
    mesh = body("led_logo")

    def across(points):
        return [(-x, y) for x, y in points]

    # Up the left of the middle piece, then back down its right.
    core = LOGO_CORE + across(LOGO_CORE)[-2:0:-1]
    for piece in (LOGO_SIDE, across(LOGO_SIDE), core):
        fill_on_back(mesh, mirrored(centre, piece))
    glow(centre)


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
}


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

    # Right: what your fingers find. A shoulder trigger at each end: a long scoop that slopes from
    # its rim, which has a fine edge to it, down to a narrow channel along the middle. The channel
    # is where the trigger's light shows. What it throws up the scoop is a patch the shader shapes,
    # whose uv is how far a point is from the channel's floor: 0 on it, 1 as far as the light goes.
    rim = pill(15.56, 5.26, 32)
    lit, reach = 7.1 / 2, 3.6
    for y in (14.0, H - 14.0):
        pocket("right", by(y), 0.0,
               [(pill(15.8, 5.5, 32), 0.0), (rim, -0.1), (scoop(rim, 7.4, 1.1), -0.5), (scoop(rim, 7.1, 0.5), -0.74)],
               ["frame_polish", "frame_polish", "trigger"], "trigger")
        place = placer("right", by(y), 0.0)
        for a0, a1, u0, u1 in ((-lit - reach, -lit, -1.0, 0.0), (-lit, lit, 0.0, 0.0), (lit, lit + reach, 0.0, 1.0)):
            fan_fill(body("glow_trigger"),
                     [place(a0, -reach, 0.07), place(a1, -reach, 0.07), place(a1, reach, 0.07), place(a0, reach, 0.07)],
                     SIDES["right"][3], [(u0, -1.0), (u1, -1.0), (u1, 1.0), (u0, 1.0)])
    # Where the fan's air goes in and out, on both sides: a plate sunk a little into the frame with
    # a slot down each side of it and one round each end, and four bridges holding its middle.
    for side in ("right", "left"):
        pocket(side, by(42.5), 0.0,
               [(pill(15.8, 4.3, 32), 0.0), (pill(15.5, 4.0, 32), -0.15), (pill(15.4, 3.9, 32), -1.4)],
               ["frame_polish", "vent"], "vent")
        stack(side, by(42.5), 0.0,
              [(pill(13.8, 2.6, 32), -1.4), (pill(13.8, 2.6, 32), -0.35), (pill(13.4, 2.2, 32), -0.15)],
              ["vent", "frame_polish"], "frame")
        for a in (-5.375, 5.375):
            for b in (-1.54, 1.54):
                stack(side, by(42.5) + a, b, [(box(0.75, 0.98), -1.4), (box(0.75, 0.98), -0.15)],
                      ["vent"], "frame", sharp=True)
    # Volume.
    pocket("right", by(65.05), 0.0, [(pill(20.3, 3.0, 32), 0.0), (pill(20.24, 2.94, 32), -0.35)], ["vent"], "vent")
    stack("right", by(65.05), 0.0,
          [(pill(19.9, 2.6, 32), -0.35), (pill(19.84, 2.54, 32), 0.4), (pill(19.5, 2.2, 32), 0.6)],
          ["frame", "frame_polish"], "frame")
    # Power: round, with a polished middle.
    pocket("right", by(84.4), 0.0, [(pill(5.84, 5.84, 32), 0.0), (pill(5.78, 5.78, 32), -0.35)], ["vent"], "vent")
    stack("right", by(84.4), 0.0,
          [(pill(5.4, 5.4, 32), -0.35), (pill(5.34, 5.34, 32), 0.34), (pill(4.9, 4.9, 32), 0.52),
           (pill(3.9, 3.9, 32), 0.52), (pill(3.8, 3.8, 32), 0.58)],
          ["frame", "frame_polish", "frame", "frame_polish"], "frame_polish")
    # The Magic Key: a slot, and the red key that slides in it, which is a node of its own.
    pocket("right", KEY_SLOT, 0.0,
           [(pill(9.9, 3.1, 32), 0.0), (pill(9.66, 2.86, 32), -0.2), (pill(9.56, 2.76, 32), -1.0)],
           ["frame_polish", "vent"], "vent")
    rest = NODES["magic_key"][1]
    stack("right", rest, 0.0,
          [(pill(5.6, 2.3, 32), -1.0), (pill(5.54, 2.24, 32), 0.3), (pill(5.2, 1.9, 32), 0.48)],
          ["slider", "slider"], "slider", node="magic_key")
    for k in range(-2, 3):
        stack("right", rest + k * 0.85, 0.0, [(bar(0.36, 1.5), 0.48), (bar(0.24, 1.38), 0.62)],
              ["slider"], "slider", node="magic_key", sharp=True)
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
    gltf = {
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
            "extras": {"kind": m["kind"]},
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
