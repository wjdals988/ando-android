# 길곁

서울의 CCTV, 가로등·보안등, 경찰관서, 안심벨, 안심지킴이집을 지도에서 찾아보는 Android 앱입니다. 출발지와 목적지를 고르면 일반 도보 경로와 등록 시설을 더 많이 지나는 대안을 예상 시간, 거리, 주변 시설 수로 비교합니다.

## Android에서 실행

Android 8.0(API 26) 이상에서 실행합니다. 개발에는 JDK 17과 Android SDK 36이 필요합니다.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

첫 화면은 서울시립대 인근에서 시작합니다. 주변 시설 목록이나 역·시설 검색을 열거나 도보 경로 비교에서 출발지와 목적지를 검색하고 지도에서 직접 선택할 수 있습니다. 예를 들어 회기역에서 서울시립대학교까지의 경로를 비교할 수 있습니다.

경로 계산과 시설 검색은 내장 데이터로 작동합니다. 배경 지도는 OpenFreeMap 인터넷 연결을 사용합니다. 배경 지도를 불러올 수 없을 때도 시설 목록과 검색, 도보 경로 계산을 사용할 수 있습니다.

## 원본과 데이터

- [2016년 SAFE ROOT 기획 분석](docs/capstone-analysis.md)
- [시설 데이터의 출처, 지원 범위 및 갱신](docs/facility-data.md)
- [도보 경로 산정 방식과 보행망 갱신](docs/routing.md)
- [개인정보처리방침](docs/privacy.md)
- [Android 배포 절차와 검증 항목](docs/release.md)

OpenStreetMap 기여자 데이터는 [ODbL 1.0](https://www.openstreetmap.org/copyright) 조건을 따릅니다. 배경 지도는 OpenFreeMap과 OpenMapTiles를 사용하고, 지자체 시설 데이터는 시설 출처 문서에 표기된 조건을 따릅니다.
