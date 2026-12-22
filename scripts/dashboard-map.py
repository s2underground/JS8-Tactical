#!/usr/bin/env python3
"""Build the mesh dashboard's map outlines from the app's offline basemap.

    scripts/dashboard-map.py    writes android/app/src/main/assets/dashboard/map.json

The app's basemap (assets/map, Natural Earth, public domain) is 2.4 MB of GeoJSON: too much to hand
every phone on a mesh. This keeps the same shapes at the detail a grid-square map needs. Borders
are cut into arcs where countries meet and each arc is simplified once, so neighbours still fit
together, and each arc is stored once.

Format: {"version", "scale", "arcs", "land", "lakes", "states"}. An arc is a flat list of integers,
lon,lat in 1/scale degrees, the first pair absolute and the rest differences. A ring in "land" or
"lakes" is a list of arc numbers in drawing order; -1 - n means arc n backwards. "states" lists the
arcs of state and province lines.
"""
import json
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "android/app/src/main/assets"
SCALE = 50
TOLERANCE = 0.05  # degrees, about 5 km
SMALLEST_LAKE = 0.05  # square degrees


def rings(geometry):
    polygons = geometry["coordinates"] if geometry["type"] == "MultiPolygon" else [geometry["coordinates"]]
    for polygon in polygons:
        for ring in polygon:
            points = [tuple(p[:2]) for p in ring]
            yield points[:-1] if points[0] == points[-1] else points


def simplify(points):
    """Ramer-Douglas-Peucker, iterative; keeps both ends."""
    keep = {0, len(points) - 1}
    stack = [(0, len(points) - 1)]
    while stack:
        a, b = stack.pop()
        (x1, y1), (x2, y2) = points[a], points[b]
        dx, dy = x2 - x1, y2 - y1
        length2 = dx * dx + dy * dy
        worst, at = TOLERANCE**2, None
        for i in range(a + 1, b):
            x, y = points[i]
            t = 0 if length2 == 0 else max(0, min(1, ((x - x1) * dx + (y - y1) * dy) / length2))
            d = (x - x1 - t * dx) ** 2 + (y - y1 - t * dy) ** 2
            if d > worst:
                worst, at = d, i
        if at is not None:
            keep.add(at)
            stack += [(a, at), (at, b)]
    return [points[i] for i in sorted(keep)]


def area(ring):
    return abs(sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(ring, ring[1:] + ring[:1]))) / 2


class Arcs:
    def __init__(self):
        self.encoded = []
        self.index = {}

    def add(self, points):
        """The arc's number, or -1 - number when it is already stored the other way round."""
        if tuple(points) in self.index:
            return self.index[tuple(points)]
        flat, x, y = [], 0, 0
        for lon, lat in simplify(points):
            nx, ny = round(lon * SCALE), round(lat * SCALE)
            if flat and (nx, ny) == (x, y):
                continue
            flat += [nx - x, ny - y]
            x, y = nx, ny
        n = len(self.encoded)
        self.encoded.append(flat)
        self.index[tuple(reversed(points))] = -1 - n
        self.index[tuple(points)] = n
        return n


def cut(ring, junctions, arcs):
    """The ring as arc numbers, cut wherever borders meet."""
    starts = [i for i, p in enumerate(ring) if p in junctions]
    if not starts:
        # Shared with nobody, or one whole outline shared (an enclave): start at the same point both times.
        starts = [ring.index(min(ring))]
    if len(starts) == 1:
        # Two halves: a closed line has no direction for simplify() to measure against.
        far = max(range(len(ring)), key=lambda i: sum((a - b) ** 2 for a, b in zip(ring[i], ring[starts[0]])))
        starts = sorted({starts[0], far})
    out = []
    for i, start in enumerate(starts):
        end = starts[(i + 1) % len(starts)]
        out.append(arcs.add(ring[start : end + 1] if end > start else ring[start:] + ring[: end + 1]))
    return out


def build():
    def load(name):
        return [f["geometry"] for f in json.loads((ASSETS / "map" / name).read_text(encoding="utf-8"))["features"]]

    arcs = Arcs()
    land = [r for g in load("countries.geojson") for r in rings(g)]
    neighbours = {}
    for ring in land:
        for i, p in enumerate(ring):
            neighbours.setdefault(p, set()).update((ring[i - 1], ring[(i + 1) % len(ring)]))
    junctions = {p for p, n in neighbours.items() if len(n) > 2}
    land_out = [cut(r, junctions, arcs) for r in land]
    lakes_out = [cut(r, set(), arcs) for g in load("lakes.geojson") for r in rings(g) if area(r) >= SMALLEST_LAKE]
    states_out = []
    for g in load("states.geojson"):
        for line in g["coordinates"] if g["type"] == "MultiLineString" else [g["coordinates"]]:
            n = arcs.add([tuple(p[:2]) for p in line])
            states_out.append(n if n >= 0 else -1 - n)
    data = {"version": 1, "scale": SCALE, "arcs": arcs.encoded, "land": land_out, "lakes": lakes_out, "states": states_out}
    return json.dumps(data, separators=(",", ":")) + "\n"


def main():
    target = ASSETS / "dashboard/map.json"
    text = build()
    target.write_text(text, encoding="utf-8")
    print(f"{target}: {len(text) // 1024} KB")


if __name__ == "__main__":
    main()
