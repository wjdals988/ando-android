# 서울 안전시설 데이터

앱은 2026년 11월 28일에 만든 시설 스냅샷을 기기에 함께 설치합니다. 서울시 경계 안에서 42,686개 등록 지점을 표시합니다. 시설 검색과 경로 비교에 사용하는 위치 데이터는 기기에서 조회합니다.

| 유형 | 지점 수 | 출처와 기준 |
| --- | ---: | --- |
| CCTV | 34,662 | 행정안전부 공개 목록의 서울 25개 구 생활방범·어린이보호 지점 34,405개와 스마트폴 CCTV 257개 |
| 가로등·보안등 | 6,221 | 서울시 안심귀갓길 보안등, 2025년 12월 스마트폴 조명, 2026년 11월 28일 OpenStreetMap 가로등 |
| 경찰관서 | 484 | 2026년 11월 28일 OpenStreetMap에 등록된 경찰서·지구대·파출소·치안센터 |
| 안심벨 | 1,063 | 서울시 안심귀갓길 안심벨과 2025년 12월 스마트폴 비상벨 |
| 안심지킴이집 | 256 | 서울시의 2022년 지정 점포 조사와 동대문구의 2026년 2월 10일 운영 목록 |

각 구의 CCTV 원본 기준일은 2022년 6월 24일부터 2026년 11월 26일까지입니다. 카메라의 대수 대신 설치 지점을 집계하며 현재 작동 상태나 촬영 범위는 제공처에서 확인해야 합니다. 안심귀갓길의 보안등·벨과 지킴이집은 조사된 지점만 포함합니다. 시설을 이용할 때는 현장 표식과 운영 여부를 확인하세요.

## 제공처

- 행정안전부 CCTV정보는 공공데이터포털에서 이용허락범위 제한 없음으로 제공됩니다. 서울의 시설 파일은 지역행정 인허가 데이터 다운로드 서버에서 25개 자치구의 행정기관 코드별로 받습니다. [행정안전부 CCTV정보](https://www.data.go.kr/data/15075538/fileData.do) · [데이터 다운로드](https://file.localdata.go.kr/file/cctv_info/info)
- 서울특별시의 안심귀갓길 안전시설물과 안심귀갓길 서비스는 공공누리 제1유형 출처표시 조건입니다. 배포 데이터에 출처와 개별 기록의 현장 조사일을 유지합니다. [안전시설물 OA-21696](https://data.seoul.go.kr/dataList/OA-21696/F/1/datasetView.do) · [안심귀갓길 서비스 OA-21697](https://data.seoul.go.kr/dataList/OA-21697/F/1/datasetView.do) · [공공누리 1유형](https://www.kogl.or.kr/info/licenseType1.do)
- 서울특별시 스마트폴과 동대문구 안심지킴이집 데이터의 이용허락범위에는 제한이 없습니다. 동대문구는 더 최근에 공개된 운영 목록으로 해당 구의 2022년 기록을 대체했습니다. [스마트폴 운영 현황 OA-23001](https://data.seoul.go.kr/dataList/OA-23001/F/1/datasetView.do) · [동대문구 안심지킴이집 OA-22566](https://data.seoul.go.kr/dataList/OA-22566/F/1/datasetView.do)
- 경찰관서, 야외 가로등과 서울 경계는 © OpenStreetMap contributors의 ODbL 1.0 데이터입니다. 시설 스냅샷에서 `OpenStreetMap` 출처 행을 추출할 수 있으며 서울 경계는 별도 GeoJSON으로 제공합니다. [저작권 및 라이선스](https://www.openstreetmap.org/copyright) · [OpenStreetMap Korea 추출 파일](https://tiles.osm.kr/download/) · [서울특별시 경계](https://www.openstreetmap.org/relation/2297418)

## 갱신 방법

Python 3.12에서 갱신 스크립트를 실행합니다. 서울 시설 파일은 SHP, 동대문구와 CCTV는 CSV, 스마트폴은 XLSX입니다. 스크립트는 필요한 공개 원본을 받거나 지정한 폴더에 이미 있는 원본을 재사용합니다. `--osm-snapshot-date`에는 다운로드한 지도 추출 파일의 날짜를 넣습니다.

```sh
python3 -m venv /tmp/saferoot-facility-env
/tmp/saferoot-facility-env/bin/pip install -r tools/facilities/requirements.txt
/tmp/saferoot-facility-env/bin/python tools/facilities/build_snapshot.py \
  --input-dir /tmp/saferoot-facility-inputs \
  --osm-snapshot-date 2026-11-28 \
  --download
```

갱신 시 원본 SHA-256과 결과 유형별 건수를 확인할 수 있습니다. 행은 서울 경계 안의 WGS84 좌표를 갖는 시설만 포함합니다. 같은 유형의 시설이 3m 이내에 겹치면 한 지점으로 합칩니다. CCTV는 자치구 배치 자료의 근소한 차이를 고려해 5m까지 묶습니다. 같은 이름의 경찰관서와 지킴이집은 중복 지도 객체를 정리하기 위해 각각 55m와 15m를 사용합니다. 원본을 교체할 때는 제공처의 기준일, 필드와 이용 조건을 함께 확인합니다.

앱은 `app/src/main/assets/facilities.tsv.gzip`의 지점과 `facilities-seoul-boundary.geojson`의 행정 경계를 읽습니다. TSV는 헤더 없이 `ID, 유형, 이름, 위도, 경도, 주소, 출처, 기준일` 순서입니다. `facilities-sources.json`에 앱이 표시하는 출처, 제공 범위 및 기준일이 있습니다.
