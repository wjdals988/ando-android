#!/usr/bin/env python3
"""Build a simplified offline Seoul overview from OpenStreetMap geometry."""

import argparse
import hashlib
import json
import math
from collections import defaultdict
from pathlib import Path

import osmium
import shapely
from shapely.geometry import LineString, MultiLineString, Point, shape

PRIMARY = {"motorway", "trunk", "primary"}
SECONDARY = {"secondary", "tertiary"}
WATER = {"river", "lake", "reservoir", "canal"}
HAN_RELATION_IDS = {152336, 3769500}
MAX_BYTES = 1_500_000
GRID_PRECISION_DEGREES = 0.00001
SIMPLIFY_DEGREES = 0.000075


def korean_name(tags):
    name = tags.get("name:ko") or tags.get("name") or ""
    return name.strip() if any("가" <= letter <= "힣" for letter in name) else ""


def parts_of(geometry, geometry_type):
    if geometry.is_empty:
        return
    if geometry.geom_type == geometry_type:
        yield geometry
    elif hasattr(geometry, "geoms"):
        for part in geometry.geoms:
            yield from parts_of(part, geometry_type)


def local_geometry(geometry, boundary):
    if not geometry.is_valid:
        geometry = shapely.make_valid(geometry)
    if not shapely.intersects(boundary, geometry):
        return None
    if not shapely.covers(boundary, geometry):
        geometry = shapely.intersection(boundary, geometry)
    return shapely.set_precision(
        geometry.simplify(SIMPLIFY_DEGREES, preserve_topology=True),
        GRID_PRECISION_DEGREES,
    )


def relation_polygon(path):
    elements = json.loads(path.read_text(encoding="utf-8"))["elements"]
    nodes = {
        element["id"]: (element["lon"], element["lat"])
        for element in elements if element["type"] == "node"
    }
    ways = {
        element["id"]: element["nodes"] for element in elements if element["type"] == "way"
    }
    relation = next(
        element for element in elements
        if element["type"] == "relation" and element["id"] in HAN_RELATION_IDS
    )
    groups = defaultdict(list)
    for member in relation["members"]:
        if member["type"] != "way" or member["role"] not in {"outer", "inner"}:
            raise ValueError(f"Unexpected Han River boundary member in {path.name}")
        coordinates = [nodes[node_id] for node_id in ways[member["ref"]]]
        groups[member["role"]].append(LineString(coordinates))
    outer = shapely.union_all(shapely.get_parts(shapely.polygonize(groups["outer"])))
    inner = shapely.union_all(shapely.get_parts(shapely.polygonize(groups["inner"])))
    if outer.is_empty or not outer.is_valid:
        raise ValueError(f"Invalid Han River polygon in {path.name}")
    return relation["id"], shapely.difference(outer, inner)


def feature(kind, geometry, name=""):
    properties = {"kind": kind}
    if name:
        properties["name"] = name
    return {
        "type": "Feature",
        "properties": properties,
        "geometry": json.loads(shapely.to_geojson(geometry)),
    }


def eligible_area(tags):
    if tags.get("leisure") == "park" or tags.get("boundary") == "national_park":
        return "park"
    if tags.get("waterway") == "riverbank" or (
        tags.get("natural") == "water" and tags.get("water") in WATER
    ):
        return "river"
    return ""


def station_priority(tags):
    if tags.get("railway") != "station" or tags.get("disused") == "yes":
        return None
    return 0 if tags.get("station") in {"train", "subway"} else 1


def read_osm(source, boundary, completed_river_ids):
    factory = osmium.geom.WKBFactory()
    roads = defaultdict(list)
    areas = []
    boroughs = []
    stations = []
    processor = osmium.FileProcessor(source).with_locations().with_areas()
    for obj in processor:
        tags = obj.tags
        if isinstance(obj, osmium.osm.Node) and obj.location.valid():
            priority = station_priority(tags)
            if tags.get("place") != "borough" and priority is None:
                continue
            name = korean_name(tags)
            point = Point(obj.location.lon, obj.location.lat)
            if not name or not shapely.covers(boundary, point):
                continue
            point = shapely.set_precision(point, GRID_PRECISION_DEGREES)
            if tags.get("place") == "borough":
                boroughs.append((name, point))
            else:
                stations.append((priority, name, obj.id, point))
        if isinstance(obj, osmium.osm.Way):
            highway = tags.get("highway")
            if highway not in PRIMARY and highway not in SECONDARY:
                continue
            try:
                line = shapely.from_wkb(bytes.fromhex(factory.create_linestring(obj)))
            except (osmium.InvalidLocationError, osmium.GeometryError):
                continue
            line = local_geometry(line, boundary)
            if line is not None:
                kind = "primary" if highway in PRIMARY else "secondary"
                roads[kind].extend(parts_of(line, "LineString"))
        if isinstance(obj, osmium.osm.Area):
            kind = eligible_area(tags)
            if not kind or not obj.from_way() and obj.orig_id() in completed_river_ids:
                continue
            try:
                polygon = shapely.from_wkb(bytes.fromhex(factory.create_multipolygon(obj)))
            except (osmium.InvalidLocationError, osmium.GeometryError):
                continue
            if polygon.area < 0.0000035:
                continue
            geometry = local_geometry(polygon, boundary)
            if geometry is not None:
                name = korean_name(tags)
                areas.extend(
                    feature(kind, part, name)
                    for part in parts_of(geometry, "Polygon") if part.area >= 0.0000035
                )
    return roads, areas, boroughs, stations


def road_features(roads):
    for kind in ("secondary", "primary"):
        merged = shapely.line_merge(MultiLineString(roads[kind]))
        segments = list(parts_of(merged, "LineString"))
        segments.sort(key=lambda line: line.bounds)
        for offset in range(0, len(segments), 150):
            yield feature(kind, MultiLineString(segments[offset:offset + 150]))


def neighborhood_features(boroughs, stations):
    names = set()
    for name, point in sorted(boroughs, key=lambda item: item[0]):
        if name not in names:
            yield feature("neighborhood", point, name)
            names.add(name)
    occupied = set()
    for _, name, _, point in sorted(stations, key=lambda station: station[:3]):
        cell = (math.floor(point.y / 0.014), math.floor(point.x / 0.017))
        if name in names or cell in occupied:
            continue
        names.add(name)
        occupied.add(cell)
        yield feature("neighborhood", point, name)


def source_hash(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def main():
    repo = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("osm", type=Path)
    parser.add_argument("river_relations", type=Path, nargs=2)
    parser.add_argument(
        "--boundary", type=Path,
        default=repo / "app/src/main/assets/facilities-seoul-boundary.geojson",
    )
    parser.add_argument(
        "--output", type=Path,
        default=repo / "app/src/main/assets/basemap-seoul.geojson",
    )
    args = parser.parse_args()
    boundary = shape(json.loads(args.boundary.read_text(encoding="utf-8")))
    if not boundary.is_valid or boundary.geom_type not in {"Polygon", "MultiPolygon"}:
        raise ValueError("Invalid Seoul administrative boundary")
    shapely.prepare(boundary)

    rivers = dict(relation_polygon(path) for path in args.river_relations)
    if rivers.keys() != HAN_RELATION_IDS:
        raise ValueError("Both Han River multipolygons are required")
    han = local_geometry(shapely.union_all(list(rivers.values())), boundary)
    if han is None:
        raise ValueError("Han River geometry does not intersect Seoul")
    han_parts = list(parts_of(han, "Polygon"))
    if not han_parts:
        raise ValueError("Han River geometry has no polygon within Seoul")

    roads, areas, boroughs, stations = read_osm(args.osm, boundary, set(rivers))
    city_outline = boundary.boundary.simplify(SIMPLIFY_DEGREES, preserve_topology=True)
    city_outline = shapely.set_precision(city_outline, GRID_PRECISION_DEGREES)
    features = [
        *(feature("river", part, "한강") for part in han_parts),
        *areas,
        *road_features(roads),
        feature("boundary", city_outline),
        *neighborhood_features(boroughs, stations),
    ]
    output = json.dumps(
        {"type": "FeatureCollection", "features": features},
        ensure_ascii=False, separators=(",", ":"), allow_nan=False,
    ) + "\n"
    if len(output.encode()) > MAX_BYTES:
        raise ValueError(f"Basemap is {len(output.encode()):,} bytes. Maximum is {MAX_BYTES:,}.")
    args.output.write_text(output, encoding="utf-8")
    print(f"{args.output}: {len(features):,} features, {len(output.encode()):,} bytes")
    for path in [args.osm, *args.river_relations, args.boundary]:
        print(f"{path.name}: {source_hash(path)}")


if __name__ == "__main__":
    main()
