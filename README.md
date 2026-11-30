<p align="center">
  <img src="docs/play-icon.png" width="88" height="88" alt="안도 앱 아이콘">
</p>

<h1 align="center">안도</h1>
<p align="center"><strong>서울의 안전시설을 살펴보고, 걸어갈 길을 고르세요.</strong></p>
<p align="center">
  <a href="https://github.com/wjdals988/ando-android/releases/latest"><strong>최신 APK 받기</strong></a>
  · <a href="#사용-방법">사용 방법</a>
  · <a href="#개발">개발</a>
</p>
<p align="center">Android 8.0 이상 · 서울 전역 · 로그인 없이 사용</p>

<p align="center">
  <img src="docs/screenshots/ando-map.webp" width="225" alt="서울시청 주변 안전시설 지도. 하단에 거리 눈금과 주변 시설 개수가 보인다.">
  <img src="docs/screenshots/ando-planner.webp" width="225" alt="목적지와 내 위치를 확인하는 도보 경로 화면. 위에는 지도, 아래에는 장소 입력과 경로 비교 버튼이 있다.">
  <img src="docs/screenshots/ando-route.webp" width="225" alt="일반 도보 경로와 시설이 더 많은 경로를 지도와 하단 카드에서 함께 비교하는 화면.">
</p>

## 사용 방법

| 탭 | 할 수 있는 일 |
| --- | --- |
| **지도** | 장소를 검색하거나 지도에서 고르세요. CCTV, 가로등·보안등, 경찰관서, 안심벨, 안심지킴이집을 유형별로 켜고 끌 수 있어요. 주변 시설은 300m·800m·1.5km 반경으로 좁혀 볼 수 있어요. 저장한 장소는 직접 붙인 이름으로도 검색할 수 있습니다. 위치 권한을 허용하면 내 위치에서 시작합니다. |
| **경로** | 지도를 보면서 하단에서 목적지 상호명이나 장소를 검색하거나, 지도에서 직접 고르세요. 출발지는 내 위치로 시작합니다. 다른 출발지를 지정하거나 두 지점을 맞바꿀 수 있어요. 등록 시설을 더 많이 지나는 대안이 있으면 일반 경로와 시간·거리·시설 수 차이를 비교합니다. 지도를 옮긴 뒤에는 **경로 전체 보기**로 돌아갈 수 있어요. |
| **더보기** | 지도 연결 상태와 설치 버전의 변경 내역을 볼 수 있어요. **앱 버전**에 빨간 점이 표시되면 새 APK를 열 수 있습니다. |

**설치** · 최신 릴리스의 **Assets**에서 `ando-버전.apk`를 내려받아 Android에서 열면 됩니다. 이미 안도가 설치되어 있으면 같은 앱에 업데이트를 설치합니다. [GitHub Releases](https://github.com/wjdals988/ando-android/releases/latest)

**공유와 도움** · 지도에서 **내 위치 공유**를 누르면 Android 공유 메뉴가 열립니다. **112**는 시스템 전화 앱에 번호를 띄웁니다. [개인정보처리방침](docs/privacy.md)

## 데이터와 지도

- **시설 42,686곳과 장소명 77,570건**을 기기에 포함합니다. 지도 연결이 끊겨도 서울 내장 지도, 장소 검색, 도보 경로를 이용할 수 있어요. [시설 데이터 출처](docs/facility-data.md)
- 경로의 **등록 시설 수**는 보행로에서 25m 이내인 시설을 집계합니다. 시설 이용 여부와 가로등 점등 상태는 현장에서 확인하세요. [경로 비교 기준](docs/routing.md)
- 기본 배경 지도는 **OpenFreeMap**입니다. NAVER Cloud Client ID를 설정한 별도 빌드에서는 네이버 지도를 사용할 수 있어요. [지도 구성](docs/release.md#네이버-지도-연결) · [OpenStreetMap 저작권](https://www.openstreetmap.org/copyright)

## 개발

Kotlin · Jetpack Compose · Android SDK 36. 빌드에는 JDK 17과 Android SDK Platform 36, Build Tools 36.0.0이 필요합니다.

```sh
git clone https://github.com/wjdals988/ando-android.git
cd ando-android
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[앱 시작 화면](docs/screenshots/ando-start.webp) · [1.7 디자인과 사용성 점검표](docs/design-review-1.7.md) · [Android 빌드와 배포](docs/release.md) · [2016년 SAFE ROOT 기획 분석](docs/capstone-analysis.md)
