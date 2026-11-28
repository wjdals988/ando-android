# 서울 오프라인 배경 지도

`app/src/main/assets/basemap-seoul.geojson`은 온라인 지도 타일에 연결할 수 없을 때 보여 주는 서울 개요입니다. 주요 도로와 하천, 공원, 행정 경계, 일부 역과 25개 자치구 이름이 들어 있습니다. 지도 표현을 위해 원본 좌표를 단순화했습니다. 도보 경로 계산은 앱의 별도 보행 그래프를 사용합니다.

## 원본

- 서울 도로와 공공 지형, 공원, 역·자치구 위치는 2026년 11월 28일 OpenStreetMap Korea 서울 추출본입니다. [서울 추출본](https://tiles.osm.kr/download/)
- 한강 물 표면은 서울 지역 추출본의 경계에서 일부 잘린 OSM 멀티폴리곤 관계 전체를 받아 복원했습니다. [한강 관계 152336](https://www.openstreetmap.org/relation/152336) · [한강 관계 3769500](https://www.openstreetmap.org/relation/3769500)
- 서울 행정 경계에는 시설 데이터에 포함된 서울특별시 경계 파일을 사용합니다. [서울특별시 경계 관계 2297418](https://www.openstreetmap.org/relation/2297418) · [시설 데이터](../../docs/facility-data.md)

원본과 파생 지리 데이터는 © OpenStreetMap contributors의 ODbL 1.0 조건을 따릅니다. [저작권 및 라이선스](https://www.openstreetmap.org/copyright)

## 갱신

```sh
python3 -m venv /tmp/gilgyeot-basemap-env
/tmp/gilgyeot-basemap-env/bin/pip install -r tools/basemap/requirements.txt
curl -fsSLo /tmp/seoul-non-military.osm.pbf https://tiles.osm.kr/download/seoul-non-military.osm.pbf
curl -fsSLo /tmp/han-152336.json https://api.openstreetmap.org/api/0.6/relation/152336/full.json
curl -fsSLo /tmp/han-3769500.json https://api.openstreetmap.org/api/0.6/relation/3769500/full.json
/tmp/gilgyeot-basemap-env/bin/python tools/basemap/build_basemap.py \
  /tmp/seoul-non-military.osm.pbf /tmp/han-152336.json /tmp/han-3769500.json
```

출력은 WGS84 GeoJSON FeatureCollection입니다. `kind`는 `river`, `park`, `primary`, `secondary`, `boundary`, `neighborhood` 중 하나이며 이름이 있는 지형과 행정·역 지점에는 한국어 `name`을 제공합니다. 2026년 11월 28일 스냅샷은 411개 피처이며 642,981바이트입니다.
