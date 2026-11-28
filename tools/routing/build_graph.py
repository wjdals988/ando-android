#!/usr/bin/env python3
"""Build the Android pedestrian graph and destination index from a Seoul OSM PBF."""

import argparse
from array import array
from collections import defaultdict
import gzip
import hashlib
import json
import math
from pathlib import Path
import re
import struct
import sys
from tempfile import TemporaryDirectory

import osmium


BOUNDS = (126.72, 37.40, 127.22, 37.74)
LAT_METERS = 111_195.0
LON_METERS = LAT_METERS * math.cos(math.radians(37.56))
COORD_PRECISION = 1_000_000
MAX_EDGE_METERS = 32

WALKABLE = {
    "footway", "pedestrian", "path", "steps", "living_street", "residential",
    "unclassified", "service", "track", "tertiary", "tertiary_link", "secondary",
    "secondary_link", "primary", "primary_link", "road", "corridor",
}
EXPRESSWAYS = {"motorway", "motorway_link", "trunk", "trunk_link"}
FOOT_ALLOWED = {"yes", "designated", "permissive", "official"}
FOOT_RESTRICTED = {"no", "private", "customers", "delivery", "destination", "use_sidepath"}
ACCESS_RESTRICTED = {"no", "private", "customers", "delivery"}
BLOCKING_BARRIERS = {"wall", "fence", "hedge", "retaining_wall", "guard_rail", "jersey_barrier"}
PUBLIC_AMENITIES = {"university", "college", "hospital", "library", "townhall", "arts_centre"}
PUBLIC_SIGHTS = {"attraction", "museum", "gallery", "zoo", "theme_park", "viewpoint"}
KOREAN_TEXT = re.compile(r"[가-힣]")


def contains(lon, lat):
    west, south, east, north = BOUNDS
    return west <= lon <= east and south <= lat <= north


def meters(a, b):
    return math.hypot((a[0] - b[0]) * LON_METERS, (a[1] - b[1]) * LAT_METERS)


def denied_condition(tags, key, denied):
    clause = tags.get(key, "")
    return any(part.split("@", 1)[0].strip() in denied for part in clause.split(";"))


def restricted(tags):
    foot = tags.get("foot", "")
    if foot in FOOT_RESTRICTED or denied_condition(tags, "foot:conditional", FOOT_RESTRICTED):
        return True
    if foot in FOOT_ALLOWED:
        return False
    return (tags.get("access", "") in ACCESS_RESTRICTED
            or denied_condition(tags, "access:conditional", ACCESS_RESTRICTED))


def walkable(tags):
    highway = tags.get("highway", "")
    if tags.get("area") == "yes" or tags.get("construction") or restricted(tags):
        return False
    foot = tags.get("foot", "")
    if highway in EXPRESSWAYS or tags.get("motorroad") == "yes":
        return False
    if highway == "service" and tags.get("service") == "driveway":
        return foot in FOOT_ALLOWED
    return highway in WALKABLE or highway in {"cycleway", "bridleway"} and foot in FOOT_ALLOWED


def place_title(tags):
    station = tags.get("railway") in {"station", "halt"} or (
        tags.get("public_transport") == "station" and tags.get("train") == "yes"
    )
    if (not station and tags.get("amenity") not in PUBLIC_AMENITIES
            and tags.get("tourism") not in PUBLIC_SIGHTS and tags.get("leisure") != "park"):
        return ""
    name = " ".join((tags.get("name:ko") or tags.get("name") or "").split())
    if station and name and KOREAN_TEXT.search(name) and not name.endswith("역"):
        return f"{name}역"
    return name


class Extract(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.positions = {}
        self.links = defaultdict(set)
        self.blocked_nodes = set()
        self.places = []
        self.synthetic_id = 0

    def node(self, node):
        tags = node.tags
        if (restricted(tags) or tags.get("locked") == "yes"
                or tags.get("barrier") in BLOCKING_BARRIERS and tags.get("foot") not in FOOT_ALLOWED):
            self.blocked_nodes.add(node.id)

        title = place_title(tags)
        if title and node.location.valid() and contains(node.lon, node.lat):
            self.places.append((title, node.lon, node.lat, 0))

    def way(self, way):
        tags = way.tags
        walking = walkable(tags)
        title = place_title(tags)
        if not walking and not title:
            return

        path = [self.way_node(node) for node in way.nodes]
        if title:
            self.add_area_place(title, [entry[1] for entry in path if entry])

        if not walking:
            return

        one_way = tags.get("oneway:foot", "")
        forward = one_way not in {"-1", "reverse"} and tags.get("foot:forward") not in FOOT_RESTRICTED
        backward = one_way not in {"yes", "1", "true"} and tags.get("foot:backward") not in FOOT_RESTRICTED
        if not forward and not backward:
            return
        for start, end in zip(path, path[1:]):
            if start and end and start[0] != end[0] and meters(start[1], end[1]) > 1e-3:
                self.connect(start, end, forward, backward)

    def area(self, area):
        if area.from_way():
            return
        title = place_title(area.tags)
        if title:
            locations = [(node.lon, node.lat) for ring in area.outer_rings() for node in ring if node.location.valid()]
            self.add_area_place(title, locations)

    def add_area_place(self, title, locations):
        if not locations:
            return
        lon = (min(point[0] for point in locations) + max(point[0] for point in locations)) / 2
        lat = (min(point[1] for point in locations) + max(point[1] for point in locations)) / 2
        if contains(lon, lat):
            self.places.append((title, lon, lat, 1))

    def way_node(self, node):
        if node.ref in self.blocked_nodes or not node.location.valid():
            return None
        point = (node.lon, node.lat)
        return (node.ref, point) if contains(*point) else None

    def connect(self, start, end, forward, backward):
        first, a = start
        last, b = end
        self.positions[first] = a
        self.positions[last] = b
        segments = math.ceil(meters(a, b) / MAX_EDGE_METERS)
        previous = first
        for part in range(1, segments):
            self.synthetic_id -= 1
            vertex = self.synthetic_id
            fraction = part / segments
            self.positions[vertex] = (
                a[0] + fraction * (b[0] - a[0]),
                a[1] + fraction * (b[1] - a[1]),
            )
            self.link(previous, vertex, forward, backward)
            previous = vertex
        self.link(previous, last, forward, backward)

    def link(self, first, second, forward, backward):
        if forward:
            self.links[first].add(second)
        if backward:
            self.links[second].add(first)


def graph_bytes(output, extract):
    vertices = sorted(extract.positions)
    ids = {vertex: index for index, vertex in enumerate(vertices)}
    coordinates = array("i")
    offsets = array("i", [0])
    targets = array("i")
    for vertex in vertices:
        lon, lat = extract.positions[vertex]
        coordinates.extend((round(lat * COORD_PRECISION), round(lon * COORD_PRECISION)))
        targets.extend(ids[target] for target in sorted(extract.links.get(vertex, ())))
        offsets.append(len(targets))

    with output.open("wb") as file:
        with gzip.GzipFile(filename="", fileobj=file, mode="wb", mtime=0) as packed:
            packed.write(struct.pack(">4sii", b"SRG1", len(vertices), len(targets)))
            for values in (coordinates, offsets, targets):
                if sys.byteorder == "little":
                    values.byteswap()
                packed.write(values.tobytes())
    return len(vertices), len(targets)


def place_index(output, candidates):
    names = defaultdict(list)
    for title, lon, lat, priority in sorted(candidates, key=lambda row: (row[0], row[3], row[1], row[2])):
        point = (lon, lat)
        if not any(meters(previous, point) < 225 for previous in names[title]):
            names[title].append(point)
    with output.open("w", encoding="utf-8", newline="\n") as file:
        for title, points in names.items():
            for lon, lat in points:
                file.write(f"{title}\t{lat:.6f}\t{lon:.6f}\n")
    return sum(map(len, names.values()))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pbf", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--source-url", required=True)
    parser.add_argument("--source-date", required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)

    extract = Extract()
    extract.apply_file(str(args.pbf), locations=True, idx="flex_mem")
    if not extract.positions:
        parser.error("Input did not contain walkable Seoul ways")
    with args.pbf.open("rb") as source:
        checksum = hashlib.file_digest(source, "sha256").hexdigest()
    with TemporaryDirectory(prefix=".routing-", dir=args.output) as directory:
        staging = Path(directory)
        graph_file = staging / "routing_seoul.bin.gzip"
        places_file = staging / "routing_places.tsv"
        metadata_file = staging / "routing_metadata.json"
        vertices, edges = graph_bytes(graph_file, extract)
        places = place_index(places_file, extract.places)
        metadata = dict(source_url=args.source_url, source_date=args.source_date, source_sha256=checksum,
                        license="ODbL-1.0", bounds=BOUNDS, vertices=vertices, directed_edges=edges, places=places)
        metadata_file.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
        for file in (graph_file, places_file, metadata_file):
            file.replace(args.output / file.name)
    print(json.dumps(metadata, ensure_ascii=False))


if __name__ == "__main__":
    main()
