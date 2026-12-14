# 이슈 #133 — 충전 내역에서 결제수단과 상태를 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/133
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

D5의 결제 연결을 사용한다. `charge_payment_id`가 비어 있는 원장의 충전만 무료로 표시하고, 연결된 줄은 저장된 결제의 수단·상태·포트원 결제 번호를 읽는다. D8에 따라 자동 취소에는 원장 줄과 충전 후 잔액이 없다. PRD의 충전 내역 결정에 따라 원장 줄에는 원장 시각, 자동 취소에는 결제 시작 시각을 쓴다.

### 타입

- `GET /api/me/points/charges?year={year}&month={month}&cursor={cursor}`의 응답은 `HistoryPage<ChargeHistoryItem>`이다. 요청의 선택값인 커서(다음 페이지를 읽기 위한 마지막 항목의 식별자)는 `L-{원장 ID}` 또는 `P-{결제 행 ID}`다. 한 번에 20건을 반환하며, `hasMore`가 참이면 마지막 항목의 `id`를 다음 요청에 쓴다.
- `PointHistoryController.charges(LoginMember member, int year, int month, String cursor)`와 `PointHistoryService.charges(long memberId, HistoryPeriod period, HistoryPeriod.ChargeCursor cursor)`는 `HistoryPage<ChargeHistoryItem>`을 반환한다. `HistoryPeriod.ChargeCursor.parse(String)`는 입력이 생략되면 null, 유효한 입력이면 출처와 양의 정수 ID를 반환한다.
- `PointMapper.findCharges(long memberId, HistoryPeriod period, HistoryPeriod.ChargeCursor cursor)`는 같은 회원과 월 안의 기록을 시각 내림차순, L 우선, 출처별 숫자 ID 내림차순으로 최대 21건 반환한다.
- `ChargeHistoryItem(String id, OffsetDateTime chargedAt, long amount, Long balanceAfter, String paymentId, String method, String status)`. 무료 항목의 `paymentId`와 자동 취소 항목의 `balanceAfter`는 null이다. 수단은 `KAKAOPAY`·`TOSSPAYMENTS`·`NICEPAYMENTS`·`FREE`, 상태는 `CREDITED`·`CANCELLING`·`CANCELLED`·`REJECTING`·`REJECTED`다.
- 화면 API `fetchChargeHistory(period: HistoryMonth, cursor?: string, signal?: AbortSignal): Promise<HistoryPage<ChargeHistoryItem>>`에서 항목의 `id`는 문자열, `chargedAt`은 시각 문자열, `balanceAfter`는 `number | null`, `paymentId`는 `string | null`이다. `MyPointsPage`는 별도 Props를 받지 않는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 커서가 비어 있거나 허용된 접두사와 양의 정수 ID 형식에 맞지 않음 | `INVALID_INPUT` | 400 |
| 커서의 항목이 해당 회원과 월의 조회 대상에 없음 | 빈 페이지 | 200 |

## 범위 확인

충전 내역 API·매퍼 조회·화면·내역 테스트와 결제 회원·시각·ID 색인을 다룬다. 사용 내역의 숫자 `beforeId`와 응답은 유지한다. 결제 상태 전환과 포인트 계정 갱신은 범위 밖이며, 취소 버튼과 `cancellable`·`cancelFailed`는 #134에서 한다. 실제 포트원 호출은 미검증이다.

## 테스트 시나리오

### 정상

- [x] [정상] `charges` — should return paid and free charges with their payment details when both were credited
- [x] [정상] `charges` — should show a rejected limit payment without a balance when it has no ledger entry
- [x] [정상] `charges` — should show both automatic cancellation states without balances when the member has no hold account
- [x] [정상] `charges` — should preserve the linked payment status and ledger balance when a credited charge is being cancelled or was cancelled
- [x] [정상] `MyPointsPage` — should show charge columns in order with Korean payment methods and statuses when the charge tab is opened

### 경계

- [x] [경계] `charges` — should return twenty items then one without gaps or duplicates when fifteen ledger charges and six automatic cancellations share a page boundary
- [x] [경계] `charges` — should use ledger and payment start times respectively when charges cross Korean midnight into December
- [x] [경계] `MyPointsPage` — should show a dash in the balance column when an automatic cancellation has no resulting balance

### 예외

- [x] [예외] `charges` — should return no items when payments are only ready expired or failed
- [x] [예외] `charges` — should return no items when a ledger or payment cursor belongs to another member
- [x] [예외] `charges` — should return invalid input when a cursor is malformed even without a hold account

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `charges` — should return no items when payments are only ready expired or failed | `backend/src/main/java/com/livestream/donation/PointHistoryService.java:18`의 보유 계정 조회와 `backend/src/main/resources/mapper/donation/PointMapper.xml:27`의 원장 조회는 원장 없는 결제를 반환하지 않는다. | #77 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 카카오페이 충전과 무료 충전 2건을 최근순으로 반환하고 구분·상태를 표시 | 테스트 | `return paid and free charges`. 5,000P·1,000P는 예시값이다. |
| 2. 상한으로 자동 취소된 결제의 상태와 빈 잔액 표시 | 테스트 | `show a rejected limit payment` 및 `show a dash in the balance column`. 포인트 상한 판정은 선행 이슈에서 처리한다. |
| 3. READY·EXPIRED·FAILED 제외 | 테스트 | `return no items when payments are only ready expired or failed`. |
| 4. 섞인 21건을 커서로 20건·1건씩 중복과 누락 없이 반환 | 테스트 | `return twenty items then one without gaps or duplicates`. 19건과 20건의 한 페이지 응답은 기존 통합 테스트에서 문자열 ID로 계속 확인한다. |
| 5. 한국 시간 월 경계 | 테스트 | `use ledger and payment start times respectively`. 자정 직전·정각·직후를 확인한다. |
| 6. 타 회원 커서 격리, 잘못된 커서에 400 INVALID_INPUT | 테스트 | `return no items when a ledger or payment cursor belongs to another member` 및 `return invalid input when a cursor is malformed`. |
| 7. 화면 열 순서와 네 결제수단 표기 | 테스트 | `show charge columns in order with Korean payment methods and statuses`. |

**커버리지:** AC 7개 / 시나리오 11개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 금액 불일치 자동 취소 시 보유 계정이 만들어지지 않음 | 시나리오 | `show both automatic cancellation states without balances`와 `return invalid input when a cursor is malformed`. |
| 회원 취소 상태에서 잔액이 현재 계정 잔액으로 덮임 | 시나리오 | `preserve the linked payment status and ledger balance`. |
| 같은 시각의 두 출처가 페이지 경계에서 빠짐 | 시나리오 | `return twenty items then one without gaps or duplicates`. |

## Red 기록

### 러너 결과

- 백엔드 종료 코드 1. 통합 테스트 24개 중 18개 실패. 추가 테스트 중 자동 취소 누락, 결제 연결 정보 누락, 문자열 ID 불일치, 계정이 없을 때 잘못된 커서의 200 응답, 타 회원 커서가 무시된 결과를 확인했다. 기존 테스트 10개는 충전 내역의 문자열 ID 계약과 맞지 않아 실패했다.
- 프론트엔드 종료 코드 1. 화면 테스트 10개 중 3개 실패. 새 열의 부재, null 잔액에 대한 렌더링 오류, 기존 페이지 테스트의 충전 포인트 열 위치 불일치를 확인했다.
- 시나리오 11개와 추가 테스트 11개가 일치한다. 기존 API와 화면에 도달해 새 계약의 차이를 관찰할 수 있어 stub을 만들 필요가 없었다.

### 기존 구현으로 통과

- `should return no items when payments are only ready expired or failed` — `backend/src/main/resources/mapper/donation/PointMapper.xml:27`의 원장 조회.

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

- Oracle 통합 테스트 24개 및 화면 테스트 10개 통과. 새 시나리오 11개를 모두 확인했다.
- 프론트엔드 타입 검사 오류 0개. 변경 범위의 프론트엔드 린트 오류 0개, 기존 결제 효과의 경고 2개.
- 하네스 커버리지 명령 미설정으로 커버리지는 미측정이다.
- 실제 포트원 호출은 미검증이다.
