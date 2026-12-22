# 도봉 테코 (Dobong Teco)

[Jump2540/teco](https://github.com/Jump2540/teco)의 아키텍처와 모노크롬 에디토리얼 UX(다크/라이트 페이퍼 테마, 6탭 내비게이션, Keystore 암호화 보관함, 정밀 알람 및 병렬 스웜 엔진)를 **도봉구시설관리공단 (`yeyak.dobongsiseol.or.kr`)** 전용으로 완전 재구축한 Android 네이티브 + 하이브리드 앱입니다.

## 산출물 (APK)

- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk` (`5.16 MB`, `com.dobong.teco`, `v1.0.0`)
- **Release APK**: `app/build/outputs/apk/release/app-release.apk` (`1.58 MB`, R8 축소/난독화 적용)
  - 현재 Release APK는 로컬 릴리스 키스토어가 지정되지 않아 debug 서명으로 패키징됩니다. 배포용 정식 서명은 Gradle 프로퍼티(`dobongTecoStoreFile`, `dobongTecoStorePassword`, `dobongTecoKeyAlias`, `dobongTecoKeyPassword`) 또는 환경변수(`DOBONG_TECO_KEYSTORE_PATH` 등)로 주입하세요.

## 주요 기능 (6탭)

1. **실행 (Exec)**: 실시간 밀리초 카운트다운, 서버 시계 편차(`HTTPS Date` RTT 3회 최소값) 보정, `AlarmManager.setAlarmClock` 기반 Doze 우회 정밀 알람 + **T-35초 사전 워밍업**, 테스트(`DRY-RUN`) / 실전(`LIVE`) 안전 토글, 실시간 스웜 모니터(워커 1~4, 시차 0~250ms, 정찰 Scout).
2. **현황 (Dash)**: 세션/활성 작업/월 4회 한도/서버 편차 KPI, 월 예약 한도 진행바, 전체 세션 점검·시계 보정·실시간 잔여석 조회·마이페이지 원탭 도구, 시설별 오픈 일정.
3. **세션 (Sessions)**: 비밀번호 및 `PHPSESSID` 쿠키를 WebView `localStorage`가 아닌 **Android Keystore AES-256-GCM**에만 암호화 보관. 다중 계정 등록/점검/재로그인/삭제 지원.
4. **작업 (Tasks)**: 검색/필터(`전체`/`오픈정각`/`취소감시`/`실내`/`실외`), **4단계 작업 등록 마법사**(시설·날짜+실시간 잔여석 조회 → 코트·연속시간·폴백 → 계정·방식 → 최종 확인 및 예상 요금), **스마트 자동 배정**(다중 계정 × 코트 균등 분배).
5. **예약 (Reservations)**: 실서버 `/mypage/rlist.php` + `/mypage/rhistory.php` 조회(`결제대기` 6시간 결제 경고), 실행 리포트(`rstate`, RTT, 페이로드 미리보기), 오프라인 규칙·페이로드 시뮬레이터.
6. **설정 (Settings)**: 다크/라이트 테마 실시간 전환(네이티브 상태바/내비게이션바 동기화), 서버 시계 보정 토글, Android 권한 진단(`배터리 최적화 예외`, `정확한 알람`, `알림 권한`, 제조사 안내), Discord HTTPS 웹훅 알림, 자격 증명 제외 JSON 백업/복원.

## 검증된 도봉구시설관리공단 시설 (`c_id`)

| `c_id` | 시설명 | 오픈 기준(일반) | 비고 |
| --- | --- | --- | --- |
| `05` | 다락원체육공원 | 매월 23일 09:00 | 실내코트 1~3(평일 12~13시 클리닝타임, 주말 21시 마감), 실외코트 4~8, 다락원축구장(최소 2h) |
| `01` | 창동문화체육센터 | 매월 16일 10:00 | G.X 스튜디오, 풋살구장(최소 2h), 스크린 1~3 |
| `02` | 도봉동 실내스포츠센터 | 매월 23일 10:00 | 실내체육관(최소 2h) |
| `07` | 창골운동장 | 매월 16일 16:00 | 창골축구장·풋살구장(최소 2h) |
| `11` | 도봉동 실내스포츠센터 별관 | 매월 10일 09:00 | 현장 목록 연동 |
| `12` | 쌍문종합체육센터 | 매월 22일 10:00 | 최소 3h |

## 보안 및 전송 설계

- **엄격한 TLS 유지 (우회 없음)**: `yeyak.dobongsiseol.or.kr` / `www.dobongsiseol.or.kr` Apache 서버가 중간 인증서를 생략하여 전송하므로, 공식 **DigiCert GeoTrust G5 TLS RSA4096 SHA384 2022 CA1** 중간 인증서(`app/src/main/res/raw/geotrust_g5_ca1.pem`)만 번들링해 `network_security_config.xml` 및 `DobongTlsFactory`에서 시스템 루트 CA 체인 검증을 엄격히 통과하도록 구성했습니다.
- **CSP 및 브리지 보호**: WebView는 `WebViewAssetLoader`로 로컬 자산을 서빙하며 `script-src 'self'; connect-src 'none';` CSP를 적용하고, `onReceivedSslError`는 항상 `handler.cancel()`을 호출합니다.
- **안전 기본값**: 기본 실행 모드는 `DRY-RUN`이며 `LIVE` 즉시 실행 시 확인 모달을 거칩니다. `ExecutionJournal`이 실전 실행 중 프로세스 종료를 감지하면 중복 예약을 막기 위해 자동 재전송하지 않고 `RECOVERY_NEEDED` 상태로 보고합니다.
- **BOM 처리**: `ajax.rent.day.state.new_re_202607.php` 및 `ajax.day.rent.list_re_202607.php` 응답의 UTF-8 BOM(`EF BB BF`)을 자동 제거합니다.

## 오픈 정각(`09:00`) 실전 사용 절차

1. APK 설치 후 **[설정]** 탭에서 `배터리 최적화 예외`, `정확한 알람`, `알림 권한`을 모두 허용합니다.
2. **[세션]** 탭에서 공단 아이디/비밀번호를 추가해 로그인(`세션 정상`)을 확인합니다.
3. **[작업]** 탭에서 원하는 날짜·코트·시간(최대 4시간 연속)과 폴백 전략을 등록합니다.
4. **[실행]** 탭에서 먼저 **`테스트 실행(DRY-RUN)`** 으로 슬롯 매칭과 페이로드를 확인합니다.
5. 실전 오픈 전 상단 배지를 **`LIVE`** 로 전환하고 목표 시각(`23일 09:00:00`)에서 **`실전(LIVE) 예약 대기 시작`** 을 누릅니다.
6. 예약 성공(`rstate=4444`) 알림을 받으면 **6시간 이내** 앱의 **[마이페이지 열기]** 버튼으로 결제를 완료하세요.

## 빌드 및 테스트 명령

```powershell
# 프론트엔드 빌드 & 검증
node frontend/build.mjs
node --test tests/tool_frontend.test.mjs

# Android 단위 테스트, Lint, Debug & Release APK 빌드
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon --console=plain
```

## 검증 결과 요약 (2026-12-23)

- **Node 프론트엔드 테스트**: `4/4 PASS` (CSP, 6탭/모달, 자격 증명 비저장, 시설 ID)
- **Kotlin JUnit 단위 테스트**: `15/15 PASS` (`DobongHttpClientTest`, `ParallelAgentCoordinatorTest`, `DobongRuleGuardAndJournalTest`, `CoreSecurityAndUtilsTest`)
- **Android Lint (`lintDebug`)**: `0 errors`, `24 warnings` (의도된 동기 `.commit()`, `CustomX509TrustManager` 엄격 PKIX, 의존성 버전 등)
- **실서버 읽기 전용 엄격 TLS 검증 (`LiveSmokeTest`)**:
  - `PING`: RTT `53ms`, 편차 `-0.61s` (`success=true`)
  - `CAL 2026-12` / `2027-01`: 각 `31일`, `rent_start=202612230900` (`success=true`)
  - `SLOTS 2026-12-24`: `rstate=1`, `totalCount=128`, `9개 코트`, RTT `94ms`, 빈 슬롯 `52개` (`실내코트1 1/16`, `실외코트4~8`, `다락원축구장 10/16`)
- **UI 시각 검증 (Headless Chrome 412×915 & 360×800)**: 다크/라이트 10장 캡처, 콘솔 오류 `0건`, 가로 넘침 `0건`
