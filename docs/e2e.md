# 자동 E2E 테스트

실제 앱의 Compose 화면을 누르고 입력한 뒤 Room에 저장된 결과와 재고 잔량을 확인합니다. 외부 API·가짜 서버는 사용하지 않습니다. 테스트 자료는 개발용 패키지 `com.poyal.perilog.debug`에만 넣습니다.

릴리즈 검증에서는 [운영 가이드](release.md)의 API·글씨 배율·예상 테스트 목록·실패/생략 기준을 적용합니다. 이 문서의 부분 검사 명령은 전체 릴리즈 검사를 대신하지 않습니다. 서명 APK 신규 설치·업데이트 데이터 보존 검사는 별도로 수행합니다.

## 실행

개발용 에뮬레이터와 JDK 17, Android SDK 36을 준비합니다. `.tools/`의 로컬 도구가 있으면 빌드 스크립트가 우선 사용합니다.

```sh
# 계산·재고·백업 규칙 및 Android 정적 검사
./scripts/build.sh :app:testDebugUnitTest :app:lintDebug

# 기본 글씨 / 글씨 1.5배 / 두 가지 모두
PERILOG_SERIAL=emulator-5554 ./scripts/test-e2e.sh normal
PERILOG_SERIAL=emulator-5554 ./scripts/test-e2e.sh large
PERILOG_SERIAL=emulator-5554 ./scripts/test-e2e.sh all

# 실제 백그라운드 프로세스 종료 후 미저장 입력 복구
PERILOG_SERIAL=emulator-5554 ./scripts/test-process-restore.py
```

스크립트는 개인 기기 연결을 거부하고 `emulator-*`만 허용합니다. 실행마다 개발용 앱 자료를 초기화하고 비행기 모드를 켭니다. 가상 하드웨어 키보드가 연결돼 있어도 화면 키보드를 표시하도록 설정합니다. 화면을 깨우고 기본 잠금 화면을 해제하며 검사 중에는 화면이 꺼지지 않게 합니다. 종료 시 원래 글자 크기·비행기 모드·키보드·화면 시간 제한·충전 중 화면 유지 설정을 복구합니다. 사용 중인 개발용 자료가 있으면 먼저 별도 보관하세요. 테스트 실행 중 에뮬레이터를 직접 조작하거나 다른 앱을 실행하지 않습니다.

## 검증 범위

### 사용자 시나리오 목록

각 행은 합성 자료로 시작합니다. 같은 시나리오에서 조회 화면과 저장소의 수량·식별자를 함께 확인합니다. 메서드 이름으로 소스와 실행 결과를 찾을 수 있습니다. 클래스 단위로 적은 항목은 해당 클래스의 전체 검사를 사용합니다.

| 시작 상태와 사용자 동작 | 확인할 화면과 저장 결과 | 검사 |
| --- | --- | --- |
| 첫 설치 후 홈·설정·빈 재고에서 품목과 사용 구성 등록, 일괄 입고·수정·취소 | 품목과 구성의 색·수량, 입고 ID, 현재 잔량, 저장 전 재고 불변 | `productAndBulkReceiptCanBeCreatedEditedAndCancelled`, `productColorFollowsItsIdInManagementChooserAndSelectedChips`, `unsavedTemplateAndReceiptSurviveRecreationWithoutMovingStock` |
| 기계투석에 아침 측정값과 구성 입력, 저녁 배액·제수량 입력, 추가투석 기록 | 총 제수량 900mL, 잔량 10→8→6EA, 두 기록의 종류·사용 내역 | `machineEntryAndAdditionalUseWorkOffline`, `manualTreatmentAlsoRequiresExplicitSave` |
| 혈압 한쪽·미입력·0, 소수·음수, 평균저류시간 오류 수정 | 입력 필드 독립, 유효한 값만 저장, 과거 기준으로 계산 | `bloodPressureFieldsStayIndependentForSavedRecords`, `TemporalControlsTest`, `RulesTest` |
| 어제·과거·미래 날짜 선택, 복수 기록·구형 초안 중 선택, 저장 실패 후 재시도 | 날짜·종류·ID와 재고 보존, 저장·버리기·계속 입력의 서로 다른 결과 | `dateSwitchSaveDiscardAndContinueKeepEachRecordAndStockSeparate`, `dateSwitchSaveFailureKeepsOriginalDateInputAndDestination`, `dateSwitchLoadsLegacyDraftButPrefersSavedRecordWithSameId` |
| 작성 중 도움말·회전·백그라운드 종료 뒤 복귀 | 입력·선택 복구, 저장 전에 재고가 줄지 않음 | `typedDraftSurvivesActivityRecreationRotationAndDoesNotConsumeStock`, `scripts/test-process-restore.py` |
| 저장 버튼 연속 탭 → 삭제 → 되돌리기 → 백업·복원·재진입 | 원래 기록과 사용 행 각 1개, 동일 ID, 재고 8→10→8EA | `doubleTapSaveThenBackupAndRestoreKeepsOneUsageAndItsOriginalId` |
| 목록·달력·전체화면 표의 날짜·종류·상태 필터, 확대와 선택한 기록 편집 | 필터 유지, 1,000행 이동, 오래된 기록과 재고 이력에서 같은 원본 ID 열기 | `deepRecordAndStockHistoryRowsOpenTheSameTreatment`, `recordTableFiltersPeriodAndKeepsSelectionAfterEditing`, `spreadsheetZoomPinchFrozenHeadersAndThousandRows`, `rangePickerCancelApplyAndRestoreAcrossAllThreeScreens` |
| 1년·5년·10년을 넘겨 기록한 뒤 오래된 날짜로 이동하고 백업·복원 | 기록 목록·재고 이력·첫 3일로 제한한 표에서 같은 원본 ID 열기, 월별 입고·사용·과거 잔량과 현재 잔량 보존 | `LongHistoryFlowTest`의 `oneYearOfMixedRecords`, `fiveYearsOfMixedRecords`, `tenYearsOfMixedRecords` |
| 통계 기간·표시 방식 변경, 결측·하루 복수 기록, 값 선택 후 기록 열기 | 결측을 제외한 평균과 단위, 선택한 원본 기록으로 이동 | `statisticsUseTotalUfAndExcludeMissingValuesFromAverage`, `statisticsSelectionSurvivesOpeningARecord`, `ChartTableTest` |
| 실사·손실·추가·조정 취소, 긴 품목명을 가진 통합 이력 조회 | 사유·수량·과거 잔량·필터 복구, 품목명과 EA 구분 | `stockMenuCanAdjustWithReasonCancelAndSetObservedQuantity`, `stockHistoryFiltersAllEventsAndSurvivesReceiptEditingAndRecreation`, `longStockItemNameAndQuantityRemainReadableInHistory` |
| 방문 전 부족 예측 → 주간 구성·직접 수량 요청 → 일부 품목만 분할 입고 → 수정·취소 | 예상 부족일, 수동 조정값, 요청 잔량·실제 입고량 일치 | `StockForecastFlowTest`, `ReplenishmentFlowTest`, `ReplenishmentRepositoryTest` |
| 진료과·개별 치료 항목·연락처 등록, 복수 시간 예약·다음 예약·삭제 | 홈과 일정의 시간·순서, 전화·문자 허용에 맞는 연결 방법 | `AppointmentFlowTest`, `ContactIntentTest`, `contactOrderPersistsOnlyOnSaveAndSurvivesHelpAndRecreation` |
| 캘린더 허용·거부·권한 철회·재연결, 외부에서 이벤트 변경 | 앱 예약·무관한 일정 보존, 중복 없는 재시도 | `CalendarFlowTest`, 별도 `CalendarPermissionFlowTest`, `CalendarSyncTest`, `GoogleCalendarTest` |
| 홈 위젯 추가·확대·축소, 어제 기록이나 삭제된 예약 누르기 | 표시한 날짜·예약으로 이동, 삭제된 예약은 목록, 편집 중 이탈 확인 | `WidgetFlowTest`, `scripts/test-widget-isolation.py` |
| 표시·색상·계산 기준·알림·앱 잠금·화면 보호 변경, 재진입·인증 취소 | 화면별 독립 저장, OS 권한과 알림 채널 유지, 잠금 정책과 기록 노출 방지 | `SettingsFlowTest`, `ReminderTest`, `PrivacyFlowTest`, `ThemeContrastTest` |
| JSON 내보내기·가져오기·파일 선택 취소·초기화·보호 백업·구버전 덮어 설치 | 전체 데이터 보존, 손상 파일 거부, 실제 파일 접근 권한과 자동 백업 유지, 스키마 1~8에서 9로 이전 | `backupRoundTripAndBrokenFilePreserveData`, `newDataFullFileBackupRestoresAfterReset`, `RepositoryTest`, `scripts/test-compatibility-system.py` |
| 업데이트 없음·새 버전·오프라인·다운로드 중단·설치 취소 | 버전에 맞는 동작과 재시도, 체크섬·설치 인텐트·기록 보존 | `UpdatesFlowTest`, `UpdateTest`, `scripts/test-updates.sh` |
| 오프라인 앱 정보·안내 검색·이미지 확대, 입력 화면으로 돌아오기 | 설정한 테마와 작성 중 내용 보존 | `offlineGuideSearchAndImageZoomReturnToUnsavedProduct`, `aboutWorksOfflineAndDarkThemeSurvivesRecreation` |

가독성 집중 검사는 API 35 전용 AVD에서 `scripts/test-compatibility.py --suite readability --profile maximum --layout compact`에 기존 필수 인자를 붙여 실행합니다. API 36 입력·회전 회귀는 `--suite input-rotation --profile all`을 사용합니다. 기본·1.5배 전체 검사와 별도로 2배에서 긴 한글 이름, 표·통계 필터, 저장·취소·복원 버튼의 표시·동작을 봅니다. 작은 본문의 대비는 4.5:1, 큰 본문과 입력 경계선은 3:1, 터치 영역은 48×48dp를 기준으로 합니다. 긴 품목명과 수량은 마지막 글자까지 배치됐는지, 줄임표가 생겼는지, 각 줄이 화면 요소의 픽셀 경계를 벗어났는지 확인합니다. [Android 접근성 기준](https://developer.android.com/guide/topics/ui/accessibility/apps) · [WCAG 비텍스트 대비](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html)

밝은 테마의 카드 배경에서 주요 파란 글자의 대비는 4.49:1에서 5.03:1로, 입력 경계선은 2.91:1에서 3.45:1로 높였습니다. `ThemeContrastTest`가 두 테마의 실제 팔레트로 대비를 다시 계산합니다.

`TalkBackFlowTest`는 실제 TalkBack 서비스와 터치 탐색이 켜져 있을 때 실행됩니다. 통계에서 날짜와 `900 mL`에 포커스를 옮겨 기록을 열고, 잘못된 입고 수량으로 오류가 표시되고 수정 후 저장이 가능해지는지 봅니다. 삭제 안내에서 재고 영향과 확인·취소에 포커스를 옮기고, 취소 후 같은 기록으로 돌아가는지도 검사합니다. 아래 성능 측정용 앱과 테스트 APK를 전용 `perilog_compat_` AVD에 설치하고 접근성 설정에서 TalkBack을 켠 뒤 실행합니다.

```sh
adb -s emulator-5590 shell am instrument -w \
  -e class com.poyal.perilog.measure.TalkBackFlowTest \
  com.poyal.perilog.measure/androidx.test.runner.AndroidJUnitRunner
```

실기기 확인 때는 합성 자료만 넣고 다음 경로를 따라갑니다. TalkBack을 켠 뒤 순차 탐색으로 통계의 **날짜별 값 확인 → 날짜 → 값·단위 → 기록 열기**, 기록 입력 오류 → 잘못된 필드 → 정정, 삭제 메뉴 → 취소·확인의 읽는 이름을 확인합니다. 플립 기기는 편집 중 접기·펼치기와 삼성 키보드 표시 후 값·저장 버튼을 확인합니다. 생체 인증 취소 후 위젯으로 재진입해 인증 전 내용이 가려지는지 봅니다. 테스트용 Google 계정은 예약 생성·변경·삭제 후 웹 캘린더를 대조합니다. 제조사 절전은 정한 알림 시각을 지나 복귀해 알림 수와 중복 유무를 기록합니다.

### 성능 측정

로컬에서 `./gradlew -Pperformance :app:assembleBenchmark :macrobenchmark:assembleBenchmark`를 실행합니다. Windows PowerShell에서는 `.\gradlew.bat`을 사용합니다. 측정 대상은 최적화한 별도 패키지 `com.poyal.perilog.benchmark`입니다. 합성 데이터 준비·결과 검증은 이 빌드의 전용 공급자가 담당합니다.

Android Studio의 Device Manager에서 이름이 `perilog_compat_`로 시작하는 전용 AVD를 만들고 시작합니다. Windows·Intel에서 이 문서의 측정을 재현할 때는 API 35 Google APIs x86_64 이미지, 4코어, 메모리 3GB, 1080×2400, 420dpi, 60Hz를 사용합니다. `adb devices`에 표시된 시리얼과 실제 AVD 이름을 아래 명령에 넣습니다.

```sh
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 --output .tools/perf-first
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 --reference .tools/reference.apk --output .tools/perf-compare
```

장기 사용 검사는 `--years 1 5 10`으로 실행합니다. 기기 날짜의 어제를 마지막 기록으로 삼고 그날의 1·5·10년 전 기념일보다 하루 앞에서 시작합니다. 2월 29일과 양 끝 날짜를 포함해 실제 일수를 계산합니다. 기간 전체를 표시하는 통계는 날짜를 직접 입력하고 적용을 누른 시점부터 차트에 정확한 기록 수가 나타날 때까지 측정합니다. 90일 통계 전환도 별도로 측정합니다.

```sh
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 \
  --years 1 5 10 --iterations 3 --output .tools/perf-years
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 \
  --years 1 5 10 --iterations 3 --methods recordList statsFullHistory backupRoundTrip \
  --calibrate --output .tools/perf-years-calibration
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
python3 scripts/test-compatibility.py --serial emulator-5590 --avd perilog_compat_api35 --api 35 \
  --suite long-history --profile all --apk app/build/outputs/apk/debug/app-debug.apk \
  --test-apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk --output .tools/ui-years
```

UI 검사의 두 APK 경로에는 같은 소스에서 빌드한 개발 앱과 테스트 APK를 지정합니다. 성능 검사의 기본 자료(`daily`)는 날짜마다 한 건입니다. `--fixture mixed`를 지정하면 장기 UI 검사와 같은 자료를 사용합니다. 범위 안에 있는 2월 29일의 기록도 확인합니다. 복원 검사에서는 자료가 들어 있는 DB에 다른 백업을 복원하고, 앱이 만든 보호 파일로 원래 자료를 되찾은 뒤 전체 스냅숏과 잔량을 대조합니다. 전체 기간 차트를 측정할 때는 Perfetto의 `trace_processor_shell`을 PATH에 두거나 `--trace-processor`로 경로를 지정합니다.

`--calibrate`는 같은 APK 네 회차의 중앙값과 여섯 쌍 차이의 P95를 `calibration.json`에 씁니다. 각 자료 크기에서 평소 어느 정도까지 흔들리는지 확인할 수 있습니다. 시작 시간도 선택했다면 네 회차 모두 Android의 과도한 시작 기준에 도달한 항목을 실패로 기록합니다. 이후 코드 변경의 상대 회귀 판정은 동일한 연 단위 합성 자료를 지원하는 이전 APK를 `--reference`에 지정해 실행합니다.

같은 측정 코드로 만든 수정 전 APK를 기준 파일로 보관합니다. 0·30·1,000일 자료에 대해 시작, 목록, 표 이동·확대, 통계 기간, 재고 이력, 저장부터 잔량 표시까지, 파일 내보내기·복원 완료 시간을 측정합니다. 빈 자료에서는 행 확대·사용 구성 저장을 생략합니다. `--days`, `--methods`, `--iterations`로 일부 실행을 재현할 수 있습니다. 준비·설치는 측정에서 제외합니다. 백업은 앱 내부 파일의 JSON 쓰기, JSON 읽기와 Room 복원을 각각 재고 복원 전후 전체 스냅숏을 대조합니다. 시스템 파일 선택기와 외부 폴더의 접근 권한은 별도 기능 시나리오에서 확인합니다.

콜드·웜·핫 첫 표시의 과도한 시작 기준은 각각 **5,000·2,000·1,500ms 이상**입니다. 각 회차의 중앙값을 기준과 대조해 `startup-vitals.json`에 남깁니다. 단독 실행은 후보의 중앙값이 기준에 도달하면 실패하고, 비교 실행은 두 후보 회차 모두에서 재현되면 실패합니다. 콜드·웜은 완전히 그린 시점도 수집합니다. 세 방식 모두 홈의 기록 영역을 UI 자동화에서 찾을 때까지 걸린 시간을 추가로 기록합니다. 이미 그린 액티비티를 재사용하는 핫 시작에서는 이 값으로 홈 준비를 확인합니다. 프레임은 API 31 이상의 `frameOverrunMs` P95·P99를 사용합니다. 양수는 해당 프레임의 표시 마감 시각을 넘긴 시간입니다. [Android 시작 지표](https://developer.android.com/google/play/vitals/launch-time) · [Macrobenchmark 지표](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics)

호스트 부하·AVD·해상도·주사율과 데이터 크기를 고정합니다. 비교 실행은 A·A·B·A·B·A 순서로 각 시나리오를 기본 5회씩 반복합니다. A 네 번의 회차 대표값으로 만든 여섯 쌍의 절대 차이 P95를 지표별 변동폭으로 씁니다. B 두 회차가 각각 앞뒤 A의 중앙값보다 그 폭을 넘어 느리면 회귀입니다. 이 값은 이 환경의 경험적 판정선입니다. 환경과 APK 해시, 원시 AndroidX JSON·Perfetto 추적, 회차별 값·변동폭을 실행 폴더에 기록합니다. 기기 변경 시 새로 보정합니다. [에뮬레이터 수치 해석](https://developer.android.com/codelabs/android-macrobenchmark-inspect)

#### 1,000일 기록으로 측정한 결과

2026년 11월 28일 Windows 호스트에서 Android 15(API 35) 전용 x86_64 에뮬레이터 하나로 측정했습니다. 4 vCPU, 메모리 3GB, 1080×2400, 420dpi, 60Hz, SwiftShader와 기본 글씨를 사용했습니다. 전체 비교에서는 회차당 3회씩 반복했습니다. 0일 자료는 7개 동작, 30일과 1,000일은 각각 9개 동작으로 총 450회입니다. 아래 단위는 ms입니다. 기준 열은 기준 APK 네 회차의 중앙값이며 후보 두 회차의 값도 각각 표시합니다.

| 1,000일 자료의 동작과 지표 | 기준 | 후보 1 | 후보 2 | 기준 간 변동폭 P95 |
| --- | ---: | ---: | ---: | ---: |
| 기록 탭을 누른 뒤 첫 기록이 나타날 때까지 | 2,880.2 | 451.5 | 471.8 | 1,767.9 |
| 기록 목록 이동 중 프레임 마감 초과 P95 | 116.5 | 46.5 | 52.0 | 15.2 |
| 재고 이력 열기·이동 중 프레임 마감 초과 P99 | 1,659.1 | 43.9 | 45.6 | 81.9 |
| 통계 기간 변경 중 프레임 마감 초과 P95 | 238.0 | 342.5 | 284.5 | 31.5 |
| 콜드 시작 첫 표시 | 874.3 | 961.9 | 893.3 | 77.6 |
| 웜 시작 첫 표시 | 473.5 | 285.3 | 210.4 | 524.9 |
| 핫 시작 첫 표시 | 98.7 | 183.4 | 86.0 | 36.7 |
| JSON 파일 내보내기 | 57.4 | 68.4 | 59.9 | 4.7 |
| JSON 파일 읽기·복원 | 143.5 | 136.2 | 136.6 | 7.3 |

시작 시간은 세 자료 크기 모두 Android의 과도한 시작 기준 이내였습니다. 61개 지표 중 1,000일 통계 기간 변경의 P95가 상대 회귀 기준을 넘었습니다. 이 동작만 동일한 APK로 회차당 5회씩 다시 비교한 결과 기준 변동폭은 89.8ms였고, 후보 두 회차는 각각 인접 기준보다 14.5ms와 10.5ms 빨랐습니다. 처음의 회귀 판정은 독립 재측정에서 재현되지 않았습니다. 두 결과는 각각 `.tools/performance-result/verdict.json`과 `.tools/perf-recheck-1000d/verdict.json`에 보관했습니다.

마지막 기준 회차에서 표 필터가 전체 1,000건을 선택하지 못한 실행은 제외했고, 같은 기준 APK·측정 드라이버와 같은 설정으로 1,000일의 9개 동작 전체를 다시 측정했습니다. 유효한 회차와 최초 실패 위치는 `.tools/performance-result/runs.json`에, APK 해시는 같은 폴더의 `environment.json`에 기록했습니다.

#### 1년·5년·10년을 넘긴 기록

같은 Android 15 기기에서 2026년 11월 27일을 마지막 기록일로 고정했습니다. 각 기간의 시작·목록·표·통계·재고·저장·파일 처리 10개 동작을 세 번씩, 총 90회 측정했습니다. 표의 값은 세 번의 중앙값이며 단위는 ms입니다. 저장 열은 저장 버튼을 누른 뒤 재고 화면에서 실제 잔량이 98로 표시되기까지입니다.

| 기록 기간 | 매일 한 건씩 기록 | 콜드 시작 첫 표시 | 목록 첫 기록 | 전체 기간 통계 | 저장 후 잔량 표시 | JSON 내보내기 | JSON 복원 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1년 초과 | 367건 | 1,074 | 491 | 241 | 735 | 33 | 41 |
| 5년 초과 | 1,828건 | 985 | 480 | 360 | 1,107 | 117 | 313 |
| 10년 초과 | 3,654건 | 1,050 | 509 | 611 | 1,616 | 332 | 984 |

세 기간 모두 콜드·웜·핫 시작 중앙값이 Android의 과도한 시작 기준 이내였습니다. 10년 자료도 목록 첫 기록은 약 0.51초에 나타났고, 저장부터 재고 확인까지는 약 1.62초가 걸렸습니다. 전체 기간 통계와 파일 복원은 자료가 많아지면서 더 오래 걸렸습니다. 원시 측정값·추적 파일과 기기 설정은 `.tools/archive-years/`에 있습니다.

혼합 UI 자료는 같은 기간 동안 각각 기록 371·1,846·3,690건, 월별 입고 13·61·121건이었습니다. 가장 오래된 기록 ID를 세 화면에서 확인하고 실제 파일로 복원한 뒤 모든 필드와 사용 이력, 당시와 현재의 잔량을 대조했습니다. 5년과 10년 자료의 JSON 파일은 각각 1,406,802바이트와 2,812,630바이트였습니다.

목록·통계·백업은 같은 APK로 기간마다 네 회차를 독립 실행하여 각 8개, 총 24개 지표를 보정했습니다. 아래 값은 기준 회차 간 차이의 P95(ms)입니다. 변경 후 비교할 때는 두 후보 회차 모두에서 인접 기준보다 이 폭을 넘겨 느려지는지 확인합니다.

| 자료 기간 | 목록 첫 기록 | 전체 기간 통계 | JSON 내보내기 | JSON 복원 |
| --- | ---: | ---: | ---: | ---: |
| 1년 초과 | 53.9 | 35.2 | 1.3 | 1.2 |
| 5년 초과 | 36.6 | 27.1 | 7.2 | 5.2 |
| 10년 초과 | 34.6 | 452.5 | 27.3 | 14.7 |

10년 전체 통계는 네 회차 중앙값이 722.7ms였고 회차 간 변동폭도 452.5ms였습니다. 이 환경에서는 그보다 작은 차이를 회귀로 구분하기 어렵습니다. 각 회차의 값과 프레임 지표는 `.tools/archive-calibration/calibration.json`에 보관했습니다.

#### 혼합 자료로 장기 사용 재현

`--years 1 5 10 --fixture mixed`는 기기 날짜를 기준으로 각 기념일보다 하루 이른 날까지 자료를 만듭니다. 빠진 날, 같은 날의 추가투석, 제수량 미입력, 기록 수정 전후의 감사 이력, 취소된 사용, 두 품목, 월별 입고, 실사, 입고 요청에 연결된 분할 입고와 예정된 병원 방문을 포함합니다. 장기 UI 검사와 성능 APK가 같은 생성기를 사용합니다. `--fixture daily`로 매일 한 건인 자료도 재현할 수 있습니다.

| 확인할 동작 | 판정 방법 |
| --- | --- |
| 전체 기간 차트 적용과 스크롤 | 대상 앱의 Perfetto FrameTimeline에서 구간별 실제 프레임 수, 최장 시간, 700ms 초과 건수를 기록합니다. 어느 한 번이라도 700ms를 넘으면 실패합니다. 프레임이 없는 구간이나 손상된 추적 파일도 실패입니다. 700ms는 Android의 정지 프레임 기준입니다. [Android 렌더링 지침](https://developer.android.com/topic/performance/issues/render#frozen) |
| 크기에 따른 속도 변화 | 같은 기기와 드라이버로 기준·기준·후보·기준·후보·기준 순서로 실행합니다. 두 후보 모두 인접 기준보다 느리고 그 차이가 기준 네 회차 간 차이의 P95를 넘으면 회귀로 판정합니다. 회차별 샘플과 APK 해시를 함께 확인합니다. |
| 이미 자료가 있는 앱의 복원 | A 위에 B를 복원하고 모든 필드를 대조합니다. 앱이 자동으로 만든 보호 파일을 읽어 다시 A로 복원합니다. 입력 파일 읽기, A 보호 파일 만들기, 데이터 교체 시간을 따로 남깁니다. |
| 반복 이동 메모리 | 별도 실행에서 기록과 통계를 20회 왕복합니다. 같은 프로세스의 시작·10회·20회 PSS(KiB)와 누적 GC 횟수를 비교합니다. 세 지점은 장기 증가를 추적하기 위한 관측값입니다. |
| 사용자가 확인하는 값 | 날짜별 잔량, 가장 오래된 기록의 ID, 기간별 건수·평균, 방문일 예상 잔량, 두 번째 입고 후 미수령 수량, 저장 뒤 홈 위젯에 표시된 완료 상태를 대조합니다. |

```sh
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 \
  --years 1 5 10 --fixture mixed --methods statsFullHistory backupRoundTrip \
  --reference /path/to/reference.apk --trace-processor /path/to/trace_processor_shell \
  --output .tools/archive-comparison
python3 scripts/test-performance.py --serial emulator-5590 --avd perilog_compat_api35 \
  --years 1 5 10 --fixture mixed --methods historyMemory --output .tools/archive-memory
python3 scripts/test-archive-interruption.py --serial emulator-5590 --avd perilog_compat_api35 \
  --output .tools/archive-interruption
```

첫 명령의 `--trace-processor`에는 설치된 바이너리 또는 `.py`로 저장한 공식 실행기의 경로를 지정합니다. 실행기가 처음 실행될 때 운영체제에 맞는 분석기를 내려받습니다. [Perfetto 설치 안내](https://perfetto.dev/docs/analysis/trace-processor#downloading-the-shell)

마지막 명령은 전용 기기에 설치한 디버그 앱과 안드로이드 파일 선택기를 사용합니다. 복원 확인 중 화면 회전·프로세스 종료·취소, 선택 파일이 사라진 뒤 재선택, 날짜 변경 확인 중 프로세스 종료와 원래 날짜의 수량 저장을 검사합니다. 실패 시 화면과 완료된 단계가 출력 폴더에 남습니다. `scripts/test-compatibility-system.py`에 디버그 `--apk`와 `--debug-test-apk`를 함께 지정하면 별도 시험 폴더의 영구 접근 권한을 실제로 철회한 뒤 재선택과 재시도까지 검사합니다.

2026년 11월 28일 API 35 에뮬레이터에서 위 혼합 자료로 차트와 백업을 비교했습니다. 각 기간을 수정 전 8회(4회차 × 2회), 수정 후 4회(2회차 × 2회) 측정했습니다. 아래 시간의 단위는 ms입니다. 차트 프레임은 각 구간에서 관측한 최댓값이고, 표시·복원 시간은 회차별 중앙값의 중앙값입니다. 복원은 파일 읽기부터 기존 자료의 보호 백업과 Room 데이터 교체가 끝날 때까지입니다.

| 기간 | 치료 기록 | 차트 적용 최장 프레임 전 → 후 | 스크롤 최장 프레임 전 → 후 | 차트 표시 전 → 후 | 전체 복원 전 → 후 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1년 초과 | 370건 | 1,034 → 207 | 442 → 75 | 492 → 612 | 227 → 232 |
| 5년 초과 | 1,846건 | 1,867 → 199 | 1,345 → 91 | 1,323 → 820 | 1,216 → 1,016 |
| 10년 초과 | 3,690건 | 4,150 → 192 | 2,500 → 62 | 2,120 → 929 | 2,841 → 2,127 |

10년 자료에서 700ms를 넘긴 프레임은 수정 전 268개 중 118개, 수정 후 123개 중 0개였습니다. 수정 후 세 기간 모두 차트 적용·스크롤 중 정지 프레임이 없었습니다. 1년 자료의 차트 표시 시간은 120ms 늘었고, 두 후보 회차에서 기준의 변동폭을 함께 넘지는 않았습니다. 중간 빌드에서 발견한 5·10년 보호 백업의 지연은 사용 이력을 ID로 한 번 색인한 뒤 해소됐습니다. 최종 36개 지표의 회차별 값·판정과 Perfetto 추적 파일은 `.tools/long-regression/verified-comparison/`에 있습니다.

같은 후보 APK에서 전체 기간 차트와 기록 목록을 같은 프로세스로 20회 왕복했습니다. 아래는 실제 PSS(KiB)와 그동안 발생한 GC 횟수입니다. 10년 자료의 마지막 측정은 시작보다 3,687KiB 컸고 10회 지점보다 187KiB 작았습니다. 이 측정의 범위는 각 자료에서의 20회 왕복이며, 원시값과 프로세스 ID는 `.tools/long-regression/verified-memory/`에 있습니다.

| 혼합 자료 | 시작 | 10회 | 20회 | 20회 동안 GC |
| --- | ---: | ---: | ---: | ---: |
| 1년 초과 | 91,725 | 63,113 | 68,608 | 11 |
| 5년 초과 | 68,847 | 71,041 | 70,248 | 10 |
| 10년 초과 | 86,216 | 90,090 | 89,903 | 10 |

API 35 기본 글씨에서 전체 UI 검사 120개가 통과했습니다. 세 기간의 UI 시나리오와 실제 위젯 갱신은 API 35 글씨 150%와 API 36 작은 화면·글씨 200%에서도 통과했습니다. API 36의 작은 화면에서 가독성 검사 10개를 추가로 실행했습니다. 복원 확인창을 띄운 뒤 운영체제가 앱 프로세스를 종료하는 상황은 기본·150%·200%에서, 백업 폴더의 영구 접근 권한을 철회한 뒤 재선택하는 상황은 API 36에서 검사했습니다.

10년 자료로 두 번째 분할 입고 후 내보낸 파일은 치료 3,690건, 입고 123건, 감사 이력 4,202건을 담은 6,951,533바이트였습니다. 50MiB 읽기 제한은 유효한 UTF-8 백업 끝에 공백을 채워 검사했습니다. 경계보다 1바이트 작은 파일과 정확히 50MiB인 파일은 복원됐고, 1바이트 초과 파일은 기존 자료를 유지한 채 거부됐습니다.

10년 사용 시나리오에서 분할 입고를 저장하자마자 다시 열면 미수령 수량이 이전 값으로 표시되는 경우를 재현했습니다. 수정 후에는 저장된 입고가 화면의 데이터에 반영된 뒤 상세 화면으로 돌아갑니다. 최종 APK에서 20개 요청 중 이미 받은 5개에 10개를 더 받는 동작을 네 번 독립 실행했습니다. 매번 다음 입고의 기본값이 5개였고, DB에는 5개·10개 입고가 각각 한 건씩 있었습니다. 저장 버튼에서 상세 화면 복귀까지 1.68~6.16초가 걸렸습니다. 같은 소스의 디버그 APK로 장기 사용·위젯 4개와 입고 요청 UI 7개도 다시 확인했습니다. 차트·백업 비교와 분할 입고 수정 후 측정에 사용한 각각의 APK 해시는 해당 실행의 `environment.json`에 있습니다.

아래는 API 35에서 혼합 자료로 측정한 첫 화면 표시와 일상 동작의 중앙값(ms)입니다. 목록·표 이동은 각 세 번, 시작·저장·예측·분할 입고는 각 두 번 실행했습니다. 방문일 예측은 계산 보기를 누른 뒤 예상 잔량이 표시될 때까지입니다. 분할 입고는 받은 수량 저장부터 상세 화면 복귀까지 측정하고, 이어서 재진입해 남은 수량과 DB를 검증했습니다.

| 기간 | 콜드 / 웜 / 핫 시작 | 목록 첫 기록 | 기록 저장 후 새 재고 표시 | 방문일 잔량 표시 | 분할 입고 후 복귀 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1년 초과 | 1,828 / 1,020 / 247 | 687 | 853 | 152 | 2,603 |
| 5년 초과 | 1,787 / 939 / 197 | 694 | 1,416 | 153 | 1,281 |
| 10년 초과 | 1,818 / 526 / 287 | 756 | 1,818 | 150 | 2,170 |

전체 결과를 `.tools/long-regression/verification.json`에 모았습니다. API 35에서 실제 TalkBack으로 차트 날짜·측정값 선택, 잘못된 입고 수량 정정, 기록 삭제 취소 후 포커스 복귀까지 세 검사도 통과했습니다.

### 추가 기능 검사

`SettingsFlowTest`는 설정 첫 화면의 모든 항목 직접 진입·한 번 뒤로 가기·스크롤 위치 복원과 데이터 불변, 미저장 변경 확인·화면 재생성, 저장 후 요약 갱신, 영역별 독립 저장, 잘못된 입력 보존, OS 알림 설정·파일 선택기 취소 복귀, 가로 화면의 저장 접근성, 이전 축하 설정이 있어도 완료 화면에서 효과·표시 이력 저장이 없는 것을 확인합니다. `UsabilityFlowTest`는 설정별 완료 안내, 기록의 원터치 구성 선택과 조정 수량 보존, 치료 항목 시간 저장·해제를 검사합니다.

`ReplenishmentFlowTest`는 기록 없는 주간 구성의 나머지 일수·저장, 직접 수량의 도움말 왕복·화면 재생성·입력 오류 수정, 선택한 품목만 분할 입고, 오프라인 안내 검색·이미지 확대·미저장 품목 보존을 검사합니다. 직접 사용량은 다크 모드 가로 회전과 도움말 왕복 후 계산·재고 불변까지 확인합니다. 기본 E2E 대상에도 포함됩니다. 계산 단위 검사는 확정 일수·빈 날 제외·분수 올림·날짜별 사용 변경·당일 사용·미등록 재고·방문 전 부족·수동 수정·저장 기준 보존을, 저장소 검사는 분할 입고 수정·취소·백업 호환·트랜잭션 실패와 7→8 이전을 확인합니다.

연락처 번호 입력은 `AppointmentFlowTest`의 `contactPhoneAcceptsSpacesHyphensAndShortNumbers`, `contactPhoneMiddleEditingAndBackspaceKeepDigitsAndCursor`에서 숫자·공백·하이픈 입력, 대표번호와 114 등 짧은 번호, 중간 선택·교체·삭제, 화면 재생성 후 유지와 저장을 확인합니다. `PhoneNumberInputTest`는 API 31·35에서 표시 형식과 숫자 보존을, `ContactIntentTest`는 전화·문자 연결 대상을 검사합니다.

병원 일정 기능의 화면 검사는 `AppointmentFlowTest`에서 설정 목록의 병원·연락처 구역, 진료과 다중 선택·색상·서로 다른 예약시간·이름과 시간 태그, 시간 누락·잘못된 입력 차단과 진료과별 시간 선택, 개별 치료 항목 등록·아이콘·복수 선택, 예약 재사용·수정·삭제, 연락처 이모지·전화/문자 허용, 홈 아바타 한 줄 3개 배치와 연결 방법 모달을 확인합니다. 홈 +에서 빈 새 예약 진입, 등록 후 홈 관리 버튼 숨김, 두 연결 방법을 모두 끈 연락처, 작성 중 관리 화면 이동·화면 재생성, 진료과별 시간의 파일 백업·복원, 다크 모드와 추가투석 기록 진입도 확인합니다. 같은 날 진료시간 경계와 이전 공통 시간의 보존은 단위 검사로 확인합니다. 테스트는 별도 초기화 가능한 에뮬레이터에서 실행하며 스크린샷을 촬영하거나 전화·문자를 보내지 않습니다. 수신 번호와 Intent 형식은 단위 검사로 확인합니다.

캘린더 연동은 기본 검사에 포함한 `CalendarFlowTest`에서 테스트 전용 LOCAL 캘린더와 샘플 예약으로 생성·수정·삭제, 외부 변경 무시, 기존 알림·무관한 일정 보존, 연결 식별자 손실과 쓰기 권한 상실을 확인합니다. 이 클래스는 안내용 실행 화면을 앱 내부 `files/calendar-screenshots`에 보관합니다. OS 권한 거절은 권한을 미리 해제한 뒤 별도의 `CalendarPermissionFlowTest`로 확인합니다. 구체적 명령과 실제 서비스 검증의 남은 항목은 [캘린더 연동 검증](구글-캘린더-연결-준비.md)에 있습니다.

수동 테스트를 위해 에뮬레이터를 열 때는 샘플 데이터도 함께 준비합니다. `-PcaptureScreenshots`로 앱·androidTest APK를 빌드하고 설치한 뒤 `com.poyal.perilog.capture.PreviewSamples#load`만 실행합니다. 물품 6개, 구성 2개, 입고 재고와 지난 2주·오늘·추가투석 예시를 추가하며 기존 입력과 수정값은 보존합니다. 연락처 예시가 필요하면 `com.poyal.perilog.capture.PreviewSamples#loadContacts`를 따로 실행합니다. 투석실·고객센터·간호사 샘플을 추가하며 반복 실행 시 기존 연락처와 샘플 수정값을 유지합니다. 준비가 끝나면 앱을 다시 열어 둡니다. 전체 E2E 실행은 별도의 검증 작업입니다.

한 달이 넘는 샘플이 필요하면 같은 `PreviewSamples#load` 실행에 `-e historyDays 42`를 추가합니다. 14~180일을 지정할 수 있고 기본값은 14일입니다. 14일을 넘기면 샘플 투석액의 다양한 사용 예시도 포함하며, 기존 날짜의 기록·수정값·초안은 유지합니다. 과거 사용 기록 추가로 기존 현재 재고가 줄어들지 않도록 순증 사용량에 대응하는 샘플 입고를 추가하고, 적용 전후 재고와 기존 값 보존을 확인합니다. 같은 날짜·기간으로 반복 실행해도 중복 기록·입고를 추가하지 않습니다.

- 기계투석 입력 → 계산된 900mL 확인 → 저장 → 재고 10→8EA → 추가투석 → 6EA
- 품목 추가, 일괄 입고, 입고 수정·취소, 사용기한 입력·안내 제거
- 재고 카드 상세와 ⋯ 메뉴, 사유별 일부 수량 추가·차감, 입력 오류·재생성·저장 전 수량 불변, 조정 취소·이력·실사 기준 변경, 조정을 포함한 파일 백업·복원
- 기록 삭제 시 연결 사용 취소, 되돌리기와 재삭제 시 정확한 재고, 미배정 안내 제거와 음수 재고 유지
- 통합 재고 이력의 입고·사용·추가·손실·실사 표시, 여러 품목 입고의 합산·품목/종류/기간/취소 상태 필터, 화면 재생성·입고 수정·연결 기록 조회 후 필터 보존과 사용 취소
- 구성 수량 지우기·직접 재입력, 이번 기록만 수량 변경, 재저장 시 중복 차감 방지
- 품목 색 변경이 구성 목록·편집·선택·선택된 칩에 반영됨
- 품목·구성·입고의 미저장 입력 복구, 변경 버리기 확인, 저장 전 재고 불변
- 어제 기록 이어 쓰기, 아침 입력의 선택 날짜 유지, 미래 날짜 차단
- 이전 기록이 있어도 신규 측정값·사용 구성은 빈 상태, 날짜 변경 시 해당 날짜·투석 종류의 기록 조회, 복수 기록 선택, 미저장 변경의 저장·버리기·계속 입력, 저장 실패와 전환 취소 시 입력 보존, 미저장 입력의 화면 재생성 복구·기존 초안 이어쓰기와 저장 기록의 계산 기준 보존
- 혈압 한쪽 입력 시 반대쪽 빈 값 유지, 명시적으로 입력한 0 보존: 신규·저장 기록·기존 초안 모두 검사
- 치료 기록의 명시적 저장, 뒤로가기·탭 이동 시 변경 확인, 변경 원복 시 확인 생략, 잘못된 입력 폐기, 저장 실패 후 입력 보존
- 평균저류시간 직접 입력: 시간 0~23·분 0~59, 잘못된 숫자·음수·소수·문자·붙여넣기 차단, 각 칸 지우기와 0분·미입력 구분, 입력·앞자리 0의 재생성 복원, 도움말·접기 왕복과 명시적 저장, 가로 화면·키보드·밝게/어둡게·큰 글씨, 이전 범위 초과값 수정 후 저장
- 소수점 이어 입력하기, 전체 지우기, 정수 수량 오류와 복구
- 제수량의 ? 도움말에서 계산 기준 변경·복원 시 계산값 반영
- 전체화면 기록 표: 7D/30D/직접 기간, 여러 종류·원래 단위, 셀 선택·기록 열기 후 필터 유지. 1,000행에서 핀치 확대, 전체 열·100%, 날짜 열·제목 고정, 마지막 행 상세 표시와 화면 재생성·회전
- 통계의 기간·라인차트/항목별 도표 선택 유지, 치료 입력의 화면 재생성·회전, 실제 키보드와 큰 글씨에서 입력칸 전체 표시, 설정 입력 복구·다크 모드
- 통계·기록·기록표 필터·재고 이력의 공통 기간 선택: 고정 기간에서 날짜 버튼 비활성/기간 지정에서만 활성, 취소·적용·재생성, 날짜 직접 입력, 역전 범위 차단, 연도 경계와 다크 모드 가로 화면
- 총 제수량 통계의 양수·음수·0 표시, 계산 불가 값의 평균 제외·표 표시, 추가투석 제외와 기록 열기
- 백업은 실제 파일 I/O와 앱 백업 서비스를 통해 내보내기·복원·보호 파일·손상 파일 거절을 검증함

백업 시스템 파일 선택기, 생체 인증, One UI의 절전 알림은 이 E2E에서 자동 조작하지 않습니다. Galaxy Z 플립7에서 별도로 확인합니다. Activity 재생성 검사는 강제 종료·프로세스 사망 검사를 대신하지 않으며 별도 검증 결과는 검증 기록에 남깁니다.

## 결과 및 CI

각 실행의 HTML/XML 결과, 전체 실행 로그, Android 로그와 실패 화면은 `.tools/e2e-results/normal/` 또는 `large/`에 저장됩니다. Git에는 예시 사용자 자료를 담은 보고서를 커밋하지 않습니다.

`.github/workflows/test.yml`은 **수동 진단 전용**입니다. main·PR 푸시로 자동 실행하지 않습니다. 원격 러너의 환경 차이를 확인해야 할 때만 Actions의 Run workflow로 단위·Lint·API 35 기본/큰 글씨 E2E·프로세스 복구를 실행하고 보고서를 14일 보관합니다. 일반 릴리즈는 로컬 검증으로 진행하며 같은 검사를 원격에서 다시 통과할 필요가 없습니다. 이 진단 작업은 APK를 배포하거나 릴리즈를 게시하지 않습니다.

프로세스 복구 스크립트는 새 품목 폼에 임시 이름을 입력하고 홈으로 이동합니다. Activity가 `STOPPED`이며 Android가 상태를 저장한 것을 확인한 뒤, 개발용 앱 UID의 `run-as`로 해당 PID만 종료합니다. 기존 PID가 사라질 때까지 제한 시간 안에서 확인합니다. 새 PID에서 미저장 내용을 확인한 뒤 버리므로 품목을 저장하지 않습니다. 결과는 `.tools/e2e-results/process/`에 남습니다.

GitHub에서의 실제 실행 여부는 로컬 통과와 구분해 기록합니다. Android 15의 창 재생성 오류를 확인하기 위해 로컬에도 API 35 / Pixel 7 에뮬레이터를 추가했습니다. CI와 같은 API에서 수정 전 실패를 재현하고, API 35·36의 기본/큰 글씨에서 수정 후 회전 검사를 확인합니다.

CI는 Android SDK 도구를 설치한 뒤 플랫폼·시스템 이미지 설치, AVD 생성, 부팅을 나눠 실행합니다. `ANDROID_USER_HOME`·`ANDROID_EMULATOR_HOME`·`ANDROID_AVD_HOME`을 러너 임시 디렉터리로 통일해 생성한 기기를 같은 경로에서 찾습니다. 부팅은 180초로 제한하고, 프로세스가 종료되면 즉시 실패합니다. 실패 로그 마지막 30줄은 Actions 요약에도 남깁니다. 환경변수 역할은 [Android 공식 문서](https://developer.android.com/tools/variables)를 참고하세요.

`am kill`은 Android가 종료해도 된다고 판단하는 프로세스만 대상으로 하므로 호출 직후 종료를 보장하지 않습니다([공식 설명](https://developer.android.com/tools/adb#am)). 복구 검사는 저장된 task를 유지한 실제 프로세스 사망을 재현하며, 종료 성공·새 PID·미저장 입력 복구를 각각 확인합니다. 실패 시 고정된 단계 이름과 오류 종류만 CI annotation에 표시하고, 화면 자료 수집 실패가 원래 오류를 덮지 않도록 했습니다.

회전·키보드 검사는 Activity 창 포커스를 기다리고 화면 키보드를 요청한 뒤 실제 IME inset 표시를 확인합니다. 회전·키보드 같은 OS 전환은 최대 30초 동안 기다리며 조건 이름과 화면 켜짐·잠금·창 포커스 여부를 오류에 남깁니다. 입력칸의 95% 이상 표시, 저장 버튼, 61.5 값 보존과 재고 불변을 계속 검사합니다. 회전 후 원래 방향 설정도 복구합니다.

Compose의 idle 대기만으로 시스템 키보드 애니메이션이 끝났다고 판단하지 않습니다. 입고 저장 검사는 키보드 표시와 저장 버튼의 위치가 안정된 후 실제 터치합니다. 병원 일정·설정 검사의 입력 도구는 키보드 숨김과 접근성 이벤트의 안정화를 기다린 뒤 다음 버튼을 누릅니다. 외부 파일 선택기나 OS 설정에서 돌아올 때는 앱 창의 포커스를 확인하여 닫히는 화면에 뒤로 가기를 중복 전달하지 않습니다. 저장 결과는 계속 실제 DB 값으로 확인하며, 터치가 빗나간 시간 초과를 저장 성공으로 처리하지 않습니다.

사용 구성·입고 초안 재생성 검사는 재생성 전에 입력값을 확인하고 Compose 상태 반영을 기다립니다. 입고는 저장 가능 상태도 확인한 뒤 Activity를 재생성하며, 복원된 값과 기존 재고 불변을 별도로 확인합니다.

CI는 긴 빌드 중에도 화면이 잠들지 않도록 부팅 직후 화면 유지 설정을 적용합니다. E2E와 프로세스 복구 스크립트도 각자 화면을 깨우고 잠금을 해제하므로 단독 실행이 가능합니다. 프로세스 복구 스크립트는 종료 시 원래 화면 설정을 복구합니다. 비밀번호가 설정되지 않은 개발용 에뮬레이터를 사용합니다.

개발 중에는 수정한 기능과 실패한 시나리오부터 검사합니다. 특정 검사만 재현할 때는 전체 결과를 덮지 않도록 별도 결과 폴더를 지정합니다. 확정된 릴리즈 후보의 전체 검증은 한 번 수행하고, 검증 후 동일 APK를 게시할 때 재빌드하거나 원격 전체 검사를 반복하지 않습니다. 테스트 추가·변경 시 `AppFlowTest`·`AppointmentFlowTest` 등 현재 소스의 실제 목록과 실행 결과를 대조합니다.

```sh
PERILOG_TEST_TARGET='com.poyal.perilog.AppFlowTest#typedDraftSurvivesActivityRecreationRotationAndDoesNotConsumeStock' \
PERILOG_RESULTS_DIR="$PWD/.tools/e2e-ime-check" \
./scripts/test-e2e.sh all
```

## 위젯과 연락처 순서 검사

`StockForecastFlowTest`는 홈에서 부족 예상일 때만 나타나는 시간 옆 아이콘과 상세 이동, 충분·0·미확인 상태의 숨김, 일정 관리의 추세 설명·품목별 잔량·실제 재고 조정 후 재계산·공통 사용 패턴·도움말과 재생성 후 복구를 검사합니다. `ReplenishmentFlowTest`에는 여유 일수와 품목별 추가분, 잘못된 소수 입력, 최종 직접 지정 유지와 자동 계산 복귀를 포함합니다. `AppFlowTest`의 기록 표 검사는 조작 영역이 실제 표 위에 있는지도 확인합니다.

출시 APK의 위젯 종류·프로세스 종료·업데이트 회귀는 [위젯 개발 가이드](위젯-개발-가이드.md)의 별도 테스트 호스트를 사용합니다. 같은 프로세스에서 위젯 하나를 검사한 결과로 이 검사를 대신하지 않습니다.

`WidgetFlowTest`는 실제 `AppWidgetHost`에 위젯을 연결하여 RemoteViews의 내용과 클릭을 검사합니다. 어제·오늘의 세 단계, 기록 열기만으로 사용량이 바뀌지 않는 동작, 앱 잠금 시에도 위젯 표시 유지, 진료과별 예약시간과 삭제된 예약의 목록 이동, 다른 목적지로 이동할 때 미저장 변경 확인·폐기, 같은 기록 위젯 재선택 시 입력 유지와 화면 재생성을 확인합니다. 입력 중 새 DB 초안은 만들지 않으며 도움말에서 돌아오는 경로와 잘못된 숫자 입력도 검사합니다. 연락처는 저장 전 DB 불변, 순서 저장·취소, 도움말 왕복·재생성, 홈의 표시 순서를 확인합니다.

크기 적응 검사는 110×110·148×156·158×172·146×274·303×274·328×172·382×274·265×135dp를 라이트·다크 실제 View로 확인합니다. 별도 회전 검사에서 542×135·681×135dp를 검증하고 시스템 테마의 글자색 전환도 확인합니다. 글자의 줄임표·높이/너비 잘림·스크롤, 처치 누락, 긴 2×2의 한 열 배치와 아래쪽 과도한 공백을 검사합니다. 긴 이름·홀수 항목·이전 치료 구성은 1·5·12개 예시로 확인합니다. 픽셀 밀도에 따른 측정과 배치 경계는 `WidgetLayoutTest`에서 검사합니다. 4×1 검사는 303×131·276×102·328×80·303×48dp와 더 좁은 110×48·146×80dp에서 날짜별 아이콘의 가로 정렬과 모든 텍스트 표시를 확인하며, 가로 회전 시 542×51·681×51dp도 검사합니다. 실제 런처의 4×2↔4×1 크기 조절·미리보기·배치는 별도 수동 확인합니다.

검사 호스트의 위젯 바인딩 권한은 테스트 기기에만 부여합니다. 검사 종료 시 호스트와 위젯을 삭제합니다. 사용자가 직접 기록하는 에뮬레이터에는 실행하지 않습니다. 날짜 경계·추가투석과 세 단계 판정은 `WidgetDataTest`, 순서의 백업·복원과 설정 저장 후 유지 여부는 `RepositoryTest`로 함께 확인합니다.

```sh
PERILOG_SERIAL=emulator-5560 PERILOG_TEST_TARGET=com.poyal.perilog.WidgetFlowTest \
PERILOG_RESULTS_DIR="$PWD/.tools/widget-e2e" ./scripts/test-e2e.sh all
```

## 업데이트 다운로드와 설치 연결

`./scripts/test-updates.sh`는 `-PupdateFixture`로만 포함되는 `src/updateTest` 검사입니다. 기기 루프백 서버가 작은 개발 서명 APK를 제공하고 실제 DownloadManager·FileProvider·Android 설치 화면·취소 후 파일 보존·변조 거부를 검사합니다. 기본 UI 검사에는 포함하지 않습니다. 설치 출처 권한을 끄면 Android가 앱을 종료하므로 검사 종료 후 호스트에서 원복합니다.

버전 판정·조회 캐시·다운로드 복구·체크섬과 색상 대비는 로컬 단위 검사에서 확인합니다. 모든 일반 UI 검사는 GitHub 응답을 대체하므로 네트워크에 의존하지 않습니다.


## Android 호환성 검사

이 문서는 설치 가능한 최소 버전과 실제로 검사한 환경을 구분합니다. Google Play 게시·심사와 실기기 검증은 이번 작업 범위에 포함하지 않습니다.

## 지원 범위와 변경

- 1.0.15부터 Android 11(API 30) 이상을 지원합니다. 직전 공개 APK 1.0.14는 Android 12(API 31) 이상입니다.
- 아래 검증한 개발 후보의 Android 11 지원을 1.0.15에 반영했습니다. 1.0.15의 실제 릴리즈 검사 결과는 [검증 기록](releases/v1.0.16/AGENTS.md)을 확인하세요. 아래 arm64 에뮬레이터 검사 범위에서 호환성 검증을 완료했습니다. `compileSdk`·`targetSdk`는 36을 유지합니다.
- Android 10(API 29)은 사용자 승인에 따라 앱 잠금만 제외하는 후보까지 구현해 조사했습니다. 집중 검사는 기본·큰 글씨 각각 4개 통과했지만 전체 기본 글씨 84개 중 6개가 실패했습니다. 키보드 복귀 2건, 1,000행 표의 메모리 부족, 연락처 조작, 위젯 시스템 테마, 녹화 파일 생성 문제입니다. API 29 이미지의 앱 힙 제한은 48MB, API 30은 192MB였습니다. 모든 실패를 앱 결함으로 단정하지 않지만 추가 환경·동작 대응이 필요하므로 이번 저비용 지원 범위에서는 제외했습니다. 이 조사 후보의 기능 분기는 최종 소스에 남기지 않았습니다.
- Android 11 이상에서는 앱 잠금·화면 보호를 모두 유지합니다. `BIOMETRIC_STRONG | DEVICE_CREDENTIAL` 인증 조합을 변경하지 않습니다. [AndroidX 인증 지원 범위](https://developer.android.com/reference/androidx/biometric/BiometricPrompt.PromptInfo.Builder)
- Android 11의 API 제약은 수량 계산의 `BigInteger.longValueExact()`와 위젯의 시스템 모서리 리소스입니다. 수량은 범위를 확인한 뒤 변환하여 넘침 예외를 보존하고, 위젯은 Android 11의 로컬 치수와 Android 12 이상의 기존 시스템 치수를 사용합니다. 큰 글씨 가로 위젯에서 제목 행이 과도한 높이를 차지하던 Android 11 문제도 수정했습니다. 큰 가로 키보드로 앱의 세로 공간이 180dp보다 작아지면 공통 페이지의 저장 영역을 옆으로 옮겨 입력란을 확보합니다. 버튼 규격과 입력 컴포넌트의 상태는 유지합니다. 라이브러리 다운그레이드·DB 이전·백업 형식 변경은 없습니다.

## 검사 범위

다음 표는 이번 최소 지원 범위를 확정하는 호환성 검사의 범위입니다. 일반 릴리즈의 필수 검사를 자동으로 이 표 전체로 확대하지 않습니다. 이후 변경은 관련 OS·기능부터 로컬에서 확인하고, 릴리즈 후보 검증은 기존 운영 가이드를 따릅니다.

| OS | API | 필수 검사 |
| --- | --- | --- |
| Android 11 | 30 | 전체 UI 기본·1.5배, 서명 APK 신규 설치, 실제 프로세스 복구, 좁은 화면 |
| Android 12 | 31 | 핵심 회귀 기본·1.5배, 서명 APK 신규 설치·기존 APK 덮어 설치 |
| Android 12L | 32 | 핵심 회귀 기본·1.5배, 서명 APK 신규 설치, 태블릿 크기·실제 창 크기 변경 |
| Android 13 | 33 | 핵심 회귀 기본·1.5배, 서명 APK 신규 설치, 알림 권한 |
| Android 14 | 34 | 핵심 회귀 기본·1.5배, 서명 APK 신규 설치, 알림 권한 |
| Android 15 | 35 | 전체 UI 기본·1.5배, 서명 APK 신규·덮어 설치, 실제 프로세스 복구 |
| Android 16 | 36 | 전체 UI 기본·1.5배, 서명 APK 신규 설치 |
| Android 17 | 37 | 전체 UI 기본·1.5배, 서명 APK 신규·덮어 설치, 실제 프로세스 복구, 태블릿 크기·실제 창 크기 변경 |
| Android 16 / 16KB | 36 | 실제 페이지 크기 16384 확인, 서명 APK 설치·기록·백업·권한 |

각 일반 OS에서 별도 캘린더 권한 거절 검사도 수행합니다. 핵심 회귀의 정확한 메서드 목록은 `scripts/test-compatibility.py`의 `CORE`이며 실행 결과에 예상 이름과 실제 이름을 함께 저장합니다. 전체 UI는 같은 파일의 `FULL`에 등록한 모든 클래스의 테스트 메서드를 실행합니다. 숫자는 고정 통과 기준이 아니며 소스에서 다시 계산합니다.

밝게·어둡게, 회전, 입력·저장·키보드, 초안, 재고, 일정, 잠금·화면 보호, 위젯을 기존 UI 검사로 확인합니다. 실제 파일 선택기의 가져오기·내보내기·백업 폴더 연결과 OS 알림 허용·거절·철회는 서명 APK를 조작하는 호스트 검사로 확인합니다. Google 실제 계정 OAuth·웹 반영, 제조사 키보드, 실제 생체 센서, 폴더블 힌지, 장시간 제조사 절전은 별도 실기기·서비스 미검증 범위입니다.

## 로컬 실행

JDK 17과 프로젝트 `.tools/android-sdk`를 사용합니다. `sdkmanager`로 각 API의 `google_apis;arm64-v8a` 이미지를 설치합니다. API 37은 `android-37.0`, 16KB 이미지는 `google_apis_ps16k`입니다. 베타·Canary 이미지를 정식 OS 결과에 섞지 않습니다.

API 37은 Command-line Tools 20 이상과 에뮬레이터 메모리 4GB를 사용합니다. 구형 도구 19는 `37.0`을 API 0으로 잘못 기록하여 하드웨어 가속 없이 부팅에 실패할 수 있습니다. 실행기는 설치된 안정 도구 중 가장 최신 것을 선택하고, 전용 AVD의 이미지 경로가 일치할 때만 잘못된 메타데이터를 원본 보관 후 고칩니다. 이번 실행에는 도구 23.0·Emulator 37.1.11을 사용했습니다. [공식 Emulator 변경 기록](https://developer.android.com/studio/releases/emulator)

```sh
./scripts/build.sh :app:testDebugUnitTest :app:lintDebug :app:lintRelease \
  :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease \
  :widget-test-host:assembleDebug -PwidgetHost

python3 scripts/compatibility-emulator.py start --api 30
python3 scripts/test-compatibility.py \
  --serial emulator-5590 --avd perilog_compat_api30 --api 30 \
  --suite full --output .tools/compatibility/실행ID/api30-full \
  --apk .tools/compatibility/실행ID/artifacts/debug.apk \
  --test-apk .tools/compatibility/실행ID/artifacts/tests.apk
python3 scripts/compatibility-emulator.py stop --api 30
```

빌드 후 APK를 실행별 `artifacts/`에 복사하여 해시를 고정한 다음 위 명령의 경로를 사용합니다. `실행ID`는 실제 새 폴더 이름으로 바꿉니다. 같은 결과 폴더를 재사용하면 검사기가 거부합니다. 실패 자료는 유지하고 수정·재시도에는 새 폴더를 사용합니다. 앱이나 APK가 바뀌면 이전 결과를 새 후보의 통과로 합치지 않습니다.

- `--suite core`: 중간 OS의 핵심 회귀입니다.
- `--suite permissions --profile normal`: 사전 권한이 없는 가상 앱에서 캘린더 거절을 검사합니다.
- `--suite layout --layout tablet`: 태블릿 크기의 화면·위젯을 기본·큰 글씨에서 확인합니다. `--layout compact`는 폭 360dp입니다. 원래 화면 크기·밀도는 종료 시 복구합니다.
- `scripts/test-compatibility-window.py --serial <시리얼> --avd <전용 AVD 이름> --apk <고정한 개발 APK> --output <새 결과 폴더>`: 설치 파일 해시를 확인하고 실제 freeform 작업 창을 넓게→좁게→넓게 바꾸면서 미저장 입력 보존과 취소를 확인합니다. 작업 창의 요청 좌표와 실제 좌표를 대조하며, 제목 표시줄이 차지하는 공간은 앱 화면 좌표와 구분합니다. 앱의 실제 폭·높이가 줄어들었다가 원래 크기로 돌아오는지도 검사합니다. 폴더블 힌지 검증을 대신하지 않습니다.
- `--page-size 16384`로 기기를 시작하면 AVD 이름에 `_16k`가 붙습니다. 실제 `getconf PAGE_SIZE`가 16384가 아니면 부팅 확인을 통과하지 않습니다.
- `PERILOG_PROCESS_RESULTS_DIR`로 `scripts/test-process-restore.py`의 결과 위치를 실행별로 지정할 수 있습니다. 결과에서 실제 PID 교체와 초안 복구를 확인합니다. API 30은 `run-as`의 프로세스 종료를 SELinux가 막으므로 전용 `perilog_compat_` 테스트 이미지에서만 ADB root를 사용합니다. 중지된 Activity의 저장 상태와 PID를 다시 확인한 뒤 그 프로세스만 종료하며, `force-stop`이나 앱 데이터 초기화로 대체하지 않습니다.

서명 APK 검사는 다음 명령을 사용합니다. `--previous-apk`를 추가하면 기존 앱에 가상 자료를 넣은 뒤 삭제 없이 후보를 덮어 설치합니다. 이전 APK의 minSdk가 검사 OS보다 높으면 업그레이드는 해당 없음으로 기록하고 신규 설치·백업 복원을 확인합니다.

```sh
python3 scripts/test-compatibility-system.py \
  --serial emulator-5590 --avd perilog_compat_api30 \
  --apk .tools/compatibility/실행ID/artifacts/release.apk \
  --output .tools/compatibility/실행ID/api30-system
python3 scripts/check-apk-pages.py .tools/compatibility/실행ID/artifacts/release.apk \
  --output .tools/compatibility/실행ID/page-alignment.json
```

검사기는 이름이 `perilog_compat_`로 시작하며 지정한 이름과 일치하는 전용 에뮬레이터만 허용합니다. UI 검사는 그 기기의 개발 앱 자료를 초기화합니다. 서명 APK 검사는 기존 설치가 있으면 중단하며, 해당 전용 기기의 합성 자료임을 확인한 재시도만 `--reset-fixture`를 지정합니다. 기존 개발·미리보기 AVD와 사용자 실제 자료는 대상이 아닙니다.

## 판정과 근거

명령 종료 코드만으로 성공을 판단하지 않습니다. UI 검사에는 예상 테스트 이름 전체의 종료 결과, JUnit 성공 요약, 정상 instrumentation 종료가 모두 필요합니다. 실패·오류·생략·중복·누락·중단·보고서 부재는 실패입니다. 실행기는 미완료 검사를 통과로 만들지 않으며 Gradle 재빌드 없이 지정 APK만 설치합니다.

테스트 전용 Espresso는 3.7.0을 명시합니다. Compose의 간접 의존성 3.5.0은 Android 17에서 제거된 내부 메서드를 호출해 앱 조작 전에 실패했습니다. 시스템 인증 창은 실제 PIN으로 확인하며, Android 17의 새 숫자 키패드도 직접 조작합니다. 테스트 APK를 보완한 경우 별도 파일·해시·소스 기록을 남기고, 앱 APK의 바이트가 그대로인지를 확인합니다. [공식 AndroidX Test 버전](https://developer.android.com/jetpack/androidx/releases/test)

서명 APK 검사는 설치된 `base.apk`와 고정 파일의 바이트, 기존 인증서, 신규 설치·복원, DB 무결성·모든 기존 필드, UID·최초 설치 시각, 초안·설정, 보호 백업, 실제 SAF 권한과 폴더 재선택 없는 새 백업을 확인합니다. DataStore의 업데이트 조회 메타데이터만 비교에서 제외합니다. 새 백업 JSON의 생성 시각 외 값은 동일해야 합니다.

16KB 정적 검사는 APK ZIP 정렬과 모든 64비트 네이티브 라이브러리의 ELF 적재 구간을 검사합니다. 32비트 라이브러리는 별도로 보고하며 16KB 런타임의 대상으로 간주하지 않습니다. 정적 통과는 실제 16KB 실행 검사를 대신하지 않습니다. [Android 16KB 지원 안내](https://developer.android.com/guide/practices/page-sizes)

검사 로그·JUnit XML·실패 화면·가상 자료는 `.tools/compatibility/<실행ID>/`에 보관하고 공개 문서에는 결과와 출처만 남깁니다. GitHub Actions는 기존처럼 수동 진단 전용을 유지합니다. 이번 후보를 릴리즈로 게시하려면 별도로 [로컬 검증·배포 운영 가이드](release.md)를 따라야 합니다.
