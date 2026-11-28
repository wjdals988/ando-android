# 서울 도보 경로

## 데이터

앱은 OpenStreetMap 한국 커뮤니티가 제공한 서울 비군사 지역 추출본에서 보행 그래프와 장소 인덱스를 생성해 기기에 포함합니다. 2026-11-28에 확인한 원본의 정점은 742,933개, 방향 간선은 1,636,584개, 검색용 역·장소는 3,842개입니다. 수치와 SHA-256은 `app/src/main/assets/routing_metadata.json`에서 확인할 수 있습니다. 보행 그래프와 장소 인덱스의 데이터에는 ODbL 1.0을 적용합니다. [OpenStreetMap 저작권 및 이용 조건](https://www.openstreetmap.org/copyright) · [서울 PBF 다운로드](https://tiles.osm.kr/download/)

그래프는 OpenStreetMap에서 노드를 공유하는 길만 연결합니다. 도보 통행 제한, 공사 구간, 고속도로·자동차 전용도로 등의 태그를 반영합니다. 계단처럼 걸을 수 있는 구간도 포함하므로 휠체어 접근성과 해당 구간의 실시간 운영 상태는 별도로 확인해야 합니다.

## 계산과 비교

- 일반 경로는 출발지와 목적지에서 각각 120m 이내에 있는 가장 가까운 그래프 노드 사이의 최단 도보 경로입니다. 계산된 거리는 이 두 노드 사이의 경로만 포함합니다. 가까운 보행로가 없거나 그래프에서 두 지점이 이어지지 않으면 경로 탐색 결과가 없습니다.
- 시설 경유 대안은 주변 시설이 있는 간선을 선호하는 비용 설정으로 여러 경로를 탐색합니다. 선분과 위치 좌표 간 거리가 25m 이내인 고유 시설을 세고, 일반 경로보다 많은 시설을 지나는 후보만 채택합니다. 상한은 일반 경로 대비 35%와 800m 중 작은 값입니다. 후보가 여러 개면 시설 수가 많고 거리가 짧은 경로를 우선합니다.
- 시설 수는 위치 데이터와 보행로 사이의 근접성을 보여줍니다. CCTV 촬영 범위와 가동 상태, 조도, 출입 가능 여부, 현장 안전은 실제 상황을 확인해야 합니다. 요건을 충족하는 후보를 찾지 못하면 일반 경로만 제공합니다.
- 예상 시간은 시속 4.5km를 기준으로 계산합니다. 시설 데이터를 갱신하거나 경로를 계산할 때도 보행 그래프와 장소 검색용 데이터는 기기 안에서 처리됩니다.

## 갱신

Python 3.11 이상과 `osmium==4.3.2`가 필요합니다. 원본을 내려받아 갱신 날짜를 확인한 뒤 다음 명령의 날짜를 바꿉니다.

```sh
curl -fsSLo seoul-non-military.osm.pbf https://tiles.osm.kr/download/seoul-non-military.osm.pbf
python -m pip install osmium==4.3.2
python tools/routing/build_graph.py seoul-non-military.osm.pbf app/src/main/assets \
  --source-url https://tiles.osm.kr/download/seoul-non-military.osm.pbf \
  --source-date 2026-11-28
```

`routing_seoul.bin.gzip`는 `SRG1` 헤더, 정점과 간선 수, 10⁻⁶도 정밀도의 위·경도 정수, CSR 인덱스, 대상 정점 번호를 빅 엔디언으로 기록합니다. `routing_places.tsv`는 이름·위도·경도를 탭으로 구분합니다. 이 파일들은 앱 코드와 별개로 ODbL 1.0 조건에 따라 재사용할 수 있습니다.
