# v1.0.22 최종 검증 요약

## 출처와 환경

- `poyal/perilog`의 Windows 로컬 작업 폴더에서 실행 `20261220T072955Z-v1.0.22-df01aed` 하나로 검증했습니다. 빌드 커밋 `df01aed64138e9143ef0064b05a00cadaf40ed0f`에서 작업 트리가 깨끗함을 확인하고 clean 빌드를 실행했습니다.
- 버전은 1.0.22(23), 앱 ID는 `com.poyal.perilog`, 최소 API 30, 대상 API 36, DB 스키마 10입니다. APK에 포함한 ABI는 arm64-v8a, armeabi-v7a, x86, x86_64입니다.
- Windows x86_64, JDK 17, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, Android SDK 36과 Build Tools 36.0.0을 사용했습니다. 검증용 기기는 `perilog_compat_r22a_35`(emulator-5590), `perilog_compat_r22a_36`(emulator-5592)이며 모두 x86_64, 1080×2340px, 440dpi입니다.
- 전체 로컬 검증은 2026-12-20 07:30:24 UTC부터 2026-12-20 09:07:48 UTC까지 5,844초 동안 진행했습니다.
- [직전 정식판 v1.0.21 APK](https://github.com/poyal/perilog/releases/download/v1.0.21/perilog-1.0.21.apk)의 공개 체크섬과 SHA-256 `e61bbac7989ad24351892b914bfc2e1b51bd97c3ecfbd570be6db9afe74cd9c4`을 대조했습니다. 두 APK의 서명 인증서 SHA-256은 `79adbeead4f7fbc2a5bf99219ee2fdd909f14eb18817c2b4f6139edbce0937dd`로 같습니다.

## 필수 검사

| 검사 | 결과 |
| --- | --- |
| 전체 단위·저장소 | 25개 클래스에서 SDK별 실행 목록과 소스를 대조해 294개 통과. Room API 30·31·35 포함 |
| 빌드·정적 검사 | Debug·AndroidTest·서명 Release 빌드 성공. Debug·Release Lint 오류 0, 경고 각 54개와 55개. 별도 `lintVitalRelease` 성공 |
| API 35 전체 화면 · 기본 글씨 | 125개 통과 · 1372.88초 |
| API 35 전체 화면 · 1.5배 글씨 | 125개 통과 · 1329.97초 |
| API 36 입력·회전 · 기본 글씨 | 11개 통과 · 167.48초 |
| API 36 입력·회전 · 1.5배 글씨 | 11개 통과 · 152.42초 |
| 실제 프로세스 복구 | API 35에서 PID 13538 종료 후 새 PID 14389에서 미저장 품목 입력 복구 및 버리기 확인 |
| 신규 설치 | API 36에서 서명 APK를 설치해 가상 기록을 저장하고 재시작했습니다. 몸무게 62,600g, 혈압 89/65, 낮음 표시, 상세 범위와 초기값, 재고·설정 진입을 확인했습니다. |
| 덮어 설치 | API 35에서 정식 v1.0.21 위에 같은 인증서의 후보 APK를 삭제 없이 설치했습니다. 아래 데이터와 권한을 대조하고 설치된 바이트를 확인했습니다. |
| 기타 | 호스트 테스트 37개, UI 버튼 규칙, 앱 내 안내 이미지 56장, APK 및 64비트 라이브러리 4개의 16KB 정렬 검사 통과 |

단위·화면 검사에서 최종 실패·오류·생략·누락은 모두 0건입니다. 전체 Lint를 함께 지정한 빌드에서 별도 필수 Lint 작업이 생략되어, 같은 커밋에서 해당 작업을 명시적으로 실행한 뒤 고정 APK 해시를 대조했습니다.

신규 설치 자동 조작의 첫 시도는 같은 줄의 수축기·이완기 입력칸을 구별하지 못했고, 두 번째 시도는 앱을 다시 열 때 어제 기록 카드 아래로 내려간 오늘의 혈압 표시를 찾지 못했습니다. 시험 도구에서 각 칸의 접근성 이름과 위치를 확인하고 오늘의 기록으로 스크롤하도록 수정했습니다. 같은 고정 APK로 빈 시험 기기에 설치하는 단계부터 재확인했습니다.

두 빌드에 공통인 Lint 경고는 AndroidGradlePluginVersion 1 · AppBundleLocaleChanges 1 · GradleDependency 13 · InlinedApi 2 · ModifierParameter 1 · NestedWeights 6 · NewerVersionAvailable 4 · ObsoleteSdkInt 1 · OldTargetApi 1 · SmallSp 7 · UnusedAttribute 9 · UseCompatTextViewDrawableXml 6 · UseKtx 2입니다. 릴리즈에는 MonochromeLauncherIcon 1건이 추가됩니다.

## 업데이트 전후 비교

- DB 무결성은 전후 모두 `ok`이며 버전은 10입니다. UID 10211와 최초 설치 시각 2026-12-20 17:40:06이 유지됐습니다. 전체 19개 테이블에서 19행의 ID 및 필드 185개를 대조했습니다.
- 데이터가 있는 테이블의 전후 수량은 같습니다. appointments 1행 · audit 1행 · calendar_device_state 1행 · contacts 1행 · counts 1행 · departments 1행 · drafts 2행 · products 2행 · receipts 1행 · settings 1행 · templates 1행 · treatments 4행 · usages 2행
- 가상 자료에는 기계·추가투석, 음수·0·미입력, mL·g·kg, 과거 계산 기준, 취소·삭제 이력, 비활성 물품, 미저장·수정 초안, 변경한 설정을 넣었습니다. 재고 13개와 DB의 원래 설정 문자열이 유지됐습니다.
- 자동 백업과 수동 내보내기의 JSON을 비교했습니다. 내보낸 시각을 제외하고 새로 추가된 `preferences.vitality`의 초기값(`personal=null`, `comparison=WEEK`)만 예상값에 반영했습니다. 기존 DataStore 키에서 갱신 대상인 `appUpdate`를 구분하고 내부 보호 백업도 대조했습니다.
- 알림 권한과 실제 파일 선택기의 폴더 읽기·쓰기 권한이 유지됐고, 다시 선택하지 않고 같은 폴더에 새 백업을 만들었습니다. 기존 백업 보존과 보관 개수, 다른 파일 보호를 확인했습니다.

## 실행 근거

아래 검사는 각 명령의 종료 코드가 0임을 확인했습니다. 시각은 UTC입니다.

| 명령 또는 검사 | 시각 |
| --- | --- |
| `gradlew.bat clean :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease -PcaptureScreenshots` | 2026-12-20 07:30:55 UTC부터 07:51:04까지 |
| `scripts/test-compatibility.py --api 35 --suite full --profile all` | 2026-12-20 07:52:56 UTC부터 08:38:23까지 |
| `scripts/test-compatibility.py --api 36 --suite input-rotation --profile all` | 2026-12-20 08:52:01 UTC부터 08:57:36까지 |
| `scripts/test-process-restore.py` | 2026-12-20 08:38:23 UTC부터 08:39:57까지 |
| `scripts/test-compatibility-system.py --previous-apk` | 2026-12-20 08:39:57 UTC부터 08:45:00까지 |
| 서명 앱 신규 설치·화면 조작·재시작 후 DB 대조 | 2026-12-20 09:01:25 UTC부터 09:03:26까지 |
| `gradlew.bat :app:lintVitalRelease -PcaptureScreenshots` | 2026-12-20 09:06:59 UTC부터 09:07:39까지 |

설치 시험은 검증 전용 기기에서만 진행했습니다. 원격 Android 진단은 실행하지 않았습니다. 최소 SDK와 OS 호환 동작은 바뀌지 않아 API 30 실설치는 별도 검사하지 않았습니다. Galaxy Z 플립7 실물의 접기·펼치기, 삼성 키보드·파일 선택기, 생체 인증 및 장시간 절전은 실기기 확인 범위로 남습니다.

| 결과 파일 | SHA-256 |
| --- | --- |
| `unit-lint.json` | `42862f94f1f98ecd901f37f8dd7e3bcd6106a71e0d06ab02086a1fd11e3165f9` |
| `page-alignment.json` | `e914596aa83a55c0f33d79d1c0b9619ffdd88cc7ae6e6a15f12b32a9b1758785` |
| `process/result.txt` | `a1f7024f4cf87e5a91f3d45a7a3d98e69ef9a9c70c38ade3e2efe823129c1e9b` |
| `upgrade/result.json` | `6fb93c2714464f650cc2224be6ab5cf805960afdede5aa02d3d87f46257d3fc8` |
| `fresh-final/result.json` | `05ce3acadc57f9657567b8e6cf977ae98dc21d2fef512c2cd24a1d7b03a1906a` |
| `local-sign.log` | `69822edd3b562e3e6f57f127a14225d7ce29a21869937b8e2b8f4f77da20d7e2` |
| `host.log` | `3c1d8efc3364355124d9865997a64caf60302f8d1464914f753b97cfba5bc9db` |
| `vital.log` | `9d70082c48bcba86cf2d7513bd949e1cd2b36212dae3f213404a629325ff5e96` |
| `api35/normal/tests.xml` | `6f4291e43d0714e02f900972b0225b45138ad6ef0bb53c07661fd7903a37fdcc` |
| `api35/large/tests.xml` | `6f4291e43d0714e02f900972b0225b45138ad6ef0bb53c07661fd7903a37fdcc` |
| `api36/normal/tests.xml` | `76b9a1282a36d7a93172d0e36157939a4fe7cd65a467cd0836067af0cadd1937` |
| `api36/large/tests.xml` | `76b9a1282a36d7a93172d0e36157939a4fe7cd65a467cd0836067af0cadd1937` |

## 고정 배포 파일

매뉴얼과 화면 안내에 연결한 PNG 103장을 ZIP의 파일 이름·개수·무결성 및 원본 바이트와 대조했습니다. 체크섬 파일은 APK와 ZIP 두 항목입니다.

| 파일 | 바이트 | SHA-256 |
| --- | ---: | --- |
| `perilog-1.0.22.apk` | 20,596,451 | `5b15fc51e2b6efe7c4f72ea498fb79142d8faafe954a808d66962f4682fb8eea` |
| `perilog-1.0.22-screenshots.zip` | 17,283,011 | `6c28ca7b307c7b9e433d211da265562f2f17f1906202c0fc6040f02227900e96` |
| `perilog-1.0.22.sha256` | 182 | `aa5a1b70ab8db61051172dfc651ee24456512e5cd89797a5a254b34ef50714b9` |

## 게시 검증

- 최종 소스 커밋은 `afc98aa59a8392ecfdabdd633c3fd1c455c6dce9`입니다. 빌드 커밋 이후 앱 코드·검사·빌드 설정은 그대로 유지했고, 아래 문서와 화면만 갱신했습니다.
- 배포 커밋 `51ad6db9bf0a46a73dbfb1d5ca16433e8de86017`의 유일한 부모는 위 소스 커밋입니다. 차이는 `.release/` 아래 APK, 화면 ZIP, 체크섬 세 파일 추가뿐입니다. 원격 주석 태그 `v1.0.22`를 해석한 결과도 이 배포 커밋과 일치했습니다.
- 같은 버전의 태그·릴리즈·초안·별도 배포 브랜치와 진행 중인 다른 게시 작업이 없는지 확인하고 main과 태그를 푸시했습니다. [게시 워크플로](https://github.com/poyal/perilog/actions/runs/50605812276)에서 세 파일을 검사해 재빌드 없이 [정식 릴리즈](https://github.com/poyal/perilog/releases/tag/v1.0.22)로 공개했습니다.
- 공개 시각은 2026-12-20 09:09:58 UTC입니다. 2026-12-20 09:10:28 UTC에 공개 URL에서 세 파일을 다시 내려받아 크기, SHA-256, 바이트를 모두 대조했습니다. 공개 APK의 앱 ID·서명·버전, 체크섬 두 항목과 ZIP 내부의 PNG 103장도 고정 원본과 일치했습니다. 푸시 시작부터 대조 완료까지 63초가 걸렸습니다.

### 빌드 커밋 이후 최종 소스까지 바뀐 파일

- `README.md`
- `docs/releases/v1.0.22/AGENTS.md`
- `docs/releases/v1.0.22/README.md`
- `docs/screenshots/01-home-today.png`
- `docs/screenshots/02-vital-input.png`
- `docs/screenshots/100-pressure-detail.png`
- `docs/screenshots/101-vital-settings.png`
- `docs/screenshots/102-pressure-range.png`
- `docs/screenshots/103-pressure-home.png`
- `docs/screenshots/104-pressure-preview.png`
- `docs/screenshots/105-pressure-dark.png`
- `docs/screenshots/106-measurements.png`
- `docs/screenshots/18-settings-general.png`
- `docs/screenshots/25-about-version.png`
- `docs/screenshots/26-about-version-dark.png`
- `docs/screenshots/29-about-update-example.png`
- `docs/screenshots/45-statistics-vitals.png`
- `docs/screenshots/85-settings-treatment.png`
- `docs/screenshots/92-vital-summary.png`
- `docs/screenshots/97-yesterday-vitals.png`
- `docs/screenshots/98-vital-switch.png`
- `docs/화면-안내.md`
