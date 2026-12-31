# 이슈 #73 — 방송 중인 채널에 후원하면 보유 포인트가 줄고 스트리머 적립 포인트가 는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/73
> PRD: `docs/result/prd/donation.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **PRD D3(계정 행 + 단식 원장)** — `donation` 테이블. 후원 한 건 = 원장(포인트가 움직인 기록을 한 줄씩 쌓는 장부) 2줄(후원자 `HOLD` −, 스트리머 `EARN` +) + `donation` 1줄, 같은 `transfer_id`, 같은 트랜잭션. `EARN` 행은 `MERGE`로 만든다. 후원자 `HOLD`가 없으면 보유 0과 같다(부족).
- **PRD D1(조건부 UPDATE)** — `HOLD` 차감은 `SET balance = balance - :amount WHERE ... AND balance >= :amount RETURNING ...`, 0행이면 `POINT_INSUFFICIENT`. 잠그는 순서는 언제나 `HOLD` → `EARN`. UPDATE에 `timeout="3"`. 방어 전 ①②③ 재현을 먼저 한다(`defect-repro`).
- **PRD 작은 결정** — 응답 201 `{donationId, amount, balance}`, 실패 `{code, message}`. 오류 코드·문구는 사양 8절 표. 방송 중 확인은 트랜잭션 안에서 DB(`ended_at IS NULL`). 닉네임은 트랜잭션 안에서 `member`를 읽어 남긴다. 화면은 `PointChargeModal`과 같은 틀의 `DonationModal`, 금액 규칙은 `donationRules.ts`.
- **이슈 본문 "이 이슈에서 정한 것"** — 확인 순서: 금액·메시지 → 채널 있음 → 내 채널 아님 → 진행 중 방송 → `HOLD` 조건부 차감 → `EARN` `MERGE` 후 더하기 → 원장 `DONATE`·`RECEIVE` + `donation`.

### DB

`V12__create_donation.sql`

```sql
CREATE TABLE donation (
    id              NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id     NUMBER            NOT NULL,
    donor_member_id NUMBER            NOT NULL,
    channel_id      NUMBER            NOT NULL,
    broadcast_id    NUMBER            NOT NULL,
    amount          NUMBER(19)        NOT NULL,
    message         VARCHAR2(1000 CHAR),          -- 빈 메시지는 Oracle이 NULL로 저장한다
    donor_nickname  VARCHAR2(12 CHAR) NOT NULL,
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT uk_donation_transfer UNIQUE (transfer_id),
    CONSTRAINT fk_donation_donor     FOREIGN KEY (donor_member_id) REFERENCES member (id),
    CONSTRAINT fk_donation_channel   FOREIGN KEY (channel_id) REFERENCES channel (id),
    CONSTRAINT fk_donation_broadcast FOREIGN KEY (broadcast_id) REFERENCES broadcast (id)
);
CREATE INDEX idx_donation_channel   ON donation (channel_id, created_at, id);
CREATE INDEX idx_donation_donor     ON donation (donor_member_id, created_at, id);
CREATE INDEX idx_donation_broadcast ON donation (broadcast_id);
```

### 타입

```java
// ── com.livestream.common.text ──────────────────────────
// ChatWebSocketHandler의 private normalize·visibleLength를 옮긴다. 채팅도 이것을 쓴다(동작 그대로)
public final class MessageText {
    static String normalize(String text);    // 제어 문자(\p{Cc}) → 공백, 앞뒤 공백 제거
    static int visibleLength(String text);   // BreakIterator 글자 수
}

// ── com.livestream.donation ──────────────────────────────
public record DonationRequest(long amount, String message) {}          // message null = ""
public record DonationResponse(long donationId, long amount, long balance) {}
public class Donation { Long id; long transferId; long donorMemberId; long channelId; long broadcastId;
                        long amount; String message; String donorNickname; /* getter·setter */ }

@Mapper public interface DonationMapper {
    void insert(Donation donation);          // 만들어진 id를 채운다
}

// PointMapper에 더한다. HoldChange를 그대로 쓴다(입력 memberId·amount, 출력 accountId·balance)
void subtractFromHold(HoldChange change);    // CALLABLE + RETURNING, timeout 3. WHERE balance >= amount. 0행이면 출력 null
int  createEarnAccountIfAbsent(long memberId);   // MERGE. 없으면 만들고 1, 있으면 0
void addToEarn(HoldChange change);           // CALLABLE + RETURNING, timeout 3

@Service public class DonationService {
    public static final long DONATION_MIN = 100, DONATION_UNIT = 100;
    public static final int MESSAGE_MAX = 100, MESSAGE_MAX_CODE_POINTS = 1_000;
    // (PointMapper, DonationMapper, ChannelMapper, MemberMapper)
    // EARN MERGE가 DuplicateKeyException이면 이미 있는 것으로 친다(PointService.charge와 같은 처리)
    @Transactional public DonationResponse donate(long memberId, long channelId, long amount, String message);
}

@RestController class DonationController {
    @PostMapping("/api/channels/{channelId}/donations")   // 201. 비로그인은 anyRequest().authenticated()가 401
    ResponseEntity<DonationResponse> donate(@PathVariable long channelId, @RequestBody DonationRequest request, LoginMember);
}

// ── com.livestream.common.error.ErrorCode 추가 ─────────
POINT_INSUFFICIENT(HttpStatus.CONFLICT, "보유 포인트가 부족합니다"),
DONATION_NOT_LIVE(HttpStatus.CONFLICT, "방송 중인 채널에만 후원할 수 있습니다"),
DONATION_OWN_CHANNEL(HttpStatus.BAD_REQUEST, "내 채널에는 후원할 수 없습니다"),
```

### 프론트

```typescript
// api/donations.ts
export interface DonationResponse { donationId: number; amount: number; balance: number }
export function donate(channelId: number, amount: number, message: string): Promise<DonationResponse> // POST /channels/{id}/donations

// pages/donationRules.ts (순수 함수)
export const DONATION_MIN = 100, DONATION_UNIT = 100, MESSAGE_MAX = 100
export const INSUFFICIENT = '보유 포인트가 부족합니다'
export function donationError(amount: number, balance: number): string | null   // 100 미만 → 100 단위 → 보유 초과 순
export function normalizeMessage(text: string): string
export function visibleLength(text: string): number                              // Intl.Segmenter
export function messageError(text: string): string | null
export type Viewer = 'loggedOut' | 'own' | 'member'
export type DonateButtonState = 'hidden' | 'login' | 'disabled' | 'open'
export function donateButtonState(viewer: Viewer, live: boolean): DonateButtonState // 내 채널 → hidden, 오프라인 → disabled, 비로그인 → login, 그 밖 → open

// components/DonationModal.tsx
type Props = { channelId: number; onClose: () => void }
//   열 때 ['points']를 다시 읽는다. 읽기 전·실패면 "-"와 막힌 후원하기
//   보유 포인트, 후원할 포인트(직접 입력 + 빠른 더하기 +100/+500/+1천/+5천/+1만, 처음 100), 메시지, 후원하기
//   보유보다 큰 금액이나 서버 POINT_INSUFFICIENT → "보유 포인트가 부족합니다" + 충전하기 → PointChargeModal
//   성공 → ['points']를 응답 balance로, onClose(). 그 밖의 실패는 서버 문구, 팝업은 열어 둔다

// components/DonateButton.tsx
type Props = { channelId: number; live: boolean } & Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type' | 'onClick' | 'disabled'>
//   ['follow', channelId](fetchFollowStatus)로 Viewer를 정한다: 401 loggedOut, 400 own, 200 member. 값을 한 번도 받지 못했으면(읽는 중·그 밖의 오류) 그리지 않는다. 받은 뒤의 다시 조회가 그 밖의 오류로 실패하면 받아 둔 값으로 계속 그린다
//   hidden → null, login → navigate('/login'), disabled → disabled 버튼, open → DonationModal

// ChatPanel Props + live: boolean — 후원하기를 DonateButton으로. 비로그인·로그인 풀림이면 로그인 안내 아래에 DonateButton
// ChatOpenButtons Props + channelId, live — 후원 버튼을 DonateButton으로
// ChannelPage — ChatPanel·ChatOpenButtons에 channel.live를 넘긴다
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 금액 100 미만·100 단위 아님, 메시지 101자 이상·코드 포인트 1,000 초과, 숫자가 아닌 금액 | `INVALID_INPUT` (기존) | 400 |
| 없는 채널 | `CHANNEL_NOT_FOUND` (기존) | 404 |
| 내 채널 | `DONATION_OWN_CHANNEL` (추가) | 400 |
| 진행 중 방송이 없다 | `DONATION_NOT_LIVE` (추가) | 409 |
| 보유 포인트 부족(계정 없음 포함) | `POINT_INSUFFICIENT` (추가) | 409 |
| 비로그인 | `UNAUTHENTICATED` (기존, 보안 필터) | 401 |

### 판단이 갈린 곳 (2026-12-01 사용자가 추천안대로 승인)

1. **메시지 정리 함수** — #63의 정리 함수는 `ChatWebSocketHandler` 안 private이라 `common.text.MessageText`로 옮기고 채팅도 그것을 쓴다.
2. **메시지 길이 상한** — 결합 문자 남용으로 보이는 100자 안에서도 DB 한도를 넘어 500이 나지 않게, 컬럼 `VARCHAR2(1000 CHAR)` + 정리한 메시지의 코드 포인트가 1,000을 넘으면 `INVALID_INPUT`.
3. **화면의 내 채널 판정** — `FollowButton`과 같이 팔로우 여부의 400·401로. API 계약은 그대로.
4. **채팅 칸 비로그인** — 로그인 안내 아래에 후원 버튼을 하나 둔다(누르면 로그인 화면).
5. **EARN 동시 첫 MERGE** — `DuplicateKeyException`은 이미 있는 것으로 치고 경계 시나리오로 못 박는다.
6. **방어 전 재현** — V11 `CHECK (balance >= 0)`이 이미 있어 ②는 음수 대신 CHECK 위반(ORA-02290)으로 실패한다. CHECK를 떼지 않고 "CHECK 거부 수"를 따로 센다. ①②③은 `HOLD` 차감만 바꾸고 `EARN`은 셋 다 원자적으로 더한다. 테스트 연결 풀은 `src/test/resources/config/application.yml`에서 `hikari.maximum-pool-size: 110`, `minimum-idle: 10`(테스트 전체 같은 값 — 컨텍스트 캐시가 갈리지 않는다).
7. 후원 팝업에는 "안내보기"를 넣지 않는다.

### 이 이슈에서 만들지 않는 것

- `Idempotency-Key`(#74), 횟수 제한(#76), 후원 알림(#75), 사용·받은 후원 내역과 이번 방송 후원수(#77~#79), 정합성 대조(#80), 서버 2개 측정(#81)
- 매퍼 단독 `@MybatisTest` — SQL은 통합 테스트가 진짜 Oracle로 확인한다
- E2E(Playwright 설정이 없다), UPDATE `timeout="3"`의 테스트 증명

---

## 테스트 시나리오

### 정상

- [x] [정상] `DonationService.donate` — should return the donation id, the amount and the new hold balance when a member donates to a live channel
- [x] [정상] `DonationService.donate` — should write a DONATE line of minus the amount and a RECEIVE line of plus the amount with the same transfer id when the donation succeeds
- [x] [정상] `DonationService.donate` — should record the donor's current nickname, the message and the live broadcast id when the donation succeeds
- [x] [정상] `DonationService.donate` — should store the message with control characters replaced by spaces and surrounding spaces trimmed when the message has a line break and padding
- [x] [정상] `DonationController` — should return 201 with donationId, amount and balance when a member donates
- [x] [정상] `DonationIntegration` — should return 201 with balance 700 when a member with 1,000 donates 300 to a live channel
- [x] [정상] `DonationIntegration` — should leave the donor with 700 and the streamer with 300 earned when a member with 1,000 donates 300 to a live channel
- [x] [정상] `DonationIntegration` — should write DONATE -300 and RECEIVE +300 ledger lines with the same transfer id when a member with 1,000 donates 300
- [x] [정상] `DonationIntegration` — should record the donor nickname, the message and the current broadcast id when a member donates 300 with 화이팅
- [x] [정상] `DonationIntegration` — should store 안 녕 when a member donates with a message that has a line break between the words and spaces around them
- [x] [정상] `normalizeMessage` — should replace a line break with a space and trim surrounding spaces when the message has them
- [x] [정상] `donationError` — should return null when the amount is a multiple of 100 within the balance
- [x] [정상] `donateButtonState` — should open the popup when a member views a live channel
- [x] [정상] `DonationModal` — should show the hold balance read when the popup opens
- [x] [정상] `DonationModal` — should send the channel id, the amount and the message when 후원하기 is clicked
- [x] [정상] `DonationModal` — should update the cached balance and close the popup when the donation succeeds
- [x] [정상] `DonateButton` — should open the donation popup when a member clicks it on a live channel
- [x] [정상] `ChatPanel` — should open the donation popup from 후원하기 when a member watches a live channel
- [x] [정상] `ChatPanel` — should show a donate button under the login prompt when the visitor is not logged in
- [x] [정상] `ChatOpenButtons` — should open the donation popup from the donate button next to the video when the chat is collapsed

### 경계

- [x] [경계] `DonationService.donate` — should accept the donation when the amount is exactly 100
- [x] [경계] `DonationService.donate` — should accept the donation when the message has exactly 100 visible characters
- [x] [경계] `DonationService.donate` — should store an empty message when the message is missing
- [x] [경계] `DonationService.donate` — should accept the donation when the message has exactly 1,000 code points within 100 visible characters
- [x] [경계] `DonationService.donate` — should still donate when creating the streamer's earn account hits a duplicate key
- [x] [경계] `DonationIntegration` — should return 201 when a member donates 100
- [x] [경계] `DonationIntegration` — should return 201 when a member donates with an empty message
- [x] [경계] `DonationIntegration` — should return 201 when the message has exactly 100 visible characters
- [x] [경계] `DonationIntegration` — should return 201 and leave the hold balance at 0 when a member with 300 donates 300
- [x] [경계] `DonationIntegration` — should succeed exactly 50 times and reject the other 50 with POINT_INSUFFICIENT when a member with 5,000 sends a hundred 100 donations at the same time
- [x] [경계] `DonationIntegration` — should end with hold 0, earned 5,000 and ledger sums equal to both balances when a member with 5,000 sends a hundred 100 donations at the same time
- [x] [경계] `DonationIntegration` — should accept all 50 donations with earned 5,000 and no deadlock when 50 different members each donate 100 to the same channel at the same time
- [x] [경계] `DonationIntegration` — should return 409 DONATION_NOT_LIVE when a member donates right after the broadcast end hook
- [x] [경계] `donationError` — should return null when the amount is exactly 100
- [x] [경계] `donationError` — should return null when the amount equals the balance
- [x] [경계] `visibleLength` — should count a family emoji made of several code points as one character
- [x] [경계] `messageError` — should return null when the message has exactly 100 visible characters
- [x] [경계] `messageError` — should return null when the message is empty
- [x] [경계] `donateButtonState` — should disable the button when a logged-out visitor views an offline channel
- [x] [경계] `donateButtonState` — should hide the button when the viewer owns an offline channel
- [x] [경계] `DonationModal` — should disable 후원하기 while the donation request is pending

### 예외

- [x] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the amount is 50
- [x] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the amount is 150
- [x] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the message has 101 visible characters
- [x] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the message has 1,001 code points
- [x] [예외] `DonationService.donate` — should throw CHANNEL_NOT_FOUND when the channel does not exist
- [x] [예외] `DonationService.donate` — should throw DONATION_OWN_CHANNEL without touching any account when the member donates to their own channel
- [x] [예외] `DonationService.donate` — should throw DONATION_NOT_LIVE without touching any account when the channel has no live broadcast
- [x] [예외] `DonationService.donate` — should throw POINT_INSUFFICIENT without adding to the streamer or writing ledger lines when the hold subtraction updates no row
- [x] [예외] `DonationController` — should return 409 with code POINT_INSUFFICIENT when service rejects the donation for insufficient points
- [x] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when a member donates 50
- [x] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when a member donates 150
- [x] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when the message has 101 visible characters
- [x] [예외] `DonationIntegration` — should return 409 POINT_INSUFFICIENT and keep hold, earned and ledger when a member with 200 donates 300
- [x] [예외] `DonationIntegration` — should return 409 DONATION_NOT_LIVE when a member donates to an offline channel
- [x] [예외] `DonationIntegration` — should return 400 DONATION_OWN_CHANNEL when a streamer donates to their own channel
- [x] [예외] `DonationIntegration` — should return 404 CHANNEL_NOT_FOUND when a member donates to a channel that does not exist
- [x] [예외] `DonationIntegration` — should return 401 when a visitor who is not logged in donates
- [x] [예외] `donationError` — should ask for at least 100 points when the amount is 50
- [x] [예외] `donationError` — should ask for 100-point units when the amount is 150
- [x] [예외] `donationError` — should return 보유 포인트가 부족합니다 when the amount is larger than the balance
- [x] [예외] `messageError` — should return an error when the message has 101 visible characters
- [x] [예외] `donateButtonState` — should send to login when a logged-out visitor views a live channel
- [x] [예외] `donateButtonState` — should hide the button when the viewer owns a live channel
- [x] [예외] `donateButtonState` — should disable the button when a member views an offline channel
- [x] [예외] `DonationModal` — should show 보유 포인트가 부족합니다 and 충전하기 when the amount is larger than the balance
- [x] [예외] `DonationModal` — should open the charge popup when 충전하기 is clicked
- [x] [예외] `DonationModal` — should show 보유 포인트가 부족합니다 and 충전하기 when the server rejects with POINT_INSUFFICIENT
- [x] [예외] `DonationModal` — should keep the popup open with the server message when the donation is rejected with DONATION_NOT_LIVE
- [x] [예외] `DonationModal` — should show - and disable 후원하기 when the balance request fails
- [x] [예외] `DonateButton` — should go to the login page when a logged-out visitor clicks it on a live channel
- [x] [예외] `DonateButton` — should not render when the viewer owns the channel
- [x] [예외] `DonateButton` — should be disabled when the channel is offline

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| ------------------------------- | --------- | ----------- |
| [예외] `DonationIntegration` — should return 401 when a visitor who is not logged in donates | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64` (`anyRequest().authenticated()`) | #2 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 보유 1,000, 방송 중 채널 A에 300 "화이팅" → 201, M 700, S 적립 300, 원장 `DONATE` −300·`RECEIVE` +300 같은 `transfer_id`, `donation`에 닉네임·메시지·지금 방송 ID | 테스트 | 201: `[정상] DonationIntegration — should return 201 with balance 700 …`<br>보유·적립: `[정상] DonationIntegration — should leave the donor with 700 and the streamer with 300 earned …`<br>원장: `[정상] DonationIntegration — should write DONATE -300 and RECEIVE +300 ledger lines …`<br>donation: `[정상] DonationIntegration — should record the donor nickname, the message and the current broadcast id …`<br>단위: `[정상] DonationService.donate` 세 개 |
| 2. 50·150 → 400 `INVALID_INPUT`, 아무것도 안 바뀜 | 테스트 | `[예외] DonationIntegration — … donates 50` / `… donates 150`<br>`[예외] DonationService.donate — … amount is 50` / `… 150`<br>`[경계] DonationIntegration — should return 201 when a member donates 100`, `[경계] DonationService.donate — … exactly 100`<br>뺀 경계: 100 위쪽(200·300)은 정상 시나리오(300)가 덮는다 |
| 3. 보유 200, 300 → 409 `POINT_INSUFFICIENT`, 보유·적립·원장 그대로 | 테스트 | `[예외] DonationIntegration — should return 409 POINT_INSUFFICIENT and keep hold, earned and ledger …`<br>`[예외] DonationService.donate — should throw POINT_INSUFFICIENT …`<br>`[경계] DonationIntegration — should return 201 and leave the hold balance at 0 when a member with 300 donates 300`<br>뺀 경계: 보유보다 작은 금액은 정상 시나리오(1,000에 300)가 덮는다 |
| 4. 메시지 `"  안\n녕  "` → `"안 녕"`. 101자 400, 빈 메시지 성공 | 테스트 | 정리: `[정상] DonationIntegration — should store 안 녕 …`, `[정상] DonationService.donate — should store the message with control characters …`<br>101자: `[예외] DonationIntegration — … 101 visible characters`, `[예외] DonationService.donate — … 101 visible characters`<br>100자: `[경계] DonationIntegration — … exactly 100 visible characters`, `[경계] DonationService.donate — … exactly 100 visible characters`<br>빈 메시지: `[경계] DonationIntegration — … empty message`, `[경계] DonationService.donate — should store an empty message when the message is missing`<br>뺀 경계: 99자 — 정상 시나리오(짧은 메시지)가 덮는다 |
| 5. 오프라인 채널 → 409 `DONATION_NOT_LIVE`. 종료 훅 직후도 같다 | 테스트 | `[예외] DonationIntegration — … offline channel`<br>`[경계] DonationIntegration — … right after the broadcast end hook`<br>`[예외] DonationService.donate — should throw DONATION_NOT_LIVE …` |
| 6. 자기 채널 → 400 `DONATION_OWN_CHANNEL` | 테스트 | `[예외] DonationIntegration — should return 400 DONATION_OWN_CHANNEL …`<br>`[예외] DonationService.donate — should throw DONATION_OWN_CHANNEL …` |
| 7. 없는 채널 → 404 | 테스트 | `[예외] DonationIntegration — should return 404 CHANNEL_NOT_FOUND …`<br>`[예외] DonationService.donate — should throw CHANNEL_NOT_FOUND …` |
| 8. 방어 전 ①·②·③, 보유 5,000, 100 × 100 동시 → 성공 수·최종 보유·적립·원장 합 기록, PR 본문 "방어 전" 칸 | PR 본문 | AC 9의 두 동시성 시나리오를 방어 전 코드 ①②③으로 돌린 수치를 이 문서 `### Green 기록`의 "동시 후원 재현" 표에 남기고 PR 본문 표로 옮긴다. ②의 CHECK 거부 수를 따로 센다(승인된 판단 6) |
| 9. 방어 후 같은 조건 → 성공 정확히 50, 50건 `POINT_INSUFFICIENT`, 보유 0, 적립 5,000, 원장 합 = 보유·적립 | 테스트 | `[경계] DonationIntegration — should succeed exactly 50 times and reject the other 50 …`<br>`[경계] DonationIntegration — should end with hold 0, earned 5,000 and ledger sums equal to both balances …`<br>뺀 경계: 시작 잔액 4,900·5,100 — 조건부 UPDATE가 잔액 하나로 판정하므로 같은 시나리오가 덮는다. 단건 경계는 AC 3의 300/300·200/300이 본다 |
| 10. 서로 다른 50명이 같은 채널에 100씩 동시 → 50건 성공, 적립 5,000, 데드락 없음 | 테스트 | `[경계] DonationIntegration — should accept all 50 donations with earned 5,000 and no deadlock …` (EARN 계정이 없는 채널로 시작해 동시 첫 MERGE도 겪는다)<br>`[경계] DonationService.donate — should still donate when creating the streamer's earn account hits a duplicate key` |
| 11. 비로그인, 방송 중 채널 후원 버튼 → 로그인 화면 | 테스트 | `[예외] DonateButton — should go to the login page …`<br>`[예외] donateButtonState — should send to login …`<br>`[정상] ChatPanel — should show a donate button under the login prompt …` |
| 12. 내 채널 → 버튼 없음. 오프라인 → 버튼 안 눌림 | 테스트 | 내 채널: `[예외] DonateButton — should not render …`, `[예외] donateButtonState — … owns a live channel`, `[경계] donateButtonState — … owns an offline channel`<br>오프라인: `[예외] DonateButton — should be disabled …`, `[예외] donateButtonState — … member views an offline channel`, `[경계] donateButtonState — … logged-out visitor views an offline channel` |
| 13. 팝업에서 보유보다 큰 금액 → "보유 포인트가 부족합니다"·"충전하기", 누르면 충전 팝업 | 테스트 | `[예외] DonationModal — should show 보유 포인트가 부족합니다 and 충전하기 when the amount is larger than the balance`<br>`[예외] DonationModal — should open the charge popup …`<br>`[예외] donationError — should return 보유 포인트가 부족합니다 …`, `[경계] donationError — … equals the balance` |
| 14. 후원 성공 → 팝업 닫힘 | 테스트 | `[정상] DonationModal — should update the cached balance and close the popup …` |

**AC에 없는데 넣은 시나리오**

- `DonationService.donate` 코드 포인트 1,000·1,001 — 승인된 판단 2.
- `DonationService.donate — … earn account hits a duplicate key` — 승인된 판단 5(AC 10의 바탕).
- `DonationIntegration — should return 401 …` — 비로그인 API 방어(기존 구현).
- `DonationModal` 보유 표시·보낸 값·요청 중 막기·서버 `POINT_INSUFFICIENT`·`DONATION_NOT_LIVE`·보유 읽기 실패 — 이슈 본문 화면 결정과 사양 "실패하면 팝업에 이유를 보인다", "보유 포인트는 팝업을 열 때 다시 읽는다".
- `ChatPanel`·`ChatOpenButtons` 열기 — 이슈 본문 "채팅 칸의 후원 버튼과 채팅을 접었을 때 버튼이 같은 팝업을 연다".
- `DonationController` 2개 — 컨벤션의 컨트롤러 계층 테스트.
- `normalizeMessage`·`visibleLength`·`messageError` — 화면이 먼저 알리는 메시지 규칙(사양 "규칙별 안내").

**커버리지:** AC 14개 / 시나리오 73개(백엔드 40 · 프론트 33) / 미커버 0개 / 테스트 아닌 확인 1개(AC 8 — PR 본문)

---

## Red 기록

- 만든 stub: `common/text/MessageText`, `donation/DonationService`·`DonationController`(본문 `UnsupportedOperationException`), `DonationMapper`·`PointMapper`의 새 메서드 셋(선언만), `Donation`·`DonationRequest`·`DonationResponse`, `ErrorCode`의 `POINT_INSUFFICIENT`·`DONATION_NOT_LIVE`·`DONATION_OWN_CHANNEL`. 프론트는 `api/donations.ts`·`pages/donationRules.ts`·`components/DonationModal.tsx`·`components/DonateButton.tsx`(전부 `throw`), `ChatPanel` Props에 `live`, `ChatOpenButtons` Props에 `channelId`·`live`(타입만. `ChannelPage`가 넘긴다).
- 마이그레이션 `V12__create_donation.sql`도 Red에 넣었다(#72와 같은 이유 — 스키마가 없으면 통합 테스트가 단언에 닿지 못한다).
- 테스트 설정: `src/test/resources/config/application.yml`에 Hikari `maximum-pool-size: 110`, `minimum-idle: 10`(승인된 판단 6).
- 기존 테스트 손질: `ChatPanel.test.tsx`에 `api/follows.ts`와 `DonationModal` 가짜를 더하고 `renderPanel`이 `live`를 넘기게 했다. `LivePlayer.test.tsx`에 같은 가짜 두 개를 더했다. 기존 테스트는 그대로 통과한다.
- 실행: 단위·컨트롤러·프론트는 파일마다, 통합(`DonationIntegrationTest`)은 다 쓰고 파일 단위로 한 번(컨테이너 기동). 끝에 전체 `{test}` 한 번 — 백엔드 656개 중 39개 실패(전부 이번 이슈 `Donation*`), 프론트 221개 중 33개 실패(전부 이번 이슈). 다른 회귀 없음. `tsc -b`·`lint` 통과.
- 결과: 시나리오 73개 = 백엔드 40 + 프론트 33. 72개 실패(stub의 not implemented 또는 단언). `check-scenarios.mjs 73 origin/main`: 시나리오 73 · 테스트 73 · 불일치 0.
- 워크트리에 `node_modules`가 없어 `frontend`에서 `npm ci`를 했다(lockfile 그대로).

### 기존 구현으로 통과
- `should return 401 when a visitor who is not logged in donates` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음 (`DonationModal`·`DonateButton` stub에 반환 타입 `ReactElement`를 붙여 `tsc -b` 오류를 없앴다. 테스트는 고치지 않았다)

### Green 기록

**동시 후원 재현 (defect-repro, 사양 재현 기준 1)** — Testcontainers Oracle(`gvenzl/oracle-free:23.26.4-slim-faststart`), 한 JVM, 스레드 100개가 `CountDownLatch`로 동시에 출발해 각자 `DonationService.donate(회원, 방송 중 채널, 100, "")`를 부르고 각자 커밋한다(테스트 트랜잭션 없음). 연결 풀은 110이다. 시작 보유 5,000은 `HOLD` 행과 원장 `CHARGE` 한 줄로 넣어서 원장 합 = 보유인 상태에서 출발한다. `EARN`은 세 방식 모두 원자적으로 더했다(`balance = balance + :amount`). 바꾼 것은 `HOLD` 차감뿐이다. 수치는 `DonationIntegrationTest`의 두 동시성 테스트가 찍는 `[defect-repro]` 줄에서 옮겼다(한 번 실행에 두 번 찍힌다).

방어 전 코드(커밋하지 않았다. 같은 자리의 `subtractHold`를 바꿔 끼웠다):
- ① `findHoldBalance`로 읽고 Java에서 `current - amount`를 계산한 뒤 `UPDATE point_account SET balance = :new WHERE id = :accountId`
- ② `findHoldBalance`로 읽어 `current < amount`면 부족으로 처리하고, 아니면 `UPDATE ... SET balance = balance - :amount`(조건 없이)
- ③ ①과 같고, `donate`(`@Transactional`)에 `synchronized`를 붙였다

| 항목 | ① 읽고 덮어쓰기 (1 / 2) | ② 읽고 확인 뒤 빼기 (1 / 2) | ③ ① + synchronized (8회) | 방어 후 (1 / 2) |
| --- | --- | --- | --- | --- |
| 동시 요청 | 100 | 100 | 100 | 100 |
| 성공 | **100 / 100** | 50 / 50 | 50 (8회 모두) | **50 / 50** |
| `POINT_INSUFFICIENT` | 0 / 0 | 34 / 27 | 50 | 50 / 50 |
| CHECK 거부(`DataIntegrityViolationException`, V11 `balance >= 0`) | 0 / 0 | **16 / 23** | 0 | 0 / 0 |
| 최종 보유 | **4,300 / 4,500** | 0 / 0 | 0 | 0 / 0 |
| 보유 원장 합 | **−5,000 / −5,000** | 0 / 0 | 0 | 0 / 0 |
| 최종 적립 = 적립 원장 합 | **10,000 / 10,000** | 5,000 / 5,000 | 5,000 | 5,000 / 5,000 |
| 보유와 원장 합의 차이 | **9,300 / 9,500** | 0 / 0 | 0 | **0 / 0** |
| 동시 구간 시간 | 1,174ms / 1,107ms | 860ms / 478ms | 896~2,458ms | 635ms / 526ms |

- **①** 100건이 모두 성공했다. 회원은 5,000으로 10,000을 후원했고 스트리머 적립은 10,000이 됐다. 그런데 보유는 4,300~4,500에 남았다. 서로 같은 잔액을 읽고 덮어써서 차감 93~95건이 사라졌다(잃어버린 갱신). 보유 원장 합은 −5,000이다. 보유 포인트가 0 밑으로 내려간 것과 같은 상태가 원장에만 남았다.
- **②** 확인과 차감 사이에 다른 요청이 끼어들어 음수가 됐다. V11 `CHECK (balance >= 0)`이 이 UPDATE를 문장 단위로 거부해 16~23건이 500(`DataIntegrityViolationException`)으로 끝났다. 잔액과 원장은 맞았지만, 정상 응답이어야 할 "보유 포인트 부족"이 서버 오류로 나갔다. CHECK가 없었다면 이 건수만큼 음수가 됐을 것이다(승인된 판단 6 — CHECK를 떼지 않고 센 값).
- **③** 이 코드 모양에서는 한 JVM으로 8번(4회 실행 × 2테스트) 돌려 8번 모두 깨지지 않았다. `synchronized`가 풀리는 때와 프록시가 커밋하는 때 사이에 틈은 있다. 하지만 다음 스레드는 잠금을 얻은 뒤 보유를 읽기 전에 채널 조회 SQL을 먼저 하나 돌리고, 그 사이에 앞 트랜잭션의 커밋이 끝난 것으로 보인다. PRD D1이 예상한 "한 JVM에서도 깨진다"는 이 측정으로는 확인되지 않았다. `synchronized`는 JVM 안에서만 걸리는 잠금이라 서버 2개(#81)에서는 막지 못한다. 그 확인은 #81 측정으로 넘긴다.
- **방어 후**: `UPDATE point_account SET balance = balance - :amount WHERE member_id = :m AND type = 'HOLD' AND balance >= :amount RETURNING id, balance INTO ...`(PL/SQL 블록, MyBatis `CALLABLE`, `timeout="3"`)를 쓴다. 0행이면 `POINT_INSUFFICIENT`. 재현용 임시 매퍼 메서드(`findHoldAccountId`·`setHoldBalance`·`subtractHoldUnchecked`)와 `synchronized`는 지웠다.

**구현하며 정한 것 (시그니처 밖의 세부)**

- 확인 순서는 이슈 본문 그대로 했다. 방송 중인지는 `ChannelMapper.findById`가 함께 읽는 `live_broadcast_id`(`ended_at IS NULL` 서브쿼리)로 본다. 이 조회가 트랜잭션 안에서 채널 있음·소유자·방송 중 세 가지를 한 번에 확인한다.
- 닉네임은 원장을 쓴 뒤 `MemberMapper.findById`로 읽는다(같은 트랜잭션).
- 메시지는 정리한 값을 저장하고 화면에도 정리한 값을 보낸다. 빈 메시지는 `""`로 넘기며 Oracle이 NULL로 저장한다.
- `MessageText`: `ChatWebSocketHandler`의 private 함수 두 개를 그대로 옮겼다. 채팅은 `MessageText.normalize`·`visibleLength`를 부른다. `Chat*` 테스트가 전부 통과했다.
- 화면 `DonateButton`은 `['follow', channelId]` 쿼리를 `FollowButton`과 같이 쓴다. 읽는 중이거나 값을 한 번도 받지 못한 채 그 밖의 오류면 그리지 않는다. 값을 받은 적이 있으면 다시 조회하다 그 밖의 오류로 실패해도 받아 둔 값으로 계속 그린다(열어 둔 팝업과 입력이 사라지지 않게). 401·400은 받아 둔 값보다 먼저 본다. 채팅 칸에서 비로그인용 후원 버튼은 회원 조회가 끝난 뒤에만 그린다. 조회 중에는 로그인 안내가 잠깐 보이는데, 그때 이 버튼으로 팝업을 열면 조회가 끝나 입력칸으로 바뀌면서 팝업이 함께 사라지기 때문이다(`ChatPanel — should open the donation popup from 후원하기 …`가 이 문제를 잡았다).
- `DonationModal`은 `PointChargeModal.module.css`를 그대로 쓴다("같은 틀"). 메시지 칸은 `form.module.css`의 `field`·`input`을 쓴다. 충전하기는 `noticeLink` 모양의 글자 버튼이고, 누르면 후원 팝업 자리에 충전 팝업을 띄운다. 충전이 끝나면 `['points']`를 고치고 후원 팝업으로 돌아온다. 보유 포인트는 `refetchOnMount: 'always'`로 열 때마다 다시 읽는다.
- 막힌 버튼 모양: 채팅 칸 `.donate:disabled`와 영상 옆 `.overlayButton:disabled`를 더했다(글자색 `--color-text-muted`, `cursor: default`. `form.module.css`의 `.button:disabled`와 같은 변수).
- 커버리지 명령(`coverage`)이 설정에 없어 측정하지 않았다.
- 실행: 단위·컨트롤러·통합은 `Donation*` + `Chat*`로 함께 돌렸다(공유 코드 `MessageText`를 바꿨기 때문). 프론트는 파일마다 돌렸다. 끝에 전체 `{test}`를 한 번 돌렸다.
- 전체 `{test}` 결과: 백엔드 BUILD SUCCESSFUL(실패 0), 프론트 221개 전부 통과. `tsc -b`·`lint` 통과.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

기준 실행: `./gradlew test --tests "Donation*"` → BUILD SUCCESSFUL. `DonationIntegrationTest$Donations` 21 / `DonationServiceTest$Donate` 17 / `DonationControllerTest$Endpoints` 2, 실패 0. 프론트 5개 파일(`DonateButton`·`DonationModal`·`donationRules`·`ChatPanel`·`LivePlayer`) 43개 통과.

변이 검사는 부른 쪽이 지정한 AC 1·3·9·10에만 했다(아래 `### 변이 검사`). 매번 `git checkout -- src`로 되돌렸고, 끝난 뒤 `git status --short`는 비어 있었다.

### AC 1 — Given 보유 1,000인 M, 방송 중 채널 A(스트리머 S), When 300 "화이팅" 후원, Then 201, M 700, S 적립 300, 원장 DONATE −300·RECEIVE +300 같은 transfer_id, donation에 닉네임·"화이팅"·지금 방송 ID

✅ 충족
- 테스트: `should return 201 with balance 700 …` (backend/src/test/java/com/livestream/donation/DonationIntegrationTest.java:250), `should leave the donor with 700 and the streamer with 300 earned …` (:264), `should write DONATE -300 and RECEIVE +300 ledger lines with the same transfer id …` (:277), `should record the donor nickname, the message and the current broadcast id …` (:301). 단위: DonationServiceTest.java:114·124·135
- 구현: `DonationService.donate()` (backend/src/main/java/com/livestream/donation/DonationService.java:40-71), `PointMapper.xml` `subtractFromHold`·`createEarnAccountIfAbsent`·`addToEarn`
- 근거: 진짜 Oracle에서 HTTP로 보내 201·`amount` 300·`balance` 700을 단언. DB에서 HOLD 700·EARN 300을 `containsExactly`로 확인. 원장은 (회원, 계정 종류, kind, amount, balance_after, transfer_id) 두 줄을 통째로 단언하며 RECEIVE 줄의 transfer_id가 DONATE 줄의 값과 같아야 한다. donation 행은 닉네임(가입 때 정한 값)·"화이팅"·`ended_at IS NULL` 방송 id·채널·금액·DONATE 원장과 같은 transfer_id를 확인. 변이 M2(RECEIVE에 새 transfer_id)를 :277이 잡았다.

### AC 2 — Given 회원, When 50·150 후원, Then 400 INVALID_INPUT, 아무것도 안 바뀜

✅ 충족
- 테스트: `should return 400 INVALID_INPUT and change nothing when a member donates 50` (DonationIntegrationTest.java:441), `… 150` (:455), 경계 `should return 201 when a member donates 100` (:336). 단위: DonationServiceTest.java:158·210·217
- 구현: DonationService.java:42-46 (`amount < 100 || amount % 100 != 0` → INVALID_INPUT, 어떤 매퍼보다 먼저)
- 근거: 응답 코드와 `$.code`를 단언하고, `stateOf`로 보유 1,000·적립 0·후원자 원장 1줄(시드 CHARGE)·스트리머 원장 0줄·donation 0줄을 `containsExactly`로 확인. 경계 100은 201·잔액 900. 뺀 경계(100 위쪽은 300이 덮는다)는 성립한다.

### AC 3 — Given 보유 200, When 300 후원, Then 409 POINT_INSUFFICIENT, 보유·적립·원장 그대로

✅ 충족
- 테스트: `should return 409 POINT_INSUFFICIENT and keep hold, earned and ledger when a member with 200 donates 300` (DonationIntegrationTest.java:483), 경계 `should return 201 and leave the hold balance at 0 when a member with 300 donates 300` (:372). 단위: DonationServiceTest.java:266
- 구현: PointMapper.xml `subtractFromHold`의 `AND balance >= #{amount}` + DonationService.java:74-81 (0행이면 POINT_INSUFFICIENT, 적립·원장 전에 던진다)
- 근거: 409·`$.code` 단언 뒤 보유 200·적립 0·원장 줄 수·donation 0을 한 번에 확인. 보유 = 금액(300/300)은 성공하고 잔액 0. 부족 판정이 WHERE 안에 있다. 변이 M1(조건 삭제)을 :483이 잡았다.

### AC 4 — 메시지 `"  안\n녕  "` → `"안 녕"`, 보이는 글자 101자면 400, 빈 메시지 성공

✅ 충족
- 테스트: `should store 안 녕 …` (DonationIntegrationTest.java:322), `… 101 visible characters` (:469), `… exactly 100 visible characters` (:360), `… empty message` (:348). 단위: DonationServiceTest.java:148·168·178·225
- 구현: `MessageText.normalize`·`visibleLength` (backend/src/main/java/com/livestream/common/text/MessageText.java:20-33), DonationService.java:41-44
- 근거: DB에 저장된 message가 정확히 "안 녕". 101자 400 + 상태 불변 단언, 100자 201. 빈 메시지는 원문 JSON `"message":""`로 보내 201·잔액 700. 뺀 경계 99자는 짧은 메시지 시나리오가 덮는다(성립).

### AC 5 — 오프라인 채널 409 DONATION_NOT_LIVE, 방송 종료 훅 직후도 같다

✅ 충족
- 테스트: `should return 409 DONATION_NOT_LIVE when a member donates to an offline channel` (DonationIntegrationTest.java:497), `… right after the broadcast end hook` (:428). 단위: DonationServiceTest.java:257
- 구현: DonationService.java:53-56, 방송 판정은 `ChannelMapper.xml:33`의 `ended_at IS NULL` 서브쿼리(트랜잭션 안 DB 조회)
- 근거: 종료 훅(`/internal/mediamtx/unavailable`)을 실제로 부른 바로 다음 요청이 409·DONATION_NOT_LIVE. 단위 테스트는 거부 시 `verifyNoInteractions(pointMapper)`.

### AC 6 — 스트리머가 자기 채널에 후원하면 400 DONATION_OWN_CHANNEL

✅ 충족
- 테스트: `should return 400 DONATION_OWN_CHANNEL when a streamer donates to their own channel` (DonationIntegrationTest.java:509). 단위: DonationServiceTest.java:248
- 구현: DonationService.java:49-51
- 근거: 방송 중이고 보유 1,000인 스트리머 세션으로 400·코드 단언. 다른 거부 사유가 먼저 걸리지 않는 조건이다.

### AC 7 — 없는 채널 ID 404

✅ 충족
- 테스트: `should return 404 CHANNEL_NOT_FOUND …` (DonationIntegrationTest.java:520). 단위: DonationServiceTest.java:240
- 구현: DonationService.java:47-48
- 근거: 999,999,999 채널에 404·`CHANNEL_NOT_FOUND` 단언.

### AC 8 — 방어 전 ①②③, 보유 5,000, 100 × 100 동시 → 성공 수·최종 보유·적립·원장 합 기록, PR 본문 "방어 전" 칸

✅ 충족 (확인 방법: PR 본문)
- 근거 절: 이 문서 `### Green 기록` "동시 후원 재현" 표(298-322행)
- 근거: ①·②·③ 각각 성공 수(100 / 50 / 50), POINT_INSUFFICIENT 수, ②의 CHECK 거부 수(16 / 23), 최종 보유(4,300·4,500 / 0 / 0), 보유 원장 합(−5,000 / 0 / 0), 최종 적립 = 적립 원장 합(10,000 / 5,000 / 5,000), 보유와 원장 합의 차이가 모두 있다. 방어 전 코드 세 가지의 모양과 실행 환경(한 JVM, 풀 110, 스레드 100, 각자 커밋)도 적혀 있다. ③이 이 측정에서 깨지지 않았다는 것은 측정 결과로 기록돼 있으며, AC는 "기록되고 남는다"를 요구하므로 충족이다. PR이 아직 없는 것은 갭이 아니다(옮기는 것은 `create-pr`).

### AC 9 — 방어 후, 같은 조건, 성공 정확히 50, 나머지 50 POINT_INSUFFICIENT, 보유 0, 적립 5,000, 원장 합 = 보유·적립

✅ 충족
- 테스트: `should succeed exactly 50 times and reject the other 50 with POINT_INSUFFICIENT …` (DonationIntegrationTest.java:384), `should end with hold 0, earned 5,000 and ledger sums equal to both balances …` (:395)
- 구현: PointMapper.xml `subtractFromHold`(조건부 UPDATE … RETURNING, `timeout="3"`), DonationService.java:58
- 근거: 테스트 트랜잭션 없이 `CountDownLatch`로 100 스레드가 동시에 출발, 결과 맵을 `isEqualTo(Map.of("success", 50, "POINT_INSUFFICIENT", 50))`로 단언 — 다른 예외가 하나라도 섞이면 실패한다. 둘째 테스트는 보유 0·보유 원장 합 0(시드 CHARGE 5,000 포함)·적립 5,000·적립 원장 합 5,000. 기준 실행의 `[defect-repro]` 출력 두 줄 모두 `{success=50, POINT_INSUFFICIENT=50} hold=0 holdLedgerSum=0 earn=5000 earnLedgerSum=5000`. 변이 M1을 :384가 잡았다(:395는 V11 CHECK가 음수를 막아 통과 — 아래 변이 검사 참고). 뺀 경계(시작 4,900·5,100)는 판정이 한 잔액의 WHERE 하나라 성립한다.

### AC 10 — 서로 다른 회원 50명이 같은 채널에 100씩 동시, 50건 성공, 적립 5,000, 데드락 없음

✅ 충족
- 테스트: `should accept all 50 donations with earned 5,000 and no deadlock …` (DonationIntegrationTest.java:409), 단위 `should still donate when creating the streamer's earn account hits a duplicate key` (DonationServiceTest.java:199)
- 구현: PointMapper.xml `addToEarn`(`balance = balance + #{amount}`), `createEarnAccountIfAbsent`(MERGE), DonationService.java:84-90 (DuplicateKeyException 흡수), 잠금 순서 HOLD → EARN (DonationService.java:58-62)
- 근거: EARN 계정이 없는 채널로 시작해 50명이 동시에 후원. 결과 맵이 정확히 `{success=50}`이어야 하므로 데드락(ORA-00060)·타임아웃·중복 키 예외가 하나라도 나면 실패한다. 적립 5,000. 변이 M3(적립을 읽고 덮어쓰기)에서 적립 600으로 실패, 변이 M4(MERGE 중복 키 재던짐)에서 이 테스트와 단위 테스트가 함께 실패했다.

### AC 11 — 비로그인으로 연 방송 중 채널 페이지, 후원 버튼 → 로그인 화면

✅ 충족
- 테스트: `DonateButton — should go to the login page when a logged-out visitor clicks it on a live channel` (frontend/src/components/DonateButton.test.tsx:58), `ChatPanel — should show a donate button under the login prompt when the visitor is not logged in` (frontend/src/components/ChatPanel.test.tsx, 이번 변경으로 더한 마지막 테스트), `donateButtonState — should send to login …` (frontend/src/pages/donationRules.test.ts:69)
- 구현: `DonateButton` (frontend/src/components/DonateButton.tsx:15-20 401 → loggedOut, :44 `navigate("/login")`), `ChatPanel.tsx`의 로그인 안내 아래 `DonateButton`, `ChannelPage.tsx`가 `channel.data.live`를 넘긴다
- 근거: 팔로우 조회 401로 비로그인을 만들고 버튼을 눌러 `/login` 라우트의 "로그인 화면"이 보이는 것을 단언. 채팅 칸 경로도 같은 단언.

### AC 12 — 내 채널이면 후원 버튼 없음, 오프라인이면 눌리지 않음

✅ 충족
- 테스트: `DonateButton — should not render when the viewer owns the channel` (DonateButton.test.tsx:66), `DonateButton — should be disabled when the channel is offline` (:74), `donateButtonState` 내 채널 live/offline (donationRules.test.ts:65·73), 오프라인 member/loggedOut (:61·77)
- 구현: donationRules.ts:37-42 (`own` → hidden 최우선, `!live` → disabled), DonateButton.tsx:18 (400 → own), :36 (hidden → null), :43 (`disabled`). 백엔드 팔로우 여부는 내 채널에 400 `CANNOT_FOLLOW_OWN_CHANNEL` (backend/src/main/java/com/livestream/follow/FollowService.java:74)
- 근거: 순수 함수가 네 조합을 모두 단언하고, 컴포넌트는 오프라인에서 `button.disabled === true`를 단언. 내 채널 컴포넌트 테스트의 단언은 약하다(아래 `(선택)` 1) — 판정은 순수 함수 테스트와 구현 읽기로 성립한다.

### AC 13 — 팝업에서 보유보다 큰 금액 → "보유 포인트가 부족합니다"·"충전하기", 누르면 충전 팝업

✅ 충족
- 테스트: `DonationModal — should show 보유 포인트가 부족합니다 and 충전하기 when the amount is larger than the balance` (frontend/src/components/DonationModal.test.tsx:87), `… should open the charge popup when 충전하기 is clicked` (:96), `donationError` 초과·같음 (donationRules.test.ts:25·13)
- 구현: DonationModal.tsx:52-54 (`donationError` → INSUFFICIENT), :172-176 (충전하기), :74-85 (`PointChargeModal`)
- 근거: 보유 200에 300을 입력하면 문구와 "충전하기" 버튼, 누르면 `dialog` 이름 "포인트 충전하기"(진짜 `PointChargeModal`)가 열린다. 경계(금액 = 보유는 통과)는 순수 함수 테스트가 본다.

### AC 14 — 후원이 성공하면 팝업이 닫힌다

✅ 충족
- 테스트: `DonationModal — should update the cached balance and close the popup when the donation succeeds` (DonationModal.test.tsx:65)
- 구현: DonationModal.tsx:44-50 (`onSuccess` → `setQueryData` + `onClose()`)
- 근거: `onClose` 호출과 캐시 `{ balance: 700 }`을 단언. 닫는 주체는 부모(`DonateButton.tsx:46` `onClose={() => setOpen(false)}`)다.

### 변이 검사 (AC 1·3·9·10)

| # | 변이 | 대상 AC | 결과 |
| --- | --- | --- | --- |
| M1 | `subtractFromHold`에서 `AND balance >= #{amount}` 삭제 | 3·9 | 잡힘 — :483(AC 3, CHECK 위반 500) · :384(AC 9, `{success=50, DataIntegrityViolationException=50}`) 실패 |
| M2 | RECEIVE 원장에 `nextTransferId()`를 새로 받아 씀 | 1 | 잡힘 — :277 실패 |
| M3 | `addToEarn`을 PL/SQL에서 SELECT 후 `SET balance = v + amount`(읽고 덮어쓰기) | 10 | 잡힘 — :409 실패, 적립 600 |
| M4 | EARN MERGE의 `DuplicateKeyException`을 다시 던짐 | 10 | 잡힘 — :409, DonationServiceTest.java:199 실패 |

M1·M2는 한 번에 넣고 돌렸다(서로 다른 테스트에 걸린다). 참고: M1에서 :395(보유 0·원장 합)는 V11 `CHECK (balance >= 0)`가 음수를 문장 단위로 막아 통과했다. 방어 실패는 :384의 결과 맵이 잡는다. M3에서 AC 9의 두 테스트가 통과한 것은 같은 후원자의 HOLD 행 잠금이 트랜잭션 전체를 줄 세우기 때문이며, 적립 쪽 동시성은 AC 10 테스트가 맡는다.

### 요약

```
AC 14개 중 — ✅ 14 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

가짜 테스트 없음(`rejects.toThrow()` 무인자, `await` 빠진 비동기 호출, 단언 없는 테스트, 목 반환값을 그대로 단언하는 테스트를 찾지 못했다. 백엔드 예외 단언은 모두 `BusinessException` + `ErrorCode`까지 본다).

- (선택) 1. `DonateButton — should not render when the viewer owns the channel` (frontend/src/components/DonateButton.test.tsx:66-72) — `DonateButton`은 팔로우 조회가 끝나기 전에도 `null`을 그린다(DonateButton.tsx:34). 그래서 "없다" 단언은 `setTimeout(0)` 한 번 뒤 조회가 끝났다는 타이밍 가정에 기대며, 400 → hidden 대응이 깨져도 조회가 덜 끝난 상태라면 통과할 수 있다. 조이려면 단언 전에 조회가 실패로 끝났음을 확인한다 — 예: `QueryClient`를 밖에서 만들어 `await waitFor(() => expect(queryClient.getQueryState(["follow", 7])?.status).toBe("error"))` 뒤 `queryByRole("button")`이 null인지 본다. 규칙 자체는 donationRules.test.ts:73이 직접 본다.

### 실행한 명령 목록

1. `cat .claude/harness.json && gh issue view 73 && git status --short && git log --oneline -4` → 설정 확인(scenariosDir `docs/result/scenarios`), AC 14개, 워킹트리 깨끗함
2. `cat docs/result/scenarios/issue-73.md; git diff --stat origin/main...HEAD` → 시나리오·AC 대조·Green 기록, 변경 32개 파일
3. `cat -n` DonationService.java · PointMapper.xml · DonationMapper.xml · DonationController.java · MessageText.java → 구현 확인
4. `cat -n` DonationIntegrationTest.java → 통합 테스트 21개 본문
5. `grep -n -A25` ChannelMapper.xml의 findById, `grep -rn live_broadcast_id`, `cat -n DonationServiceTest.java` → 방송 판정 서브쿼리(ChannelMapper.xml:33), 단위 테스트 17개
6. `cat -n` DonateButton.tsx · DonateButton.test.tsx · donationRules.ts → 버튼 상태 구현·테스트
7. `cat -n` DonationModal.tsx · DonationModal.test.tsx → 팝업 구현·테스트
8. `cat -n donationRules.test.ts; git -C .. diff …`(frontend/src에서) → 규칙 테스트 확인. diff는 경로가 어긋나 출력 없음
9. `git diff origin/main...HEAD -- ChatPanel.tsx ChatPanel.test.tsx LivePlayer.tsx ChannelPage.tsx LivePlayer.test.tsx` → 채팅 칸·영상 옆 버튼 연결과 테스트
10. `./gradlew test --tests "Donation*"` → BUILD SUCCESSFUL
11. `npx vitest run` DonateButton·DonationModal·donationRules·ChatPanel·LivePlayer 테스트 → 5 파일 43개 통과
12. `grep` 테스트 결과 XML 집계 + `[defect-repro]` → Controller 2 / Integration 21 / Service 17, 실패 0. 동시 100건 두 번 모두 `{success=50, POINT_INSUFFICIENT=50} hold=0 … earn=5000`
13. 변이 M1+M2 적용(`sed`) → `./gradlew test --tests "DonationIntegrationTest*"` → 21개 중 3 실패(:277, :483, :384) → `git checkout -- src`, `git status --short` 빈 출력
14. 변이 M3 적용(`perl`) → 같은 테스트 → 1 실패(:409) → 되돌림, 상태 깨끗
15. `grep -A4 "Expecting actual"` 결과 XML → M3 실패 내용 `[{success=50}, 600L]`
16. 변이 M4 적용(`sed`) → `--tests "DonationIntegrationTest*" --tests "DonationServiceTest*"` → 38개 중 2 실패(:409, DonationServiceTest:199) → 되돌림, 상태 깨끗
17. `grep -rn CANNOT_FOLLOW_OWN_CHANNEL backend/src/main/java; git status --short` → FollowService.java:74에서 400, 워킹트리 깨끗
18. 이 절을 붙임. 앞의 두 번은 셸 따옴표 짝 문제로 파일을 건드리지 않고 실패(`grep -c "AC 검증"` 0으로 확인). 스크래치 파일 세 개로 나눠 쓴 뒤 `cat >>`로 붙였다

---

## 리팩터

**리팩터링 대상 없음.** 기준선은 Green 커밋(`8595e5c`) 뒤의 전체 `{test}`이고 전부 통과했다. 그 뒤로 바뀐 것은 이 문서뿐이다.

`git diff origin/main...HEAD`에서 `srcGlobs`에 드는 파일 22개를 다섯 기준(중복·네이밍·단일 책임·복잡도·컨벤션)으로 봤다. 테스트 파일은 뺐다.

- 중복: `PointMapper.xml`의 CALLABLE `UPDATE ... RETURNING` 블록이 셋(`addToHold`·`subtractFromHold`·`addToEarn`)이다. 셋 다 WHERE 판정이 달라서(상한·하한·없음) 판정이 SQL 한 줄로 보이는 지금 모양이 PRD D1의 의도와 맞는다. 묶지 않는다. 금액·수량 빠른 더하기와 팝업 틀이 `PointChargeModal`과 비슷하지만 두 번째 등장이라 공통화하지 않는다(세 번째부터 뽑는다). CSS는 같은 모듈을 같이 써서 중복이 없다.
- 네이밍: `HoldChange`를 `EARN` 적립에도 쓴다(승인된 시그니처). 이름을 바꾸려면 #72의 `PointServiceTest`를 고쳐야 하는데, 리팩터에서는 테스트 파일을 고칠 수 없어 손대지 않는다. 바꾸려면 별도 작업으로 한다.
- 단일 책임·복잡도: `DonationService.donate`는 이슈 본문의 확인 순서를 한 트랜잭션에서 그대로 따른다. 중첩이 없다. 차감 판정은 `subtractHold`, MERGE 경합은 `createEarnAccountIfAbsent`로 이미 나눠 두었다. 규칙 상수(`DONATION_MIN`·`DONATION_UNIT`·`MESSAGE_MAX`·`MESSAGE_MAX_CODE_POINTS`)도 이미 뽑혀 있다.
- 컨벤션: 패키지·계층·매퍼 XML 위치·`BusinessException` 사용·원장 `kind` 문자열 리터럴(`PointService`의 `"CHARGE"`와 같은 방식)이 기존 코드와 같다.
- 테스트가 없어 손대지 않은 파일: 없음(바뀐 파일은 모두 이번 이슈 테스트나 기존 테스트가 지나간다. CSS 두 파일은 테스트 대상이 아니라 리팩터하지 않았다).

---

## 보안 점검

실행: `typecheck`(백엔드 `compileJava compileTestJava`, 프론트 `tsc -b`)는 둘 다 오류 0이다. `audit`(`npm audit`)는 취약점 0이다. 비밀값 패턴과 알려진 키 접두사를 바뀐 파일과 `backend/src/main`·`frontend/src`에서 찾았고 0건이다. 이 브랜치가 커밋한 `.env`도 0건이다. 새로 더한 `console.*`·로그 호출도 0건이다. `securityExceptions` 대장은 설정에 없다(비어 있음).

### 🔴 즉시 수정 필요

없음.

### 🟡 권장 수정 (이번 이슈에서 고치지 않음)

| 파일·줄 | 무엇이 문제인가 | 왜 🟡인가 | 어떻게 / 언제 |
| --- | --- | --- | --- |
| `DonationController.java` `POST /api/channels/{channelId}/donations` | 같은 후원 요청을 다시 보내면(두 번 누름, 응답 지연 뒤 재전송) 두 번 차감된다. 화면은 요청 중에 버튼을 막지만 서버 판별은 없다 | 사양 "같은 요청은 한 번만"을 아직 지키지 못한다. 다만 빌드 순서상 다음 이슈 #74(`Idempotency-Key`, PRD D2)의 범위다. 금액은 원장에 정확히 남아 정합성은 깨지지 않는다 | #74 |
| 같은 엔드포인트 | 횟수 제한이 없다. 충전이 무료라 충전과 후원을 자동으로 반복해 원장을 키울 수 있다 | 남용 방지 수준이고 돈의 정확성과는 관계없다. 다음 이슈 #76의 범위다 | #76 |
| `MessageText.normalize` (`common/text/MessageText.java:14`) | 제어 문자(`\p{Cc}`)만 공백으로 바꾼다. 서식 문자(`\p{Cf}` — 글자 방향을 뒤집는 U+202E, 폭 0 공백 등)는 남아 후원 메시지와 알림(#75)의 표시를 어지럽힐 수 있다 | 채팅(#63)과 같은 규칙이고 사양 문장("제어 문자는 공백으로")과 일치한다. React가 글자로만 그려서 스크립트 실행 위험은 없다 | 바꾸면 채팅과 후원 둘 다 바뀌는 규칙 변경이다. 사양을 고칠지 사람이 정한다 |

### ⚪ 무시 가능

| 항목 | 이유 |
| --- | --- |
| 저장한 메시지의 XSS | 서버는 정리한 문자열을 그대로 저장하고, 화면(#77·#78·#75)은 React 텍스트로 그려 이스케이프된다. HTML로 넣는 경로(`dangerouslySetInnerHTML`)가 없다 |
| 다른 회원 대신 후원(IDOR) | 후원자 id는 세션의 `LoginMember`에서만 온다. 경로의 `channelId`는 공개 값이고, 내 채널이면 `DONATION_OWN_CHANNEL`로 막힌다 |
| CSRF | POST는 기존 `OriginValidationFilter`가 허용 출처만 통과시킨다(`common/security/OriginValidationFilter.java:40`). 통합 테스트도 Origin을 실어 보낸다 |
| 입력 검증 | 금액은 `long`이다. 숫자가 아니거나 범위를 넘으면 기존 `HttpMessageNotReadableException` 처리가 400을 준다. 음수·0·단위 위반은 `INVALID_INPUT`이다. 메시지는 보이는 글자 100자와 코드 포인트 1,000개로 막아 DB 한도(VARCHAR2 4,000바이트)를 넘는 500이 나지 않는다(승인된 판단 2). 요청 본문 전체 크기는 nginx 기본값(1MB)이 막는다 |
| 5xx 응답의 내부 정보 | 새로 만든 catch-all 처리기가 없다. 예상하지 못한 예외는 Spring Boot 기본 오류 응답으로 가고, 이 응답은 스택을 넣지 않는다(`include-stacktrace` 기본값 never) |
| 동시성 | 방어 전 ①②③과 방어 후의 수치는 `### Green 기록`에 있다. 조건부 UPDATE + V11 `CHECK`의 이중 방어이고, 잠금 순서가 HOLD → EARN으로 고정되어 데드락 경로가 없다(AC 10 테스트) |
| 404로 채널이 있는지 알 수 있음 | 채널 페이지(`GET /api/channels/{id}`)가 원래 공개라 새로 드러나는 정보가 없다 |
| 로그의 개인정보 | 이번 변경에 로그 호출이 없다 |
