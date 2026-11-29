#!/usr/bin/env python3
"""Create a Seoul map and destination index from named OpenStreetMap places."""

import argparse
import gzip
import json
import math
import re
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

import osmium
import shapely
from shapely.geometry import Point, shape

from build_basemap import source_hash

DINING = {"restaurant", "fast_food", "food_court", "pub", "bar", "ice_cream", "biergarten"}
HEALTH = {"hospital", "clinic", "doctors", "dentist"}
EDUCATION = {"school", "university", "college", "kindergarten"}
LANDMARKS = {"library", "arts_centre", "theatre", "cinema", "community_centre", "townhall"}
PUBLIC_BUILDINGS = {
    "apartments", "office", "commercial", "civic", "retail", "public", "hospital",
    "school", "university", "college", "train_station", "transportation", "sports_hall",
}
PRIVATE = {"private", "no", "customers", "permit", "military"}
BUSINESSES = {"CAFE", "CONVENIENCE", "PHARMACY", "RESTAURANT", "SHOP"}
NON_LANDMARK_SHOPS = {"hairdresser", "beauty", "nail_salon"}
GENERIC_BUILDING = re.compile(r"(?:[A-Za-z]|[0-9][0-9A-Za-z .-]*)\s*(?:동|관|호|층)?")
MAX_BYTES = 2_300_000


@dataclass(frozen=True)
class Place:
    id: str
    kind: str
    name: str
    lat: float
    lon: float
    address: str
    aliases: tuple[str, ...]
    from_node: bool

    def row(self):
        return "\t".join((
            self.id, self.kind, self.name, f"{self.lat:.6f}", f"{self.lon:.6f}",
            self.address, " | ".join(self.aliases),
        ))


def cleaned(text):
    return " ".join(unicodedata.normalize("NFC", text or "").split())


def classify(tags):
    if (
        tags.get("access") in PRIVATE
        or tags.get("disused") == "yes"
        or tags.get("abandoned") == "yes"
        or tags.get("construction")
        or tags.get("proposed")
    ):
        return None
    amenity = tags.get("amenity")
    shop = tags.get("shop")
    tourism = tags.get("tourism")
    if (
        tags.get("railway") in {"station", "halt"}
        or tags.get("public_transport") == "station"
        or amenity == "bus_station"
    ):
        return "STATION"
    if amenity in HEALTH or tags.get("healthcare") in HEALTH:
        return "HEALTH"
    if amenity in EDUCATION:
        return "SCHOOL"
    if tags.get("leisure") == "park" or tags.get("boundary") == "national_park":
        return "PARK"
    if amenity == "cafe":
        return "CAFE"
    if amenity in DINING:
        return "RESTAURANT"
    if amenity == "pharmacy" or shop == "chemist":
        return "PHARMACY"
    if shop == "convenience":
        return "CONVENIENCE"
    if shop in NON_LANDMARK_SHOPS:
        return None
    if shop and shop not in {"no", "vacant", "disused", "closed", "abandoned", "construction"}:
        return "SHOP"
    if (
        amenity in LANDMARKS
        or tourism in {"museum", "attraction", "gallery", "viewpoint", "zoo", "theme_park"}
        or tags.get("historic") in {"castle", "monument", "palace"}
        or tags.get("leisure") in {"sports_centre", "stadium"}
    ):
        return "LANDMARK"
    if (
        tags.get("building") in PUBLIC_BUILDINGS
        or tags.get("office") == "government"
        or tourism in {"hotel", "hostel", "guest_house", "motel"}
    ):
        return "BUILDING"
    return None


def names(tags, kind):
    main = cleaned(tags.get("name:ko") or tags.get("name") or tags.get("official_name"))
    if not main and kind in BUSINESSES:
        main = cleaned(tags.get("brand:ko") or tags.get("brand"))
    if not main or len(main) > 110 or kind == "BUILDING" and GENERIC_BUILDING.fullmatch(main):
        return None
    variants = (
        tags.get(key, "") for key in (
            "name", "name:ko", "name:en", "official_name", "short_name", "alt_name",
            "brand", "brand:ko", "alt_name:ko", "old_name",
        )
    )
    aliases = dict.fromkeys(
        name for variant in variants for part in variant.split(";")
        if (name := cleaned(part)) and name.casefold() != main.casefold() and len(name) <= 110
    )
    if (
        kind == "STATION"
        and tags.get("railway") in {"station", "halt"}
        and not main.endswith("역")
        and any("가" <= letter <= "힣" for letter in main)
    ):
        aliases[f"{main}역"] = None
    return main, tuple(aliases)


def place_address(tags):
    full = cleaned(tags.get("addr:full"))
    if full:
        return full[:160]
    parts = dict.fromkeys(
        part for key in ("addr:district", "addr:suburb", "addr:street", "addr:housenumber")
        if (part := cleaned(tags.get(key)))
    )
    return " ".join(parts)[:160]


def read_places(source, boundary):
    factory = osmium.geom.WKBFactory()
    for obj in osmium.FileProcessor(source).with_locations().with_areas():
        tags = obj.tags
        kind = classify(tags)
        if not kind:
            continue
        labels = names(tags, kind)
        if not labels:
            continue
        if isinstance(obj, osmium.osm.Node) and obj.location.valid():
            identifier = f"poi-n{obj.id}"
            point = Point(obj.location.lon, obj.location.lat)
        elif isinstance(obj, osmium.osm.Area):
            identifier = f"poi-{'w' if obj.from_way() else 'r'}{obj.orig_id()}"
            try:
                geometry = shapely.from_wkb(bytes.fromhex(factory.create_multipolygon(obj)))
            except (osmium.InvalidLocationError, RuntimeError):
                continue
            if not geometry.is_valid:
                geometry = shapely.make_valid(geometry)
            if not shapely.intersects(boundary, geometry):
                continue
            if not shapely.covers(boundary, geometry):
                geometry = shapely.intersection(boundary, geometry)
            point = geometry.representative_point()
        else:
            continue
        if point.is_empty:
            continue
        latitude, longitude = round(point.y, 6), round(point.x, 6)
        if not shapely.covers(boundary, Point(longitude, latitude)):
            continue
        name, aliases = labels
        yield Place(
            identifier, kind, name, latitude, longitude, place_address(tags),
            aliases, isinstance(obj, osmium.osm.Node),
        )


def key_name(name):
    return re.sub(r"[^\w]", "", name.casefold())


def duplicate_distance(first):
    if first.kind == "STATION":
        return 120
    if first.kind in BUSINESSES:
        return 16
    return 75


def deduplicated(candidates):
    by_name = defaultdict(list)
    results = []
    ids = set()
    for place in sorted(candidates, key=lambda place: (
        not bool(place.address), not place.from_node, -len(place.aliases), place.id,
    )):
        local = by_name[place.kind, key_name(place.name)]
        if place.id in ids or any(
            math.hypot((other.lat - place.lat) * 111_200, (other.lon - place.lon) * 88_000)
            < duplicate_distance(place) for other in local
        ):
            continue
        local.append(place)
        results.append(place)
        ids.add(place.id)
    return sorted(results, key=lambda place: place.id)


def main():
    repo = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("osm", type=Path)
    parser.add_argument(
        "--boundary", type=Path,
        default=repo / "app/src/main/assets/facilities-seoul-boundary.geojson",
    )
    parser.add_argument(
        "--output", type=Path, default=repo / "app/src/main/assets/map_places_seoul.tsv.gzip",
    )
    args = parser.parse_args()
    boundary = shape(json.loads(args.boundary.read_text(encoding="utf-8")))
    if not boundary.is_valid or boundary.geom_type not in {"Polygon", "MultiPolygon"}:
        raise ValueError("Invalid Seoul administrative boundary")
    shapely.prepare(boundary)
    places = deduplicated(read_places(args.osm, boundary))
    counts = Counter(place.kind for place in places)
    if not {"STATION", "RESTAURANT", "CAFE", "CONVENIENCE", "SHOP", "BUILDING"} <= counts.keys():
        raise ValueError(f"Unexpectedly sparse place data: {counts}")
    tsv = "\n".join(place.row() for place in places) + "\n"
    output = gzip.compress(tsv.encode("utf-8"), mtime=0)
    if len(output) > MAX_BYTES:
        raise ValueError(f"Place index is {len(output):,} bytes. Maximum is {MAX_BYTES:,}.")
    args.output.write_bytes(output)
    print(f"{args.output}: {len(places):,} places, {len(output):,} bytes")
    print(dict(sorted(counts.items())))
    for path in (args.osm, args.boundary):
        print(f"{path.name}: {source_hash(path)}")


if __name__ == "__main__":
    main()
