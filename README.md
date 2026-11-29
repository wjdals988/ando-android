# 안도

서울의 CCTV, 가로등·보안등, 경찰관서, 안심벨, 안심지킴이집을 지도에서 찾아보는 Android 앱입니다. 출발지와 목적지를 고르면 일반 도보 경로와 등록 시설을 더 많이 지나는 대안을 예상 시간, 거리, 주변 시설 수로 비교합니다.

## Android에서 실행

Android 8.0(API 26) 이상에서 실행합니다. 개발에는 JDK 17과 Android SDK 36이 필요합니다.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

위치 권한을 허용하면 첫 화면을 현재 위치로 이동합니다. 지도 탭에서 역과 시설을 검색하고, 경로 탭에서 출발지와 목적지를 고릅니다. 더보기에서 지도 연결 상태와 설치 버전의 변경 내역을 확인할 수 있습니다. 새 버전이 있으면 앱 버전에서 GitHub의 APK를 열 수 있습니다. 예를 들어 회기역에서 서울시립대학교까지의 경로를 비교할 수 있습니다.

시설 검색과 도보 경로 계산에는 내장 데이터를 사용합니다. 배경 지도는 OpenFreeMap으로 제공하고, 인증값이 설정된 빌드에서는 네이버 지도를 사용합니다. 온라인 타일을 열 수 없을 때는 서울 오프라인 지도, 시설 목록, 검색과 경로 계산을 사용할 수 있습니다.

## 원본과 데이터

- [2016년 SAFE ROOT 기획 분석](docs/capstone-analysis.md)
- [시설 데이터의 출처, 지원 범위 및 갱신](docs/facility-data.md)
- [도보 경로 산정 방식과 보행망 갱신](docs/routing.md)
- [개인정보처리방침](docs/privacy.md)
- [1.1 디자인 검토](docs/design-review-1.1.md)
- [1.2 디자인 검토](docs/design-review-1.2.md)
- [Android 배포 절차와 검증 항목](docs/release.md)

OpenStreetMap 기여자 데이터는 [ODbL 1.0](https://www.openstreetmap.org/copyright) 조건을 따릅니다. 배경 지도는 OpenFreeMap과 OpenMapTiles를 사용하고, 지자체 시설 데이터는 시설 출처 문서에 표기된 조건을 따릅니다.
