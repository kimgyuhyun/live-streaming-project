# 이슈 #129 — 무료 충전은 설정으로 켰을 때만 쓴다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/129
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

PRD 「결제 충전의 작은 결정」이 조회 응답과 무료 충전 설정의 기본값을 정한다. 무료 충전을 끈 경우 D2의 같은 요청 기록을 만들기 전에 차단한다. 충전을 켠 경우 기존 D1 잔액 규칙과 D3 원장 기록 방식을 적용한다.

### 백엔드

```java
// PointController
record ChargeOptionsResponse(List<String> methods, boolean freeCharge) {}
ChargeOptionsResponse chargeOptions();
ResponseEntity<String> charge(String key, ChargeRequest request, LoginMember loginMember);
```

`GET /api/me/points/charge-options`는 인증을 요구하고 `methods`를 빈 배열로 돌려준다. `freeCharge`는 `app.charge.free-enabled`에서 읽으며 설정이 없으면 `false`다. 개발 예시와 후원 부하 측정 실행 환경에서는 무료 충전을 켠다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 충전 방법 조회에 로그인 세션이 없음 | 기존 인증 응답 | 401 |
| 무료 충전이 꺼진 상태에서 충전 요청 | `FREE_CHARGE_DISABLED` | 404 |

### 프런트

```typescript
interface ChargeOptionsResponse {
  methods: string[]
  freeCharge: boolean
}

function fetchChargeOptions(): Promise<ChargeOptionsResponse>
```

`PointChargeModal`은 열릴 때 충전 방법을 읽는다. 기존 Props는 `balance: number`, `onClose: () => void`, `onCharged: (balance: number) => void`다. 조회가 끝나기 전이나 무료 충전을 쓸 수 없을 때는 제출을 막는다.

### 이 이슈에서 만들지 않는 것

결제수단을 표시하거나 결제창을 여는 동작은 #130 이후에 다룬다.

## 범위 확인

- 저장 구조 변경 없음
- API는 충전 방법 조회와 기존 충전의 비활성 응답
- 기존 파일은 `PointController`, `ErrorCode`, `application.yml`, `compose.yml`, `.env.example`, `perf/compose.donation.yml`, `api/points.ts`, `PointChargeModal.tsx`와 그 테스트, `MyPointsPage.test.tsx`, `MyPointsHistory.test.tsx`, `DonationModal.test.tsx`, `PointControllerTest`, `PointIntegrationTest`, `PointRequestIntegrationTest` 범위
- 요청 기록 차단은 컨트롤러에서 처리한다. 기존 테스트는 조회 응답 가짜, 조회 완료 대기, 무료 충전 설정과 버튼 이름 적용에 맞춘다.

## 테스트 시나리오

### 정상

- [x] [정상] `chargeOptions` — should return freeCharge true when free charging is enabled
- [x] [정상] `charge` — should return 201 and increase the balance by 5,000 when free charging is enabled
- [x] [정상] `PointChargeModal` — should offer 무료 충전하기 and charge when free charging is available

### 경계

- [x] [경계] `chargeOptions` — should return 200 with empty methods and freeCharge false when free charging is not configured
- [x] [경계] `PointChargeModal` — should show 지금은 충전할 수 없습니다 and disable submission when no charging method is available

### 예외

- [x] [예외] `chargeOptions` — should return 401 when a visitor who is not logged in reads charge options
- [x] [예외] `charge` — should return 404 FREE_CHARGE_DISABLED and leave points, ledger and request records unchanged when free charging is not configured

### 리뷰 후 추가

- [x] [예외] `PointChargeModal` — should keep the disabled button labeled 포인트 충전하기 and hide 무료 충전하기 while options are pending and when free charging is unavailable

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `charge` — should return 201 and increase the balance by 5,000 when free charging is enabled | `backend/src/main/java/com/livestream/donation/PointController.java:29` | #72, #74 |
| [예외] `chargeOptions` — should return 401 when a visitor who is not logged in reads charge options | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64` | #2 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 설정 없음 → 조회 200, 빈 배열, `freeCharge: false` | 테스트 | `chargeOptions` — should return 200 with empty methods and freeCharge false when free charging is not configured |
| 설정 켬 → 조회 `freeCharge: true`, 비로그인 401 | 테스트 | `chargeOptions` — should return freeCharge true when free charging is enabled, should return 401 when a visitor who is not logged in reads charge options |
| 설정 없음 → 5,000 충전 404 `FREE_CHARGE_DISABLED`, 보유 포인트·원장·요청 기록 유지 | 테스트 | `charge` — should return 404 FREE_CHARGE_DISABLED and leave points, ledger and request records unchanged when free charging is not configured. 5,000은 예시값이다. |
| 설정 켬 → 5,000 충전 201, 보유 포인트 5,000 증가 | 테스트 | `charge` — should return 201 and increase the balance by 5,000 when free charging is enabled. 5,000은 예시값이다. |
| 무료 충전만 가능 → 버튼에 “무료 충전하기”, 누르면 충전 | 테스트 | `PointChargeModal` — should offer 무료 충전하기 and charge when free charging is available |
| 충전 방법 없음 → “지금은 충전할 수 없습니다”, 버튼 비활성 | 테스트 | `PointChargeModal` — should show 지금은 충전할 수 없습니다 and disable submission when no charging method is available |

**커버리지:** AC 6개 / 시나리오 7개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 꺼진 동안 요청 기록이 생겨 같은 키를 다음에 쓰지 못한다 | 시나리오 | [예외] `charge` — should return 404 FREE_CHARGE_DISABLED and leave points, ledger and request records unchanged when free charging is not configured |
| 활성화된 상태에서 요청을 반복하면 포인트가 두 번 쌓인다 | 이미 막힘 | `backend/src/main/java/com/livestream/donation/PointController.java:32`에서 기존 D2 요청 기록을 사용한다. |

## Red 기록

백엔드 종료 코드 1. 충전 방법 조회 두 건은 미구현 예외, 꺼진 무료 충전은 404 대신 201로 실패했다. 프런트 종료 코드 1. 팝업의 충전 방법 조회 호출과 이용 불가 문구가 없어 새 테스트 두 건이 실패했고 관련 기존 테스트 39건은 통과했다.

### 기존 구현으로 통과

- `should return 201 and increase the balance by 5,000 when free charging is enabled` — `backend/src/main/java/com/livestream/donation/PointController.java:29`
- `should return 401 when a visitor who is not logged in reads charge options` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

기존 충전 내역 새로고침 테스트에 조회 완료를 기다리는 `waitFor` import를 추가했다. 재실행에서 기존 충전 내역 기대값은 통과했고 새 팝업 테스트 두 건만 위 이유로 실패했다.

## Green 기록

- 프런트 관련 파일 4개, 테스트 41건 통과.
- 백엔드 첫 실행에서 활성화 테스트가 바깥 컨텍스트의 MockMvc를 써 9건에 404가 돌아왔다. 활성화된 테스트 컨텍스트의 MockMvc로 요청을 보내도록 테스트 준비만 고쳐 `PointIntegrationTest`를 다시 실행했고 21건 모두 통과했다. 기본값 검사는 개발 환경에 활성화 설정이 있더라도 그 설정을 제외한 컨텍스트에서 실행했다.
- Docker Compose 2.39.4의 `config`로 일반 API의 환경변수 전달과 비활성 설정에서 후원 측정 구성의 API 두 대가 모두 활성화되는 것을 확인했다. 커버리지 명령은 구성되어 있지 않다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-13).

### AC 1 — 설정이 없을 때 충전 방법 조회가 200과 빈 결제 방법, `freeCharge: false`를 응답한다

✅ 충족
- 테스트: `should return 200 with empty methods and freeCharge false when free charging is not configured` (`backend/src/test/java/com/livestream/donation/PointIntegrationTest.java:221`).
- 구현: `backend/src/main/resources/application.yml:49`, `backend/src/main/java/com/livestream/donation/PointController.java:27`, `backend/src/main/java/com/livestream/donation/PointController.java:38`.
- 근거: 외부 무료 충전 설정을 제외한 Spring 컨텍스트에 실제 로그인 세션으로 조회한다. 상태와 JSON 전체를 엄격하게 검사한다. 기본값은 설정 파일에서 `false`로 해석되고 조회가 그 값을 사용한다.

### AC 2 — 설정을 켜면 `freeCharge: true`이고 비로그인 조회는 401이다

✅ 충족
- 테스트: `should return freeCharge true when free charging is enabled` (`backend/src/test/java/com/livestream/donation/PointControllerTest.java:68`), `should return 401 when a visitor who is not logged in reads charge options` (`backend/src/test/java/com/livestream/donation/PointIntegrationTest.java:231`).
- 구현: `backend/src/main/java/com/livestream/donation/PointController.java:38`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64`.
- 근거: MVC 테스트에 활성화 프로퍼티를 넣고 응답 JSON 전체를 검사한다. Red에서 통과한 인증 테스트는 새 경로에 세션 없이 요청하고 401을 직접 검사한다. 실제 응답은 보안 필터의 기본 인증 규칙을 거친다.

### AC 3 — 설정 없이 5,000포인트를 충전하면 404 `FREE_CHARGE_DISABLED`이고 포인트·원장·요청 기록에 변화가 없다

✅ 충족
- 테스트: `should return 404 FREE_CHARGE_DISABLED and leave points, ledger and request records unchanged when free charging is not configured` (`backend/src/test/java/com/livestream/donation/PointIntegrationTest.java:242`).
- 구현: `backend/src/main/java/com/livestream/donation/PointController.java:51`, `backend/src/main/java/com/livestream/common/error/ErrorCode.java:30`.
- 근거: 새 회원이 유효한 세션과 요청 키로 충전하고 상태와 에러 코드를 확인한다. Oracle에서 회원의 보유 포인트, 원장 행 수, 요청 기록 행 수를 각각 확인한다. 컨트롤러의 차단 지점이 요청 명령 생성과 `PointRequestGuard` 호출에 앞선다. 5,000은 예시값이다.
- 변이 검사: 가드가 없는 Red 실행에서 동일한 요청이 404 대신 201을 반환한 기록을 사용했다. Red와 Green의 POST 차이를 직접 비교했고, 비활성 테스트는 같은 MockMvc에 같은 요청을 보낸다. Green의 해당 XML에는 1건 실행, 실패 0건이 기록됐다.

### AC 4 — 설정을 켜고 5,000포인트를 충전하면 201이며 보유 포인트가 5,000 늘어난다

✅ 충족
- 테스트: `should return 201 and increase the balance by 5,000 when free charging is enabled` (`backend/src/test/java/com/livestream/donation/PointIntegrationTest.java:270`).
- 구현: `backend/src/main/java/com/livestream/donation/PointController.java:51`, `backend/src/main/java/com/livestream/donation/PointController.java:56`, `backend/src/main/java/com/livestream/donation/PointService.java:32`.
- 근거: Red에서 이미 통과한 충전 경로를 활성화한 Spring 컨텍스트의 MockMvc로 호출한다. 201과 충전액·응답 잔액 5,000을 검사하고 Oracle 잔액도 별도로 검사한다. 기존 요청 기록과 충전 서비스를 그대로 호출한다. 5,000은 예시값이다.

### AC 5 — 무료 충전만 켜진 팝업에서 “무료 충전하기”를 눌러 충전할 수 있다

✅ 충족
- 테스트: `should offer 무료 충전하기 and charge when free charging is available` (`frontend/src/components/PointChargeModal.test.tsx:55`), `should pass the new balance to onCharged when the charge succeeds` (`frontend/src/components/PointChargeModal.test.tsx:144`).
- 구현: `frontend/src/api/points.ts:20`, `frontend/src/components/PointChargeModal.tsx:45`, `frontend/src/components/PointChargeModal.tsx:53`, `frontend/src/components/PointChargeModal.tsx:157`.
- 근거: 팝업이 충전 방법을 조회하고 활성화 응답을 받은 뒤 정확한 이름을 가진 버튼을 활성화한다. 테스트는 버튼을 실제로 눌러 결과 잔액이 성공 콜백으로 전달되는 것을 확인한다.

### AC 6 — 충전 방법이 없으면 이용 불가 문구가 보이고 버튼이 잠긴다

✅ 충족
- 테스트: `should show 지금은 충전할 수 없습니다 and disable submission when no charging method is available` (`frontend/src/components/PointChargeModal.test.tsx:68`).
- 구현: `frontend/src/components/PointChargeModal.tsx:50`, `frontend/src/components/PointChargeModal.tsx:63`, `frontend/src/components/PointChargeModal.tsx:147`, `frontend/src/components/PointChargeModal.tsx:157`.
- 근거: 사용 가능한 방법이 없는 응답을 받은 뒤 문구와 버튼의 비활성 상태를 검사한다. 폼 제출 이벤트를 직접 보내도 충전 요청이 발생하지 않는지 확인한다.

### 요약

AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음

### 실행한 명령 목록

1. `gh issue view 129 --json title,body`로 AC 6개를 확인했다.
2. `Get-Content`로 `.claude/harness.json`, 시나리오 및 경계 판정 규칙을 읽고 `git status --short --branch`, `git log -4 --oneline`으로 검증 대상을 확인했다.
3. `rg -n`, `rg -n -C 4`, `Get-Content`로 각 테스트의 실제 단언, 라우트·환경설정, 인증 필터, 팝업의 조회와 제출 분기를 확인했다.
4. `git diff 337766d..403df9d -- backend/src/main/java/com/livestream/donation/PointController.java backend/src/test/java/com/livestream/donation/PointIntegrationTest.java`로 Red와 Green의 가드, AC 3 요청 및 단언을 비교했다. `Get-ChildItem backend/build/test-results/test -Filter '*DisabledCharge.xml'`과 `Get-Content`로 Green 결과 1건, 실패 0건을 확인했다.
5. `node C:/tdd-harness/scripts/check-scenarios.mjs 129 main --collected 7`로 시나리오와 추가 테스트 7개가 일치함을 확인했다.


---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 저장 구조 없음 — 마이그레이션 diff 없음
- ✅ 충전 방법 조회 및 꺼짐 응답 — `backend/src/main/java/com/livestream/donation/PointController.java`, `backend/src/main/java/com/livestream/common/error/ErrorCode.java`
- ✅ 무료 충전 설정 — `backend/src/main/resources/application.yml`, `compose.yml`, `.env.example`, `perf/compose.donation.yml`
- ✅ 충전 방법 조회와 팝업 — `frontend/src/api/points.ts`, `frontend/src/components/PointChargeModal.tsx`
- ✅ 설정 격리와 활성 컨텍스트에서 기존 테스트 실행 — `backend/src/test/java/com/livestream/donation/PointControllerTest.java`, `backend/src/test/java/com/livestream/donation/PointIntegrationTest.java`, `backend/src/test/java/com/livestream/donation/PointRequestIntegrationTest.java`
- ✅ 팝업 조회 가짜, 응답 대기 및 허용된 버튼 이름 변경 — `frontend/src/components/PointChargeModal.test.tsx`, `frontend/src/components/DonationModal.test.tsx`, `frontend/src/pages/MyPointsPage.test.tsx`, `frontend/src/pages/MyPointsHistory.test.tsx`

### 🔴 1 — 꺼진 무료 충전 방식 이름이 팝업에 노출된다

- 위치: `frontend/src/components/PointChargeModal.tsx:45`, `frontend/src/components/PointChargeModal.tsx:147`, `frontend/src/components/PointChargeModal.tsx:157`
- 상황: 설정을 생략한 기본 환경에서 충전 팝업을 열면, 조회 대기 중과 `{methods: [], freeCharge: false}`를 받은 뒤 모두 버튼에 “무료 충전하기”가 보인다. 이슈는 설정을 켰을 때 무료 충전 방식을 화면에 보이고, 방법이 없는 상태에는 안내 문구와 비활성 버튼을 요구한다.
- 근거: 조회 상태는 제출 가능 여부와 안내 표시를 결정한다. 버튼은 그 상태와 별개로 “무료 충전하기”를 고정 표시한다. 기존 일반 “포인트 충전하기” 버튼을 잠근 채 유지하고, 조회에서 무료 충전을 확인했을 때만 이름을 바꾸면 두 조건이 함께 성립한다.
- 제안 시나리오: - [ ] [예외] `PointChargeModal` — should keep the disabled button labeled 포인트 충전하기 and hide 무료 충전하기 while options are pending and when free charging is unavailable

### 요약

🔴 1 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

꺼짐 분기는 `PointRequestCommand`를 만들고 `PointRequestGuard.handle`을 호출하기 전에 404로 끝난다. 켜짐 분기의 기존 D2 요청 선점, 재생, 한도 판정을 유지한다. 충전 방법 조회의 인증은 기존 `SecurityConfig.anyRequest().authenticated()`가 적용한다.

### 판단하지 않은 것

- 비밀값·의존성 감사는 보안 점검 단계가 맡는다.
- 결제사 선택, 결제 처리와 측정 실행은 #129 범위 밖이다.

### 실행한 명령 목록

1. `Get-Content`로 하네스 설정과 시나리오의 서명 및 위험 절, 컨벤션, 후원 PRD의 D1~D3과 결제 충전 결정을 확인했다.
2. `git status --short --branch`, `git log -1 --oneline`, `git diff main...HEAD --stat`으로 대상 브랜치, 구현 커밋과 변경 파일 16개를 확인했다.
3. `gh issue view 129 --json title,body`로 변경 범위, 자율 루프 중지 조건, 무료 충전 표시 규칙을 확인했다.
4. `git diff main...HEAD -- .env.example backend/src/main compose.yml perf/compose.donation.yml`, `git diff main...HEAD -- frontend/src`, `rg -n`으로 설정, HTTP 경로, 가드 호출 순서 및 팝업 렌더링을 확인했다.
5. `git diff main...HEAD --diff-filter=M --unified=0`의 기존 테스트 변경과 `git diff main...HEAD --name-status`를 대조했다. 기존 동작 단언은 유지되며 이름 변경은 허용 범위다.
6. 마이그레이션, `PointRequestGuard.java`, `PointMapper.xml`을 지정한 `git diff main...HEAD` 출력은 비어 있었다. `git diff --check main...HEAD`도 출력 없이 통과했다.

### 결함 처리

- 🔴 1 고침. Red에서 일반 충전 버튼을 찾지 못해 실패했다. 조회 대기와 무료 충전 꺼짐에는 일반 충전 버튼을 잠그고, 무료 충전을 쓸 수 있을 때만 버튼 이름을 바꾼다. 수정 후 관련 프런트 테스트 42건이 통과했다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

- 🔴 0 / 🟡 0. 자바와 TypeScript 타입 검사 오류 0건. `npm audit` 취약점 0건. Trivy 0.70.0은 기존 Gradle 예외를 적용한 결과 취약점 0건.
- ⚪ 기존 Gradle 감사 예외 6건은 `backend/.trivyignore.yaml`에 근거와 2027-03-10 재검토 기한이 있다. 의존성 추가나 버전 변경은 없다.
- 새 조회는 기존 인증 필터를 거친다. 무료 충전 차단은 요청 키 선점보다 앞에 둔다. 변경분에 비밀값·로그 추가가 없고 실제 `.env` 변경도 없다.
- 전체 검증에서 백엔드 테스트 1,020건, 프런트 테스트 396건이 통과했다. 백엔드 빌드, 프런트 lint·빌드, 후원 부하 측정 설정 lint도 통과했다.

전체 검증: {verify} 통과, 코드 지문 987ed6ea4c3fec0184888f76e242809a3d3c4de9

