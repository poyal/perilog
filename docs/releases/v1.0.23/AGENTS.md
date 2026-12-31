# 페리로그 v1.0.23 검증 기록

**게시 검증 완료** · [이 버전의 사용자 매뉴얼](README.md)

## 검증 대상

- 실행 ID는 `20261231T175645Z-v1.0.23-7511a08`입니다. poyal/perilog 로컬 main 작업 트리 한 곳에서 한 세션이 검증과 게시를 담당했습니다. 별도 표시가 없는 시각은 2026-12-31 UTC 기준입니다. 로컬 검증과 파일 고정은 17:57:25~19:14:56에 진행했으며 1시간 17분 31초가 걸렸습니다.
- 공개 [v1.0.22 APK](https://github.com/poyal/perilog/releases/download/v1.0.22/perilog-1.0.22.apk) 1.0.22(23)의 SHA-256은 `5b15fc51e2b6efe7c4f72ea498fb79142d8faafe954a808d66962f4682fb8eea`입니다. 공개 체크섬과 GitHub 파일 해시에 일치했습니다.
- 새 버전은 `com.poyal.perilog` 1.0.23(24)입니다. 최소 API 30, 대상·컴파일 API 36이며 APK는 arm64-v8a, armeabi-v7a, x86, x86_64를 포함합니다.
- 깨끗한 작업 트리의 `buildCommit`은 `7511a0866c16d54aba00a0c955add9d3437a369f`입니다. 서명 빌드 직후 18:16:15에 APK를 고정하고 같은 파일을 신규 설치와 업데이트에 사용했습니다.
- 빌드 후에는 사용자 문서와 번호가 붙은 화면만 반영했습니다. 허용한 변경은 `README.md`, `docs/화면-안내.md`, `docs/releases/v1.0.23/{README.md,AGENTS.md}`, `docs/screenshots/{25-about-version.png,26-about-version-dark.png,29-about-update-example.png}`입니다.
- Windows 11 x64 빌드 26300, Temurin JDK 17.0.21.1, Gradle Wrapper 9.9.3, AGP 9.5.3, Kotlin 2.4.21, SDK 36, Build Tools 36.0.0, Emulator 37.3.10을 사용했습니다.
- 검증 전용 x86_64 에뮬레이터의 화면은 1080×2340, 440dpi, 메모리 페이지는 4096바이트입니다. API 35는 `perilog_compat_r23a_35` / `emulator-5590`, API 36은 `perilog_compat_r23a_36` / `emulator-5592`입니다. 실제 사용자 자료는 사용하지 않았습니다.

## 검사 결과

아래 표의 최종 명령은 모두 종료 코드 0입니다. 단위와 UI 검사는 소스에서 예상한 이름과 XML의 실행 목록을 비교했습니다. 실패·오류·생략·누락은 모두 0건입니다.

| UTC | 명령 및 범위 | 확인 결과 |
| --- | --- | --- |
| 17:57~18:16 | `gradlew.bat clean :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease -PcaptureScreenshots` | 25개 클래스 294/294 통과. Room RepositoryTest는 API 30·31·35에서 각각 28개 통과. 디버그·검사용·서명 APK 생성 |
| 18:03 | `python3 -m unittest discover -s scripts/tests -v` | 호스트 검사 37/37 통과 |
| 18:16 | `gradlew.bat :app:lintVitalRelease -PcaptureScreenshots` | 전체 Lint와 별도로 필수 작업 실행. 오류 0건. 고정 APK와 빌드 원본이 동일 |
| 18:16 | `apksigner verify --verbose --print-certs`, `aapt dump badging`, `python3 scripts/check-apk-pages.py` | 두 APK의 서명·패키지·버전 확인. 후보의 ZIP 정렬과 64비트 라이브러리 4개 통과 |
| 18:18~19:01 | `python3 scripts/test-compatibility.py --api 35 --suite full --profile all` | 14개 클래스, 1.0배 125/125 및 1.5배 125/125 통과 |
| 19:01~19:02 | `python3 scripts/test-process-restore.py` | 실제 PID 13831 종료 후 14595에서 미저장 품목 폼 복원과 버리기 확인 |
| 19:02~19:03 | `DocumentationCapture#captureReleaseInformation`, `UpdateCapture#availableVersionIgnoresPreviousDownload` | 두 검사 통과. 25·26·29번 화면 확인. 1.0.24는 업데이트 화면 설명용 응답 |
| 19:03~19:07 | `python3 scripts/test-compatibility-system.py --previous-apk … --apk …` | 공개 APK 설치 후 후보를 `adb install -r`로 덮어 설치. 설치 파일 해시 대조를 포함한 보존·백업 검사 8개 통과 |
| 19:08~19:11 | `python3 scripts/test-compatibility.py --api 36 --suite input-rotation --profile all` | 입력·키보드·가로 회전·저장 버튼·하단 탭 회귀 검사. 1.0배 11/11 및 1.5배 11/11 통과 |
| 19:12~19:14 | 전용 기기에서 일회성 `fresh2.py`로 `adb install`과 UIAutomator 조작 | 설치 파일 해시 일치. 평균저류시간 한 번 선택 후 시간 칸에 자동 초점과 숫자 키보드 확인. 1시간 35분 저장·재시작·다시 열기, DB 95분·저장 상태·무결성, 재고·설정 확인 |

신규 설치 첫 시도(19:11:54~19:12:35, 종료 코드 1)는 홈의 어제 기록 카드 아래로 스크롤하지 않아 화면 밖의 오늘 기록 버튼을 찾지 못했습니다. 화면 계층과 홈 소스를 확인하고 검사 도구에 스크롤을 추가했습니다. 해당 전용 기기에서만 시험 설치본을 제거한 뒤 같은 해시의 APK로 신규 설치부터 다시 확인했습니다.

Lint 오류는 양쪽 모두 0건이며 경고는 디버그 54건, 출시용 55건입니다. 공통 경고는 GradleDependency 13, UnusedAttribute 9, SmallSp 7, UseCompatTextViewDrawableXml 6, NestedWeights 6, NewerVersionAvailable 4, InlinedApi 2, UseKtx 2, OldTargetApi·AppBundleLocaleChanges·AndroidGradlePluginVersion·ModifierParameter·ObsoleteSdkInt 각 1건입니다. 출시용에는 MonochromeLauncherIcon 1건이 더 있습니다.

## 기존 데이터 보존

- 가상 자료로 Android 시스템 파일 선택기를 통해 가져오기와 백업 폴더 연결을 진행했습니다. 업데이트 전후 DB 버전은 10, 무결성은 `ok`이며 19개 테이블의 19행, 185개 필드와 ID가 일치했습니다. 스키마 변환은 없습니다.
- 필수 9개 테이블은 양쪽 모두 products 2, templates 1, treatments 4, usages 2, receipts 1, counts 1, audit 1, drafts 2, settings 1행입니다. 비활성 물품, 삭제한 기록의 취소된 사용 내역, 미저장·수정 초안, 변경한 알림 시각과 백업 설정을 포함합니다.
- 기계투석 제수량 -120과 초기배액량 0, 추가투석 mL 미입력·0g·2kg, 과거 계산 기준 1700mL와 현재 2000mL를 대조했습니다. 재고는 실사 15개에서 사용 2개를 뺀 13개로 양쪽 화면에서 같았습니다.
- 앱 UID 10211과 최초 설치 시각 2027-01-01 04:03:28(기기 현지 시각)이 유지됐습니다. DataStore 6개 키의 값과 보호 백업 1개의 해시도 같았습니다. 알림 권한의 거절·허용·철회·재허용, 업데이트 후 허용 상태와 폴더 읽기·쓰기 권한을 확인했습니다.
- 기존 자동 백업 1개의 해시가 유지됐고, 폴더를 다시 선택하지 않고 같은 폴더에 새 백업 1개를 생성했습니다. 자동 백업과 수동 전체 내보내기 JSON은 내보낸 시각만 제외하고 일치했습니다. 보관 개수 제한, 별도 파일 보존, 폴더 사용 불가 후 재시도도 통과했습니다.

## 배포 파일

구버전과 후보 모두 기존 인증서 SHA-256 `79adbeead4f7fbc2a5bf99219ee2fdd909f14eb18817c2b4f6139edbce0937dd`가 일치했습니다. 화면 ZIP에는 매뉴얼과 화면 안내에서 참조한 번호 있는 PNG 103개만 넣어 파일명·CRC·전체 원본 바이트를 확인했습니다. 체크섬은 APK와 ZIP을 가리키는 두 줄입니다.

| dist 파일 | 바이트 | SHA-256 |
| --- | ---: | --- |
| perilog-1.0.23.apk | 20,625,923 | `1623a8faf5de6d1823666ae184d17bc2f4843e57a50094263d92553eb95842cd` |
| perilog-1.0.23-screenshots.zip | 17,337,452 | `ee329463a77de73aeb5dde7f0f49933a33ce5f013f7053cb88d43cb3dd36e786` |
| perilog-1.0.23.sha256 | 182 | `2a155dd24e23484e580745ed831025934f5ff0c89a8c614b2713ff20b6aeec31` |

## 게시 검증

- 19:17:38에 푸시를 시작해 19:19:20에 공개 파일 확인을 마쳤습니다. 총 1분 42초가 걸렸습니다. [게시 워크플로 53023991633](https://github.com/poyal/perilog/actions/runs/53023991633)은 19:17:54~19:18:41에 실행돼 47초 만에 성공했습니다.
- 원격 main의 기준 커밋은 `67fdd226ee2a22b446977d6de5c99cedec5c93ef`였습니다. 푸시 직전에 중복 태그·배포 브랜치·릴리즈·초안과 진행 중인 게시 작업이 없음을 확인했습니다.
- `buildCommit`의 바로 다음 커밋인 `sourceCommit`은 `e15673038aaaade5c14601ecb742540f5245c257`입니다. 두 커밋 간 차이는 위에 적은 문서와 화면 7개뿐입니다.
- `releaseCommit`은 `5cfcb8400d2e86c1e1da7e1f068ef39f04498a2c`이며 단일 부모는 `sourceCommit`입니다. `.release/`에 위 표의 세 파일만 추가했고 Git에 저장한 바이트를 원본과 비교했습니다. main과 주석 태그만 함께 푸시했습니다.
- 원격 `v1.0.23` 태그 객체는 `1456f9e00d34d6acd334103d88e20a9cb8015816`이고 해석한 커밋은 `releaseCommit`과 같습니다. 이 게시 결과는 태그를 유지한 채 main에 후속 문서 커밋으로 기록했습니다.
- [GitHub 릴리즈](https://github.com/poyal/perilog/releases/tag/v1.0.23)는 19:18:38에 정식 최신 버전으로 공개됐습니다. 자동 생성된 변경 내역 링크를 유지하고 한국어 안내를 추가한 뒤 본문을 다시 읽어 확인했습니다.
- 워크플로에서 첨부 파일을 재다운로드해 검증했고, 공개 후 별도로 세 파일의 이름·크기·GitHub SHA-256과 공개 URL에서 내려받은 모든 바이트를 로컬 원본과 대조했습니다. 체크섬의 두 항목과 ZIP 무결성, PNG 103개의 이름 및 내용이 모두 일치했습니다. 공개 APK의 서명, 앱 ID, 버전 1.0.23(24)도 원본과 일치했습니다.

## 검사 근거

경로는 실행 ID 전용 폴더 기준입니다. 단위 XML은 파일명순으로 연결했고 각 API의 UI XML은 두 글씨 크기에서 같은 결과 목록을 확인했습니다. 작업용 원본은 정리 대상입니다.

| 검사 파일 | SHA-256 |
| --- | --- |
| `unit/TEST-*.xml` 25개 결합 | `528025f4840ee8333a03f16c8ee41dc50fb93d5526d078d0b944ec172b073ca0` |
| `api35/{normal,large}/tests.xml` 각각 | `6f4291e43d0714e02f900972b0225b45138ad6ef0bb53c07661fd7903a37fdcc` |
| `api36/{normal,large}/tests.xml` 각각 | `76b9a1282a36d7a93172d0e36157939a4fe7cd65a467cd0836067af0cadd1937` |
| `source.log` | `38961a32df46204154a3c4e04ff7187b8c81cd07d71aa8002e4c4fea21a92836` |
| `build.log` | `8d9c2a32d34c9eb8ad0ee6b45ed1445cff70cf391b8088c88f978f57ef6da931` |
| `vital.log` | `56f007ba3aacde39fe0394260a01ec348243ff230b854da49d44c359981c6352` |
| `host-tests.log` | `0a4d5a78d1ffbd3914c07e7470e9543ff817e30340b8fc14c6551bf2864b9343` |
| `lint-results-debug.xml` | `15f150c03f516fe0424076400c2572404990fdfb3c9f2f03304c22076fc390a8` |
| `lint-results-release.xml` | `a2a4e69d7c9fe8e97e7a45c63147ad59bbae26f7f946d0ed90152e10121da43d` |
| `page-alignment.json` | `f8380f67915c3a11ebd59988faf36cacb4729a5d72cb96188ba484913d6fc615` |
| `candidate-signer.log` | `1d6440ed802a34c39c1f41cb6a0479dacdd52f3366dfdc7da1bb8d42992fc8c3` |
| `old-signer.log` | `1d6440ed802a34c39c1f41cb6a0479dacdd52f3366dfdc7da1bb8d42992fc8c3` |
| `candidate-badging.log` | `59fa59e2cb5f8b56c8515ec4285bed47c717906d33d51706fa3dacc36980a309` |
| `api35/result.json` | `7814b336b51ec5239141105a0b5643bf684deeaf9a361cdea61b3f74ac790bed` |
| `api36/result.json` | `84d16f0ab0f2c6844114fb281c7c8c0e4a6983243f972eeaafc8bbb08dc97f3d` |
| `process/result.txt` | `d0e45da44ac7bf4c3547dd2ffc3ed3825ab2c66845d8ae72ffb92870644e9730` |
| `upgrade/result.json` | `b5504a4e9c908c0235f8df1b319107eb4fedd5b27529460b121760647cf7c3ff` |
| `upgrade/before/snapshot.json` | `a4ec900f5054303137007936769468894a5bd283aba8eb76c7ec9f4a7d13ac40` |
| `upgrade/after/snapshot.json` | `a4ec900f5054303137007936769468894a5bd283aba8eb76c7ec9f4a7d13ac40` |
| `fresh2/result.json` | `89c168792747fe8f90e21afd00549fd77f833263a9f11151531ad2fbba41e681` |
| `fresh2/ime.txt` | `8ac7f28fd54041776427eab38cbca895c5014820dd5723514eb4832547f1b1df` |
| `public-signer.log` | `1d6440ed802a34c39c1f41cb6a0479dacdd52f3366dfdc7da1bb8d42992fc8c3` |
| `public-badging.log` | `59fa59e2cb5f8b56c8515ec4285bed47c717906d33d51706fa3dacc36980a309` |

## 별도 확인 범위

최소 SDK·OS 호환 동작, 앱 업데이트 기능, 게시 스크립트에는 변경이 없습니다. 원격 Android 진단을 실행할 사유가 없어 로컬에서 검사했습니다. API 30·31은 Robolectric으로 확인했습니다. Android 11·12 실제 설치, 16KB 페이지 기기 실행, Galaxy Z 플립7의 접기·펼치기, 삼성 키보드와 파일 선택기, 생체 인증 및 장시간 절전 동작은 실기기에서 확인하지 않았습니다.
