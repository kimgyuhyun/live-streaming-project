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
//   ['follow', channelId](fetchFollowStatus)로 Viewer를 정한다: 401 loggedOut, 400 own, 200 member. 읽는 중·그 밖의 오류는 그리지 않는다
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

- [ ] [정상] `DonationService.donate` — should return the donation id, the amount and the new hold balance when a member donates to a live channel
- [ ] [정상] `DonationService.donate` — should write a DONATE line of minus the amount and a RECEIVE line of plus the amount with the same transfer id when the donation succeeds
- [ ] [정상] `DonationService.donate` — should record the donor's current nickname, the message and the live broadcast id when the donation succeeds
- [ ] [정상] `DonationService.donate` — should store the message with control characters replaced by spaces and surrounding spaces trimmed when the message has a line break and padding
- [ ] [정상] `DonationController` — should return 201 with donationId, amount and balance when a member donates
- [ ] [정상] `DonationIntegration` — should return 201 with balance 700 when a member with 1,000 donates 300 to a live channel
- [ ] [정상] `DonationIntegration` — should leave the donor with 700 and the streamer with 300 earned when a member with 1,000 donates 300 to a live channel
- [ ] [정상] `DonationIntegration` — should write DONATE -300 and RECEIVE +300 ledger lines with the same transfer id when a member with 1,000 donates 300
- [ ] [정상] `DonationIntegration` — should record the donor nickname, the message and the current broadcast id when a member donates 300 with 화이팅
- [ ] [정상] `DonationIntegration` — should store 안 녕 when a member donates with a message that has a line break between the words and spaces around them
- [ ] [정상] `normalizeMessage` — should replace a line break with a space and trim surrounding spaces when the message has them
- [ ] [정상] `donationError` — should return null when the amount is a multiple of 100 within the balance
- [ ] [정상] `donateButtonState` — should open the popup when a member views a live channel
- [ ] [정상] `DonationModal` — should show the hold balance read when the popup opens
- [ ] [정상] `DonationModal` — should send the channel id, the amount and the message when 후원하기 is clicked
- [ ] [정상] `DonationModal` — should update the cached balance and close the popup when the donation succeeds
- [ ] [정상] `DonateButton` — should open the donation popup when a member clicks it on a live channel
- [ ] [정상] `ChatPanel` — should open the donation popup from 후원하기 when a member watches a live channel
- [ ] [정상] `ChatPanel` — should show a donate button under the login prompt when the visitor is not logged in
- [ ] [정상] `ChatOpenButtons` — should open the donation popup from the donate button next to the video when the chat is collapsed

### 경계

- [ ] [경계] `DonationService.donate` — should accept the donation when the amount is exactly 100
- [ ] [경계] `DonationService.donate` — should accept the donation when the message has exactly 100 visible characters
- [ ] [경계] `DonationService.donate` — should store an empty message when the message is missing
- [ ] [경계] `DonationService.donate` — should accept the donation when the message has exactly 1,000 code points within 100 visible characters
- [ ] [경계] `DonationService.donate` — should still donate when creating the streamer's earn account hits a duplicate key
- [ ] [경계] `DonationIntegration` — should return 201 when a member donates 100
- [ ] [경계] `DonationIntegration` — should return 201 when a member donates with an empty message
- [ ] [경계] `DonationIntegration` — should return 201 when the message has exactly 100 visible characters
- [ ] [경계] `DonationIntegration` — should return 201 and leave the hold balance at 0 when a member with 300 donates 300
- [ ] [경계] `DonationIntegration` — should succeed exactly 50 times and reject the other 50 with POINT_INSUFFICIENT when a member with 5,000 sends a hundred 100 donations at the same time
- [ ] [경계] `DonationIntegration` — should end with hold 0, earned 5,000 and ledger sums equal to both balances when a member with 5,000 sends a hundred 100 donations at the same time
- [ ] [경계] `DonationIntegration` — should accept all 50 donations with earned 5,000 and no deadlock when 50 different members each donate 100 to the same channel at the same time
- [ ] [경계] `DonationIntegration` — should return 409 DONATION_NOT_LIVE when a member donates right after the broadcast end hook
- [ ] [경계] `donationError` — should return null when the amount is exactly 100
- [ ] [경계] `donationError` — should return null when the amount equals the balance
- [ ] [경계] `visibleLength` — should count a family emoji made of several code points as one character
- [ ] [경계] `messageError` — should return null when the message has exactly 100 visible characters
- [ ] [경계] `messageError` — should return null when the message is empty
- [ ] [경계] `donateButtonState` — should disable the button when a logged-out visitor views an offline channel
- [ ] [경계] `donateButtonState` — should hide the button when the viewer owns an offline channel
- [ ] [경계] `DonationModal` — should disable 후원하기 while the donation request is pending

### 예외

- [ ] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the amount is 50
- [ ] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the amount is 150
- [ ] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the message has 101 visible characters
- [ ] [예외] `DonationService.donate` — should throw INVALID_INPUT without touching any account when the message has 1,001 code points
- [ ] [예외] `DonationService.donate` — should throw CHANNEL_NOT_FOUND when the channel does not exist
- [ ] [예외] `DonationService.donate` — should throw DONATION_OWN_CHANNEL without touching any account when the member donates to their own channel
- [ ] [예외] `DonationService.donate` — should throw DONATION_NOT_LIVE without touching any account when the channel has no live broadcast
- [ ] [예외] `DonationService.donate` — should throw POINT_INSUFFICIENT without adding to the streamer or writing ledger lines when the hold subtraction updates no row
- [ ] [예외] `DonationController` — should return 409 with code POINT_INSUFFICIENT when service rejects the donation for insufficient points
- [ ] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when a member donates 50
- [ ] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when a member donates 150
- [ ] [예외] `DonationIntegration` — should return 400 INVALID_INPUT and change nothing when the message has 101 visible characters
- [ ] [예외] `DonationIntegration` — should return 409 POINT_INSUFFICIENT and keep hold, earned and ledger when a member with 200 donates 300
- [ ] [예외] `DonationIntegration` — should return 409 DONATION_NOT_LIVE when a member donates to an offline channel
- [ ] [예외] `DonationIntegration` — should return 400 DONATION_OWN_CHANNEL when a streamer donates to their own channel
- [ ] [예외] `DonationIntegration` — should return 404 CHANNEL_NOT_FOUND when a member donates to a channel that does not exist
- [ ] [예외] `DonationIntegration` — should return 401 when a visitor who is not logged in donates
- [ ] [예외] `donationError` — should ask for at least 100 points when the amount is 50
- [ ] [예외] `donationError` — should ask for 100-point units when the amount is 150
- [ ] [예외] `donationError` — should return 보유 포인트가 부족합니다 when the amount is larger than the balance
- [ ] [예외] `messageError` — should return an error when the message has 101 visible characters
- [ ] [예외] `donateButtonState` — should send to login when a logged-out visitor views a live channel
- [ ] [예외] `donateButtonState` — should hide the button when the viewer owns a live channel
- [ ] [예외] `donateButtonState` — should disable the button when a member views an offline channel
- [ ] [예외] `DonationModal` — should show 보유 포인트가 부족합니다 and 충전하기 when the amount is larger than the balance
- [ ] [예외] `DonationModal` — should open the charge popup when 충전하기 is clicked
- [ ] [예외] `DonationModal` — should show 보유 포인트가 부족합니다 and 충전하기 when the server rejects with POINT_INSUFFICIENT
- [ ] [예외] `DonationModal` — should keep the popup open with the server message when the donation is rejected with DONATION_NOT_LIVE
- [ ] [예외] `DonationModal` — should show - and disable 후원하기 when the balance request fails
- [ ] [예외] `DonateButton` — should go to the login page when a logged-out visitor clicks it on a live channel
- [ ] [예외] `DonateButton` — should not render when the viewer owns the channel
- [ ] [예외] `DonateButton` — should be disabled when the channel is offline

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
