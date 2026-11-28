#!/usr/bin/env python3
"""Build the detailed offline Seoul street layer from the OpenStreetMap extract."""

import argparse
import json
import math
from collections import defaultdict
from pathlib import Path

import osmium
import shapely
from shapely.geometry import MultiLineString, shape

from build_basemap import GRID_PRECISION_DEGREES, feature, parts_of, source_hash

LOCAL = {"residential", "living_street", "unclassified"}
PEDESTRIAN = {"pedestrian", "footway", "path"}
PRIVATE_ACCESS = {
    "no", "private", "permit", "customers", "delivery", "destination", "residents",
    "agricultural", "forestry", "military", "emergency",
}
NON_THROUGH_PATH = {"crossing", "sidewalk", "traffic_island", "link"}
MAX_BYTES = 6_000_000
CELL_DEGREES = 0.02
SIMPLIFY_DEGREES = 0.000022


def classify(tags):
    highway = tags.get("highway")
    if highway not in LOCAL and highway not in PEDESTRIAN:
        return None
    if (
        tags.get("access") in PRIVATE_ACCESS
        or tags.get("foot") in PRIVATE_ACCESS
        or tags.get("area") == "yes"
        or tags.get("indoor") == "yes"
        or tags.get("tunnel") == "building_passage"
        or tags.get("construction")
        or tags.get("proposed")
        or tags.get("disused") == "yes"
        or tags.get("abandoned") == "yes"
    ):
        return None
    if highway in LOCAL:
        return "local"
    if tags.get("footway") in NON_THROUGH_PATH:
        return None
    return "path"


def read_streets(source, boundary):
    road_cells = defaultdict(list)
    factory = osmium.geom.WKBFactory()
    processor = osmium.FileProcessor(source, osmium.osm.NODE | osmium.osm.WAY).with_locations()
    for way in processor:
        if not isinstance(way, osmium.osm.Way):
            continue
        kind = classify(way.tags)
        if not kind:
            continue
        try:
            street = shapely.from_wkb(bytes.fromhex(factory.create_linestring(way)))
        except (osmium.InvalidLocationError, osmium.GeometryError):
            continue
        if street.is_empty or not shapely.intersects(boundary, street):
            continue
        if not shapely.covers(boundary, street):
            street = shapely.intersection(boundary, street)
        street = shapely.set_precision(
            street.simplify(SIMPLIFY_DEGREES, preserve_topology=True),
            GRID_PRECISION_DEGREES,
        )
        for line in parts_of(street, "LineString"):
            west, south, east, north = line.bounds
            row = math.floor((south + north) / (2 * CELL_DEGREES))
            column = math.floor((west + east) / (2 * CELL_DEGREES))
            road_cells[kind, row, column].append(line)
    return road_cells


def main():
    repo = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("osm", type=Path)
    parser.add_argument(
        "--boundary", type=Path,
        default=repo / "app/src/main/assets/facilities-seoul-boundary.geojson",
    )
    parser.add_argument(
        "--output", type=Path,
        default=repo / "app/src/main/assets/basemap-seoul-streets.geojson",
    )
    args = parser.parse_args()
    boundary = shape(json.loads(args.boundary.read_text(encoding="utf-8")))
    if not boundary.is_valid or boundary.geom_type not in {"Polygon", "MultiPolygon"}:
        raise ValueError("Invalid Seoul administrative boundary")
    shapely.prepare(boundary)

    road_cells = read_streets(args.osm, boundary)
    if {kind for kind, _, _ in road_cells} != {"local", "path"}:
        raise ValueError("The detailed basemap must contain roads and paths")
    features = []
    for (kind, _, _), lines in sorted(road_cells.items()):
        merged = shapely.line_merge(MultiLineString(lines))
        geometry = MultiLineString(list(parts_of(merged, "LineString")))
        features.append(feature(kind, geometry))
    output = (
        json.dumps(
            {"type": "FeatureCollection", "features": features},
            ensure_ascii=False, separators=(",", ":"), allow_nan=False,
        ) + "\n"
    ).encode()
    if len(output) > MAX_BYTES:
        raise ValueError(f"Street layer is {len(output):,} bytes. Maximum is {MAX_BYTES:,}.")
    args.output.write_bytes(output)
    print(f"{args.output}: {len(features):,} features, {len(output):,} bytes")
    for path in (args.osm, args.boundary):
        print(f"{path.name}: {source_hash(path)}")


if __name__ == "__main__":
    main()
