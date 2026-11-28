#!/usr/bin/env python3
"""Build the bundled Seoul safety facility snapshot from public datasets."""

import argparse
import csv
import gzip
import hashlib
import json
import math
import re
import shutil
import time
import unicodedata
import zipfile
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import date, datetime
from io import BytesIO
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

import osmium
import shapefile
import shapely
from openpyxl import load_workbook
from shapely.geometry import shape

SEOUL_DOWNLOAD = (
    "https://datafile.seoul.go.kr/bigfile/iot/inf/nio_download.do?useCache=false"
)
FACILITY_PAGE = "https://data.seoul.go.kr/dataList/OA-21696/F/1/datasetView.do"
SERVICE_PAGE = "https://data.seoul.go.kr/dataList/OA-21697/F/1/datasetView.do"
SMART_POLE_PAGE = "https://data.seoul.go.kr/dataList/OA-23001/F/1/datasetView.do"
DONGDAEMUN_PAGE = "https://data.seoul.go.kr/dataList/OA-22566/F/1/datasetView.do"
CCTV_PAGE = "https://www.data.go.kr/data/15075538/fileData.do"
CCTV_PORTAL = "https://file.localdata.go.kr/file/cctv_info/info"
CCTV_DOWNLOAD = "https://file.localdata.go.kr/file/download/cctv_info/info?orgCode="
SEOUL_CCTV_ORG_CODES = [str(code * 10_000) for code in range(300, 325)]
DOWNLOADS = {
    "seoul_facilities.zip": SEOUL_DOWNLOAD + "&infId=OA-21696&infSeq=3&seq=10",
    "seoul_services.zip": SEOUL_DOWNLOAD + "&infId=OA-21697&infSeq=3&seq=6",
    "seoul_smart_poles.xlsx": SEOUL_DOWNLOAD + "&infId=OA-23001&infSeq=3&seq=1",
    "dongdaemun_safe_places.csv": SEOUL_DOWNLOAD + "&infId=OA-22566&infSeq=1&seq=2",
    "seoul-non-military.osm.pbf": "https://tiles.osm.kr/download/seoul-non-military.osm.pbf",
    "nom.json": (
        "https://nominatim.openstreetmap.org/lookup?"
        "osm_ids=R2297418&polygon_geojson=1&polygon_threshold=0.000025&format=jsonv2"
    ),
    **{f"national-cctv/{code}.csv": CCTV_DOWNLOAD + code for code in SEOUL_CCTV_ORG_CODES},
}
USER_AGENT = "Saferoot-Seoul public-data build/1.0 (github.com/wjdals988/saferoot-android)"
TYPE_NAMES = {
    "CCTV": "CCTV",
    "LIGHT": "보안등",
    "POLICE": "경찰관서",
    "BELL": "안심벨",
    "SAFE_PLACE": "안심지킴이집",
}
CITY_FACILITIES = "서울특별시 안심귀갓길 안전시설물"
CITY_SERVICES = "서울특별시 안심귀갓길 서비스"
OSM_POLICE = "OpenStreetMap 경찰관서"
OSM_LIGHTS = "OpenStreetMap 가로등"
SMART_POLES = "서울특별시 스마트폴 운영 현황"
DONGDAEMUN_SHOPS = "서울특별시 동대문구 안심지킴이집"
NATIONAL_CCTV = "행정안전부 CCTV정보"
CITY_LICENSE = "공공누리 제1유형 (출처표시)"
OSM_CREDIT = "© OpenStreetMap contributors (ODbL 1.0)"


@dataclass(frozen=True)
class Facility:
    id: str
    type: str
    name: str
    latitude: float
    longitude: float
    address: str
    source: str
    updated: str

    def as_tsv(self):
        return "\t".join(
            (
                self.id, self.type, self.name,
                f"{self.latitude:.6f}", f"{self.longitude:.6f}",
                self.address, self.source, self.updated,
            )
        )


def clean(value):
    if value is None:
        return ""
    return " ".join(unicodedata.normalize("NFC", str(value)).split())


def iso_date(value):
    if len(value) == 8 and value.isdecimal():
        try:
            return datetime.strptime(value, "%Y%m%d").date().isoformat()
        except ValueError:
            return ""
    try:
        return date.fromisoformat(value).isoformat()
    except ValueError:
        return ""


def fetch_input(path, url):
    if path.is_file():
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    referer = {
        "seoul_facilities.zip": FACILITY_PAGE,
        "seoul_services.zip": SERVICE_PAGE,
        "seoul_smart_poles.xlsx": SMART_POLE_PAGE,
        "dongdaemun_safe_places.csv": DONGDAEMUN_PAGE,
    }.get(path.name, "https://github.com/wjdals988/saferoot-android")
    if url.startswith(CCTV_DOWNLOAD):
        referer = CCTV_PORTAL
    request = Request(url, headers={"User-Agent": USER_AGENT, "Referer": referer})
    partial = path.with_suffix(path.suffix + ".partial")
    for retry in range(3):
        try:
            with urlopen(request, timeout=90) as response, partial.open("wb") as destination:
                shutil.copyfileobj(response, destination)
            break
        except (HTTPError, URLError) as error:
            if retry == 2 or isinstance(error, HTTPError) and error.code not in (429, 502, 503, 504):
                raise
            time.sleep(retry + 1)
    partial.replace(path)


def city_boundary(input_file):
    result = json.loads(input_file.read_text(encoding="utf-8"))
    if len(result) != 1 or result[0]["osm_id"] != 2297418:
        raise ValueError("Expected the Seoul administrative boundary (OSM relation 2297418)")
    boundary = shapely.set_precision(shape(result[0]["geojson"]), 0.000001)
    if not boundary.is_valid or boundary.geom_type not in ("Polygon", "MultiPolygon"):
        raise ValueError("Invalid Seoul administrative boundary")
    return boundary


def shapefile_rows(path):
    with zipfile.ZipFile(path) as archive:
        parts = {}
        for name in archive.namelist():
            suffix = Path(name).suffix.lower()
            if suffix in (".shp", ".shx", ".dbf"):
                if suffix in parts:
                    raise ValueError(f"{path} has more than one shapefile")
                parts[suffix] = BytesIO(archive.read(name))
        with shapefile.Reader(
            shp=parts[".shp"], shx=parts[".shx"], dbf=parts[".dbf"], encoding="cp949",
        ) as reader:
            for row in reader.iterShapeRecords():
                if row.shape.shapeType == shapefile.POINT:
                    yield row.record.as_dict(), row.shape.points[0]


def city_facilities(path, is_service):
    if is_service:
        facility_types = {"402": "SAFE_PLACE"}
        id_field = "서비스 ID"
        source = CITY_SERVICES
        prefix = "seoul-service"
    else:
        facility_types = {"301": "BELL", "305": "LIGHT"}
        id_field = "시설물 ID"
        source = CITY_FACILITIES
        prefix = "seoul-facility"

    for row, coordinates in shapefile_rows(path):
        facility_type = facility_types.get(clean(row.get("시설코드")))
        if facility_type is None:
            continue
        identifier = clean(row.get(id_field))
        if not identifier:
            continue

        longitude, latitude = coordinates
        detail = clean(row.get("세부위치"))
        district = clean(row.get("시군구명"))
        if is_service and district.endswith("동대문구"):
            continue  # The district publishes a more recent replacement dataset.
        neighborhood = clean(row.get("읍면동명"))
        location = " ".join(part for part in (district, neighborhood) if part)
        if detail.startswith(district) and district:
            address = detail
        else:
            address = " · ".join(part for part in (location, detail) if part)
        if is_service:
            name = clean(row.get("비고")) or TYPE_NAMES[facility_type]
        else:
            name = TYPE_NAMES[facility_type]
        yield Facility(
            f"{prefix}-{identifier}", facility_type, name,
            latitude, longitude, address, source, iso_date(clean(row.get("데이터 기"))),
        )


def smart_poles(path):
    with path.open("rb") as source:
        workbook = load_workbook(source, read_only=True, data_only=True)
        try:
            rows = workbook.worksheets[0].iter_rows(min_row=2, max_col=10, values_only=True)
            header = next(rows)
            if header[:5] != ("기관명", "연번", "스마트폴 유형", "설치장소(주소)", "탑재기능"):
                raise ValueError("Unexpected columns in the Seoul smart-pole source")
            for agency, number, _, address, equipment, _, _, latitude, longitude, _ in rows:
                if not isinstance(latitude, (int, float)) or not isinstance(longitude, (int, float)):
                    continue
                if not clean(agency) or not clean(number):
                    continue
                equipment = clean(equipment)
                types = []
                if "가로등" in equipment or "보안등" in equipment:
                    types.append(("LIGHT", "스마트폴 조명"))
                if "CCTV" in equipment.upper():
                    types.append(("CCTV", "스마트폴 CCTV"))
                if "비상벨" in equipment or "안심벨" in equipment:
                    types.append(("BELL", "스마트폴 비상벨"))
                for facility_type, name in types:
                    yield Facility(
                        f"seoul-pole-{clean(agency)}-{clean(number)}-{facility_type}",
                        facility_type, name, latitude, longitude,
                        clean(address), SMART_POLES, "",
                    )
        finally:
            workbook.close()


def dongdaemun_shops(path):
    with path.open(encoding="cp949", newline="") as source:
        for row in csv.DictReader(source):
            if row["운영여부"].strip() != "Y" or row["시군구명"].strip() != "동대문구":
                continue
            name = clean(row["점포명"])
            address = clean(row["소재지도로명주소"] or row["소재지지번주소"])
            if not name or not row["위도"] or not row["경도"]:
                continue
            key = hashlib.sha256(f"{name} {address}".encode()).hexdigest()[:16]
            yield Facility(
                f"dongdaemun-shop-{key}", "SAFE_PLACE", name,
                float(row["위도"]), float(row["경도"]), address, DONGDAEMUN_SHOPS,
                date.fromisoformat(row["데이터기준일자"].strip()).isoformat(),
            )


def national_cctv(input_dir):
    public_safety_purposes = {"생활방범", "어린이보호"}
    for org_code in SEOUL_CCTV_ORG_CODES:
        path = input_dir / "national-cctv" / f"{org_code}.csv"
        has_sites = False
        with path.open(encoding="cp949", newline="") as source:
            for row in csv.DictReader(source):
                if clean(row["개방자치단체코드"]) != org_code:
                    raise ValueError(f"Unexpected district organization code in {path}")
                purpose = clean(row["설치목적구분"])
                if purpose not in public_safety_purposes or clean(row["데이터갱신구분"]) == "D":
                    continue
                try:
                    latitude = float(row["WGS84위도"])
                    longitude = float(row["WGS84경도"])
                except ValueError:
                    continue
                identifier = clean(row["관리번호"])
                address = clean(row["소재지도로명주소"] or row["소재지지번주소"])
                if not identifier or not (37.4 < latitude < 37.8 and 126.7 < longitude < 127.3):
                    continue
                key = hashlib.sha256(
                    f"{identifier} {latitude:.6f} {longitude:.6f}".encode()
                ).hexdigest()[:16]
                has_sites = True
                yield Facility(
                    f"kr-cctv-{org_code}-{key}", "CCTV", f"{purpose} CCTV",
                    latitude, longitude, address, NATIONAL_CCTV,
                    iso_date(clean(row["데이터기준일자"])),
                )
        if not has_sites:
            raise ValueError(f"No usable public-safety CCTV locations in {path}")


def active_police(tags):
    return (
        tags.get("amenity") == "police"
        and tags.get("access") not in {"no", "private"}
        and tags.get("construction") not in {"yes", "police"}
        and tags.get("disused") != "yes"
        and tags.get("abandoned") != "yes"
    )


def osm_facilities(path, snapshot_date):
    factory = osmium.geom.WKBFactory()
    processor = osmium.FileProcessor(path).with_locations().with_areas()
    for obj in processor:
        if isinstance(obj, osmium.osm.Node) and obj.location.valid() and (
            obj.tags.get("highway") == "street_lamp"
            and obj.tags.get("access") not in {"no", "private"}
            and obj.tags.get("indoor") != "yes"
        ):
            yield Facility(
                f"osm-lamp-n{obj.id}", "LIGHT", "가로등",
                obj.location.lat, obj.location.lon, "",
                OSM_LIGHTS, snapshot_date,
            )
        if not active_police(obj.tags):
            continue
        if isinstance(obj, osmium.osm.Node) and obj.location.valid():
            longitude, latitude = obj.location.lon, obj.location.lat
            object_id = f"n{obj.id}"
        elif isinstance(obj, osmium.osm.Area):
            try:
                polygon = shapely.from_wkb(bytes.fromhex(factory.create_multipolygon(obj)))
            except osmium.InvalidLocationError:
                continue
            if polygon.is_empty:
                continue
            point = polygon.representative_point()
            longitude, latitude = point.x, point.y
            object_id = f"{'w' if obj.from_way() else 'r'}{obj.orig_id()}"
        else:
            continue
        name = clean(obj.tags.get("name:ko") or obj.tags.get("name")) or "경찰관서"
        street = clean(obj.tags.get("addr:street"))
        house = clean(obj.tags.get("addr:housenumber"))
        district = clean(obj.tags.get("addr:district"))
        address = " ".join(x for x in (district, street, house) if x) if street else district
        yield Facility(
            f"osm-{object_id}", "POLICE", name, latitude, longitude,
            address, OSM_POLICE, snapshot_date,
        )


def normalize_name(name):
    return re.sub(r"[^0-9a-z가-힣]", "", name.casefold()).removeprefix("서울")


def near_match(first, second):
    meters = math.hypot(
        (first.latitude - second.latitude) * 111_200,
        (first.longitude - second.longitude) * 88_000,
    )
    if meters <= 3:
        return True
    if first.type == "CCTV":
        return meters <= 5
    limit = {"POLICE": 55, "SAFE_PLACE": 15}.get(first.type, 3)
    return meters <= limit and normalize_name(first.name) == normalize_name(second.name)


def clean_snapshot(rows, boundary):
    accepted = []
    cells = defaultdict(list)
    identifiers = set()
    shapely.prepare(boundary)

    def priority(row):
        name_missing = row.name == TYPE_NAMES[row.type]
        date_order = -int(row.updated.replace("-", "")) if row.updated else 0
        return (name_missing, not bool(row.address), date_order, row.id)

    for row in sorted(rows, key=priority):
        longitude = round(row.longitude, 6)
        latitude = round(row.latitude, 6)
        if row.id in identifiers or not (
            math.isfinite(latitude)
            and math.isfinite(longitude)
            and shapely.covers(boundary, shapely.Point(longitude, latitude))
        ):
            continue
        y, x = math.floor(latitude * 1000), math.floor(longitude * 1000)
        if any(
            near_match(row, existing)
            for dy in (-1, 0, 1)
            for dx in (-1, 0, 1)
            for existing in cells[(row.type, y + dy, x + dx)]
        ):
            continue
        accepted.append(row)
        identifiers.add(row.id)
        cells[(row.type, y, x)].append(row)
    return sorted(accepted, key=lambda row: (row.type, row.id))


def source_rows(snapshot_date, snapshot):
    cctv_dates = sorted(row.updated for row in snapshot if row.source == NATIONAL_CCTV and row.updated)
    cctv_reference = "자치구별 기준일 상이"
    if cctv_dates:
        cctv_reference = f"{cctv_dates[0]}~{cctv_dates[-1]} · 상세 화면에 기준일 표시"
    return [
        {
            "title": NATIONAL_CCTV, "url": CCTV_PAGE,
            "license": "이용허락범위 제한 없음",
            "coverage": "서울 25개 자치구 생활방범·어린이보호 CCTV 설치 지점",
            "reference": cctv_reference,
        },
        {
            "title": CITY_FACILITIES, "url": FACILITY_PAGE, "license": CITY_LICENSE,
            "coverage": "서울 안심귀갓길 조사 지점의 보안등·안심벨",
            "reference": "2022년 현장 조사 · 상세 화면에 조사일 표시",
        },
        {
            "title": OSM_POLICE, "url": "https://www.openstreetmap.org/copyright",
            "license": OSM_CREDIT,
            "coverage": "서울의 지도에 등록된 경찰서·지구대·파출소·치안센터",
            "reference": f"{snapshot_date} 지도 스냅샷",
        },
        {
            "title": OSM_LIGHTS, "url": "https://www.openstreetmap.org/copyright",
            "license": OSM_CREDIT,
            "coverage": "서울의 지도에 등록된 실외 가로등",
            "reference": f"{snapshot_date} 지도 스냅샷",
        },
        {
            "title": SMART_POLES, "url": SMART_POLE_PAGE,
            "license": "이용허락범위 제한 없음",
            "coverage": "좌표와 CCTV·조명·비상벨 탑재 정보가 있는 스마트폴",
            "reference": "2025년 12월 설치 현황",
        },
        {
            "title": CITY_SERVICES, "url": SERVICE_PAGE, "license": CITY_LICENSE,
            "coverage": "서울 안심귀갓길 인근 안심지킴이집 · 운영 여부 확인 필요",
            "reference": "2022년 현장 조사 · 상세 화면에 조사일 표시",
        },
        {
            "title": DONGDAEMUN_SHOPS, "url": DONGDAEMUN_PAGE,
            "license": "이용허락범위 제한 없음",
            "coverage": "동대문구가 운영 중으로 표시한 지킴이집 · 현재 운영 여부 확인 필요",
            "reference": "2026-02-10 기준",
        },
    ]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input-dir", type=Path, required=True)
    parser.add_argument(
        "--output-dir", type=Path, default=Path(__file__).resolve().parents[2] / "app/src/main/assets",
    )
    parser.add_argument(
        "--osm-snapshot-date", required=True,
        help="Date of the input OSM extract, YYYY-MM-DD",
    )
    parser.add_argument(
        "--download", action="store_true", help="Download missing public source files",
    )
    args = parser.parse_args()
    snapshot_date = date.fromisoformat(args.osm_snapshot_date).isoformat()
    args.input_dir.mkdir(parents=True, exist_ok=True)
    args.output_dir.mkdir(parents=True, exist_ok=True)

    for filename, url in DOWNLOADS.items():
        path = args.input_dir / filename
        if args.download:
            fetch_input(path, url)
        if not path.is_file():
            parser.error(f"Missing input {path}. Use --download or supply the original input file.")
        with path.open("rb") as source:
            print(f"{filename}: {hashlib.file_digest(source, 'sha256').hexdigest()}")

    boundary = city_boundary(args.input_dir / "nom.json")
    snapshot = clean_snapshot(
        [
            *city_facilities(args.input_dir / "seoul_facilities.zip", is_service=False),
            *city_facilities(args.input_dir / "seoul_services.zip", is_service=True),
            *smart_poles(args.input_dir / "seoul_smart_poles.xlsx"),
            *dongdaemun_shops(args.input_dir / "dongdaemun_safe_places.csv"),
            *osm_facilities(args.input_dir / "seoul-non-military.osm.pbf", snapshot_date),
            *national_cctv(args.input_dir),
        ],
        boundary,
    )
    counts = Counter(row.type for row in snapshot)
    if any(counts[kind] == 0 for kind in TYPE_NAMES):
        raise ValueError(f"Facility snapshot is unexpectedly sparse: {counts}")

    tsv = "\n".join(row.as_tsv() for row in snapshot) + "\n"
    (args.output_dir / "facilities.tsv.gzip").write_bytes(gzip.compress(tsv.encode(), mtime=0))
    (args.output_dir / "facilities-sources.json").write_text(
        json.dumps(source_rows(snapshot_date, snapshot), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (args.output_dir / "facilities-seoul-boundary.geojson").write_text(
        shapely.to_geojson(boundary) + "\n", encoding="utf-8",
    )
    print(f"Facilities by category: {dict(sorted(counts.items()))}")


if __name__ == "__main__":
    main()
