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
