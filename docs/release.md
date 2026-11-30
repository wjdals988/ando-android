# Android 배포

대상은 Android 8.0 이상, target SDK 36이다. JDK 17과 Android SDK Platform 36, Build Tools 36.0.0을 설치한 환경에서 Gradle Wrapper를 실행한다.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:bundleRelease
```

- 설치용 디버그 APK는 `app/build/outputs/apk/debug/app-debug.apk`에 생성된다.
- Play 제출용 AAB는 `app/build/outputs/bundle/release/app-release.aab`에 생성된다.
- Play 업로드 키가 없으면 로컬 AAB는 서명되지 않은 상태로 생성된다. 키를 서버나 저장소에 커밋하지 않는다.

## 버전과 변경 내역

1.6.1의 Android `versionCode`는 11이다. 새 버전은 `app/build.gradle.kts`에서 사용자용 `versionName`과 증가하는 `versionCode`를 지정하고, `SettingsScreen.kt`의 `releaseHistory`에 실제 변경 내역을 한 항목 추가한다. 더보기의 설치 버전 표시에는 빌드의 `VERSION_NAME`을 사용한다. 앱 이름과 아이콘이 바뀌어도 패키지와 설치본 서명 키를 유지하면 기존 앱에서 업데이트할 수 있다.

GitHub에서 `v1.3.0`과 같이 `v`를 붙인 안정 버전 태그로 릴리스를 만들고 `ando-1.3.0.apk`와 같이 버전이 들어간 이름으로 설치 APK를 첨부한다. 기존 설치본과 서명 키가 같은 APK를 사용한다. 더보기는 최신 릴리스의 버전과 APK를 확인한 뒤 설치 버전보다 새로울 때 다운로드를 표시한다. [GitHub Releases](https://github.com/wjdals988/ando-android/releases)

## 네이버 지도 연결

NAVER Cloud Platform의 Maps에서 Mobile Dynamic Map 애플리케이션을 만들고 Android 패키지 이름 `com.wjdals988.saferoot`를 등록한다. Android SDK용 Client ID를 빌드 환경의 `NAVER_MAP_CLIENT_ID`로 설정한다. 플랫폼의 API Secret은 앱에서 사용하지 않는다. Client ID 설정이 비어 있으면 OpenFreeMap 지도로 빌드된다. 네이버 지도 빌드의 결과는 `app/build/naver/outputs/`에 생성된다. 실기기에서 지도 인증 및 타일 표시를 확인한다. [네이버 지도 Android SDK](https://navermaps.github.io/android-map-sdk/guide-en/1.html)

앱의 더보기에서 현재 지도와 연결 상태를 확인할 수 있다. 인증 오류나 초기 로딩 시간 초과가 발생하면 OpenFreeMap 또는 내장 서울 지도로 전환한다.

## 업로드 키로 서명

동일한 Play 앱의 업로드 키를 사용한다. 빌드 환경에서 다음 값을 비밀 변수로 주입하고 `./gradlew :app:bundleRelease`를 실행한다.

| 변수 | 값 |
| --- | --- |
| `GILGYEOT_KEYSTORE_PATH` | 업로드 키 저장소의 절대 경로 |
| `GILGYEOT_KEYSTORE_PASSWORD` | 키 저장소 암호 |
| `GILGYEOT_KEY_ALIAS` | 업로드 키 별칭 |
| `GILGYEOT_KEY_PASSWORD` | 업로드 키 암호 |

Android Build Tools의 `zipalign -c -P 16 -v 4`로 APK 정렬을 검사한다. AAB는 `bundletool dump config --bundle=app-release.aab`에서 `PAGE_ALIGNMENT_16K`를 확인하고, 업로드 서명은 `jarsigner -verify app-release.aab`로 확인한다. Play Console의 내부 테스트 트랙에서 설치한 뒤 휴대폰에서 위치, 타일 로딩, 112 전화 화면을 검증한다. 112 검증은 전화 화면에 번호가 표시된 시점에 종료한다. [Android 16 KB 페이지 크기](https://developer.android.com/guide/practices/page-sizes)

## Play 스토어 항목

스토어 등록에 쓸 512×512 아이콘은 [play-icon.png](play-icon.png)에 있다.

- 개인정보처리방침을 로그인 없이 열리는 주소에 게시한다. 운영자 연락처와 운영 주체를 포함한 정책을 Play Console에 연결하고, 앱의 실제 지도 타일 요청 및 위치 공유 동작에 맞춰 데이터 보안 항목을 작성한다. [Play 데이터 보안](https://support.google.com/googleplay/android-developer/answer/10787469)
- 내부 테스트에서 정확한 위치, 대략 위치, 권한 거부를 각각 검증한다. 시스템 공유 화면을 열고 취소하는 동작과 실제 지도 타일의 통신 실패 상태도 확인한다.
- Play Console에서 해당 계정에 비공개 테스트 조건이 표시되면 요구된 기간과 참여자 수를 충족한다. [개인 개발자 계정의 테스트 요건](https://support.google.com/googleplay/android-developer/answer/14151465)
