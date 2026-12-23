# 이슈 #169 — 회원의 활동을 제한하면 채팅과 후원이 막히고 지난 글이 가려진다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/169
> PRD: `docs/result/prd/chat.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- PRD chat C4: 원본은 DB, 사본(DB 값을 빨리 읽으려고 Redis에 복사해 둔 것)은 Redis다. 순서는 "변경 중" 번호 넣기 → DB 커밋 → 마무리다. 후원은 사본을 쓰지 않고 DB를 읽는다.
- PRD chat C5: `CHAT`·`DONATION`에 `memberId`를 싣고, 막으면 `HIDE`를 발행한다.
- PRD chat C3: Lua 스크립트(Redis 안에서 여러 명령을 한 번에 실행하는 코드) 하나로 확인한다.
- PRD chat 작은 결정 (#57): 저장, API, 거부 코드, 막기 오류, 저장 오류.
- PRD donation D2: 거절도 같은 키로 재생한다.

### 저장 구조

`V28__create_chat_restriction.sql`

- `channel_id`, `member_id`(둘이 기본 키, 각각 FK), `reason VARCHAR2(1000 CHAR)`(NULL 가능), `restricted_at TIMESTAMP NOT NULL`, `expires_at TIMESTAMP`(NULL이면 영구). `member_id` 색인을 둔다.
- 시각은 모두 `SYS_EXTRACT_UTC(SYSTIMESTAMP)`(DB 시각의 UTC 값) 기준이다. `expires_at`이 지금보다 뒤면 걸린 것이고, 같거나 앞이면 풀린 것이다.
- 사유는 보이는 글자 100자까지다. 열이 1000인 것은 결합 문자 대비로, 후원 메시지와 같다(코드 포인트 1,000개를 넘어도 `INVALID_INPUT`).

Redis

- `chat:access:{채널ID}:{회원ID}` = `{"restriction":"NONE" | "PERMANENT" | 풀리는 때(밀리초)}`, 만료 10분. 읽는 중에는 같은 키에 `{"reading":"번호"}`를 만료 10초로 둔다. `restriction` 항목이 없으면 "모른다"다.
- `chat:access:changing:{채널ID}:{회원ID}` = 진행 중인 변경 번호의 집합, 만료 10분.

### 타입

백엔드 `com.livestream.chat`

```java
// "변경 중" 표시와 사본 채우기 순서. #170·#171이 가져다 쓴다
@Component
public class ChatControlCopies {
    public record Copy(String key, String changingKey) {
        public static Copy access(long channelId, long memberId);
    }
    // 번호를 넣고 사본 지우기 → 새 트랜잭션에서 databaseChange → 커밋·롤백 뒤 사본을 지우고 자기 번호 빼기.
    // 첫 표시 실패는 CHAT_CONTROL_UNAVAILABLE(DB는 그대로), 마무리 실패는 경고 로그.
    // 이미 열린 트랜잭션 안에서 부르면 IllegalStateException(커밋보다 마무리가 먼저 되므로)
    public <T> T change(Copy copy, Supplier<T> databaseChange);
    static final String READ_COPY_LUA;  // 보내기 스크립트 앞에 붙이는 Lua 함수(읽기·번호 적기·채우기)
}

public enum RestrictionDuration { TEN_MINUTES, ONE_DAY, SEVEN_DAYS, PERMANENT }

// duration을 enum으로 바로 받으면 숫자 0도 받아들일 수 있어 문자열로 받고 서비스가 확인한다
public record RestrictMemberRequest(String nickname, Long memberId, String duration, String reason) {}
public record ChatRestrictionItem(long memberId, String nickname, String reason,
                                  OffsetDateTime restrictedAt, OffsetDateTime expiresAt) {}  // 영구면 expiresAt null
public record ChatRestrictionsResponse(List<ChatRestrictionItem> items, boolean hasMore) {}

// 지금 걸린 제한 하나. 채팅과 후원의 문구를 여기서 만든다
record ActiveRestriction(long memberId, OffsetDateTime expiresAt) { String message(); }

public class ChannelRestrictedException extends BusinessException {}  // CHANNEL_RESTRICTED + 풀리는 때가 든 문구

@Service
public class ChatRestrictionService {
    ChatRestrictionsResponse list(long streamerMemberId, int offset, String nickname);
    ChatRestrictionItem restrict(long streamerMemberId, RestrictMemberRequest request);
    void release(long streamerMemberId, long memberId);
    public void requireNotRestricted(long channelId, long memberId);  // 후원이 부른다. DB를 읽는다
}

@Mapper
interface ChatRestrictionMapper {
    int merge(long channelId, long memberId, RestrictionDuration duration, String reason);
    int delete(long channelId, long memberId);
    Optional<ActiveRestriction> findActive(long channelId, long memberId);
    Optional<ChatRestrictionItem> findItem(long channelId, long memberId);
    List<ChatRestrictionItem> findActiveItems(long channelId, String nickname, int offset, int limit);
}
```

기존 타입 변경

| 대상 | 바뀌는 모양 |
| --- | --- |
| `ChatSendResult` | enum → `record ChatSendResult(Code code, String message)`. 상수 `SENT`·`LOGIN_REQUIRED`·`BROADCAST_ENDED`·`RATE_LIMITED`·`CHECK_FAILED`와 `restricted(ActiveRestriction)`. `toString()`은 코드 이름 |
| `ChatService.send(long, long, String, String, boolean)` | 시그니처 그대로. 스크립트를 최대 세 번 부르고 Redis·DB 읽기 실패는 `CHECK_FAILED` |
| `ChatService` 생성자 | `ChatRestrictionMapper` 추가 |
| `ChatService.publishDonation` | `(long channelId, long memberId, String nickname, long amount, String text)` |
| `ChatService.publishHide` | 새로 추가 `(long channelId, long memberId)`. 실패하면 경고 로그만 |
| `ChatMessage` | `memberId` 추가 |
| `DonationService` 생성자 | `ChatRestrictionService` 추가. 방송 중 확인 뒤, 포인트를 빼기 전에 `requireNotRestricted`를 부른다 |
| `MemberMapper` | `Optional<Member> findByNickname(String nickname)` 추가 |

API (`StudioChatRestrictionController`)

- `GET /api/studio/chat-restrictions?offset=0&nickname=` → 200 목록. 20개씩, 최근에 막은 순. 팔로워 목록처럼 `X-Studio-Member-Id` 헤더가 로그인한 회원과 다르면 403
- `POST /api/studio/chat-restrictions` → 200 목록 항목
- `DELETE /api/studio/chat-restrictions/{memberId}` → 204. 막혀 있지 않아도 204

프론트

```ts
// api/chatRestrictions.ts (새 파일)
type RestrictionDuration = 'TEN_MINUTES' | 'ONE_DAY' | 'SEVEN_DAYS' | 'PERMANENT'
type RestrictMemberRequest = ({ nickname: string } | { memberId: number }) & { duration: RestrictionDuration; reason: string }
interface ChatRestrictionItem { memberId: number; nickname: string; reason: string | null; restrictedAt: string; expiresAt: string | null }
fetchChatRestrictions(offset: number, nickname: string, signal?: AbortSignal, expectedMemberId?: number): Promise<{ items: ChatRestrictionItem[]; hasMore: boolean }>
restrictMember(request: RestrictMemberRequest): Promise<ChatRestrictionItem>
releaseMember(memberId: number): Promise<void>

// components/useChat.ts
// ChatMessage·ChatDonationMessage에 memberId?: number, ChatMessage.code에 'RESTRICTED' | 'CHECK_FAILED' 추가
interface ChatHide { type: 'HIDE'; memberId: number }
useChat(channelId): { ...기존, hides: ChatHide[] }
```

`hides`는 "가려진 회원 명단"이 아니라 받은 `HIDE` 사건의 목록(최근 200개)이다. `HIDE` 하나는 그것을 받기 전에 온 글에만 한 번 적용한다.

- `useChat`은 `HIDE`를 받은 순간 들고 있던 `messages`에서 그 회원의 글을 지운다. 뒤에 온 글은 거르지 않는다.
- 오버레이(방송 화면에 얹는 OBS용 페이지)는 사건 객체마다 한 번만 자기 대기열에서 그 회원의 후원을 뺀다. 한 번에 여럿이 오면 새 `HIDE`를 먼저 적용하고 `messages`에 남아 있는 새 후원을 대기열에 넣는다. 남아 있는 후원은 모두 `HIDE` 뒤에 온 것이다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| `nickname`·`memberId`가 둘 다 있거나 없음, 정한 값이 아닌 기간, 100자 넘는 사유, 음수 `offset`, 12자 넘는 검색어 | `INVALID_INPUT` | 400 |
| 자기 자신 | `CANNOT_RESTRICT_SELF` | 400 |
| 없는 닉네임·회원 | `MEMBER_NOT_FOUND` | 404 |
| "변경 중"을 쓸 수 없음 | `CHAT_CONTROL_UNAVAILABLE` "잠시 후 다시 시도해 주세요" | 503 |
| 스트리머가 아님 | `FORBIDDEN`(기존) | 403 |
| 막힌 회원의 후원 | `CHANNEL_RESTRICTED` | 403 |
| 막힌 회원의 채팅 | `RESTRICTED` | WebSocket `ERROR` |
| 채팅 확인 실패 | `CHECK_FAILED` "잠시 후 다시 시도해 주세요" | WebSocket `ERROR` |

### 컴포넌트 Props

```ts
ChatAuthor          { nickname; badge; onSelect?: () => void }        // onSelect가 있을 때만 닉네임이 버튼
ChatDonation        { nickname; amount; text; onSelect?: () => void }
RestrictMemberModal { memberId: number; nickname: string; onClose: () => void }   // 새 부품. ConfirmModal을 쓴다
```

- 내 채널인지는 후원 버튼과 같은 팔로우 여부 조회(400)로 안다. 방송하기 화면은 언제나 내 채널이다.
- 활동 제한 화면은 탭 줄을 없애고 "활동 제한" 제목을 보인다. "추가"에 성공하면 검색어를 비운다.

### 이 이슈에서 만들지 않는 것

- 참여 범위, 저속 모드, `chat:access`의 팔로우 여부: #170
- 금칙어: #171
- 해제 요청, 메시지 하나만 지우기, 등록자 칸, 전체 수

## 범위 확인

저장 구조와 API는 이슈의 "건드리는 것"과 같다. 목록에 없는 것은 아래이며 시그니처 게이트에서 승인됐다.

- `MemberMapper.java`·`MemberMapper.xml`: 닉네임으로 회원 찾기
- `icons.tsx`: 메뉴 줄을 지우면 쓰는 곳이 없어지는 `UserOffIcon` 삭제
- 새 파일: V28, 위의 새 백엔드 클래스와 매퍼 XML, `api/chatRestrictions.ts`, `RestrictMemberModal.tsx`와 스타일

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChatService.send` — should send RESTRICTED only to the sender and nothing to the room when the member is restricted for ten minutes
- [x] [정상] `ChatService.send` — should reject with the permanent wording from both the database and the copy when the member is restricted permanently
- [x] [정상] `ChatService.send` — should deliver the message in another channel when the member is restricted in only one channel
- [x] [정상] `ChatService.send` — should reject on both servers when a restriction finishes after no restriction was copied to Redis
- [x] [정상] `ChatService.send` — should reject after logging in again when Redis was emptied
- [x] [정상] `ChatService.send` — should carry the same member id on chats and donations when the nickname changed between them
- [x] [정상] `ActiveRestriction.message` — should name the end in Korean time as 12월 24일 18:40 when the restriction ends at 09:40 UTC
- [x] [정상] `ChatRestrictionService.restrict` — should set the end exactly ten minutes, one day and seven days later and none for permanent when each duration is chosen
- [x] [정상] `ChatRestrictionService.restrict` — should restart at seven days and keep one row when the member is restricted again before the end
- [x] [정상] `ChatRestrictionService.restrict` — should apply only to the caller's channel when two streamers have channels
- [x] [정상] `ChatRestrictionService.restrict` — should send one HIDE with the member id to both servers when restricting by member id
- [x] [정상] `ChatRestrictionService.restrict` — should send HIDE when restricting by nickname
- [x] [정상] `ChatRestrictionService.restrict` — should send HIDE again when the member is already restricted
- [x] [정상] `ChatRestrictionService.release` — should allow the next chat and donation and drop the list row when released early
- [x] [정상] `ChatRestrictionService.list` — should return the 20 most recent with current nicknames and the rest on the next page when 21 members are restricted
- [x] [정상] `ChatRestrictionService.list` — should return only matching current nicknames when a nickname filter is given
- [x] [정상] `useChat` — should remove only that member's chats and donations when HIDE arrives
- [x] [정상] `useChat` — should keep new chats and donations from the same member when they arrive after HIDE
- [x] [정상] `StudioRestrictionsPage` — should show nickname, date, period and reason of each restriction when the page opens
- [x] [정상] `StudioRestrictionsPage` — should append the next restrictions when 더 보기 is clicked
- [x] [정상] `StudioRestrictionsPage` — should request the filtered list when a nickname is searched
- [x] [정상] `StudioRestrictionsPage` — should send nickname, duration and reason and show the new row first when 추가 is clicked
- [x] [정상] `StudioRestrictionsPage` — should remove the row when 해제 is clicked
- [x] [정상] `StudioRestrictionsPage` — should offer no release requests, registrar column or total count when the page opens
- [x] [정상] `StudioBroadcastPage` — should not list 활동 제한 해제 요청 when the chat settings menu opens
- [x] [정상] `StudioBroadcastPage` — should open the restriction dialog when a chat nickname is clicked
- [x] [정상] `StudioBroadcastPage` — should open the restriction dialog when a donation nickname is clicked
- [x] [정상] `ChatPanel` — should open the restriction dialog when a chat nickname is clicked in my channel
- [x] [정상] `ChatPanel` — should open the restriction dialog when a donation nickname is clicked in my channel
- [x] [정상] `RestrictMemberModal` — should send the member id with the chosen duration and reason and close when confirmed
- [x] [정상] `OverlayDonationsPage` — should stop the current alert, drop the member's waiting donation and show the next member when HIDE arrives
- [x] [정상] `OverlayDonationsPage` — should show a new donation from the same member when it arrives after HIDE
- [x] [정상] `OverlayTtsPage` — should stop the current speech, drop the member's waiting donation and read the next member when HIDE arrives
- [x] [정상] `OverlayTtsPage` — should read a new donation from the same member when it arrives after HIDE

### 경계

- [x] [경계] `ActiveRestriction.message` — should roll over to 1월 1일 00:05 when the end is 15:05 UTC on December 31
- [x] [경계] `ActiveRestriction.message` — should omit the end time when the restriction is permanent
- [x] [경계] `ChatService.send` — should reject before the end and deliver after it when the copy stays in Redis
- [x] [경계] `ChatService.send` — should leave the rate record unchanged when a restricted message is rejected
- [x] [경계] `ChatService.send` — should answer BROADCAST_ENDED when a restricted member sends to an offline channel
- [x] [경계] `ChatService.send` — should keep the copy for at most ten minutes when a chat fills it
- [x] [경계] `ChatService.send` — should reject the next message when a restriction finishes between the database read and the fill
- [x] [경계] `ChatService.send` — should reject the next message when the database read outlasts the ten second reading number during a restriction
- [x] [경계] `ChatControlCopies.change` — should let no read fill the copy when one of two overlapping changes is still open
- [x] [경계] `ChatControlCopies.change` — should judge as the database does when changes overlap and the restriction fails to finish its mark
- [x] [경계] `ChatControlCopies.change` — should judge as the database does when changes overlap and the release fails to finish its mark
- [x] [경계] `ChatRestrictionService.requireNotRestricted` — should reject when the end is still two seconds ahead
- [x] [경계] `ChatRestrictionService.requireNotRestricted` — should allow when the end has just been reached
- [x] [경계] `ChatRestrictionService.restrict` — should keep one row and fail neither request when the same member is first restricted twice at once
- [x] [경계] `ChatRestrictionService.restrict` — should accept the reason when it has 100 visible characters
- [x] [경계] `ChatRestrictionService.restrict` — should reject with INVALID_INPUT when the reason has 101 visible characters
- [x] [경계] `ChatRestrictionService.restrict` — should store no reason when the reason is blank
- [x] [경계] `ChatRestrictionService.release` — should succeed when the member is not restricted
- [x] [경계] `ChatRestrictionService.list` — should leave out the member when the end has just been reached
- [x] [경계] `ChatRestrictionService.list` — should report no more when exactly 20 members are restricted
- [x] [경계] `ChatRestrictionService.list` — should accept a 12 character filter and reject 13 with INVALID_INPUT when filtering
- [x] [경계] `StudioRestrictionsPage` — should show the empty text when nobody is restricted
- [x] [경계] `StudioRestrictionsPage` — should show 영구 when the restriction has no end
- [x] [경계] `StudioRestrictionsPage` — should clear the search and show the new row first when 추가 succeeds during a search
- [x] [경계] `ChatPanel` — should make only other members' nicknames clickable when my own message is in the list
- [x] [경계] `ChatPanel` — should never show the member id when chats and donations carry it

### 예외

- [x] [예외] `DonationService.donate` — should answer 403 CHANNEL_RESTRICTED and leave balances, ledger and donations unchanged when the member is restricted
- [x] [예외] `DonationService.donate` — should replay the same rejection when the same key is sent again after the release
- [x] [예외] `ChatControlCopies.change` — should clear its mark and keep the old judgement when the database change rolls back
- [x] [예외] `ChatControlCopies.change` — should refuse to run when a transaction is already open
- [x] [예외] `ChatRestrictionService.restrict` — should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged when the mark cannot be written
- [x] [예외] `ChatRestrictionService.release` — should answer 503 CHAT_CONTROL_UNAVAILABLE and keep the restriction when the mark cannot be written
- [x] [예외] `ChatService.send` — should send CHECK_FAILED, publish nothing and keep the connection open when Redis cannot be read
- [x] [예외] `ChatService.send` — should send CHECK_FAILED, publish nothing and keep the connection open when the database cannot be read
- [x] [예외] `ChatRestrictionService.restrict` — should reject with CANNOT_RESTRICT_SELF when the nickname is my own
- [x] [예외] `ChatRestrictionService.restrict` — should reject with CANNOT_RESTRICT_SELF when the member id is my own
- [x] [예외] `ChatRestrictionService.restrict` — should reject with MEMBER_NOT_FOUND when no member has the nickname
- [x] [예외] `ChatRestrictionService.restrict` — should reject with MEMBER_NOT_FOUND when no member has the id
- [x] [예외] `ChatRestrictionService.restrict` — should reject with INVALID_INPUT when both nickname and member id are given
- [x] [예외] `ChatRestrictionService.restrict` — should reject with INVALID_INPUT when neither nickname nor member id is given
- [x] [예외] `StudioChatRestrictionController.restrict` — should answer 400 INVALID_INPUT when the duration is missing, unknown or the number 0
- [x] [예외] `StudioChatRestrictionController` — should answer 403 on list, restrict and release when the member is not a streamer
- [x] [예외] `StudioChatRestrictionController.list` — should answer 403 when the expected member differs from the logged-in member
- [x] [예외] `ChatRestrictionService.list` — should reject with INVALID_INPUT when the offset is negative
- [x] [예외] `ChatRestrictionService.restrict` — should succeed and reject the next chat when publishing HIDE fails
- [x] [예외] `ChatRestrictionService.restrict` — should send no HIDE when the restriction rolls back
- [x] [예외] `StudioRestrictionsPage` — should show the server reason and keep the inputs when adding fails
- [x] [예외] `StudioRestrictionsPage` — should show the server reason and keep the row when releasing fails
- [x] [예외] `RestrictMemberModal` — should stay open with the server reason when restricting fails
- [x] [예외] `ChatPanel` — should not make nicknames clickable when the channel belongs to someone else
- [x] [예외] `ChatPanel` — should not make nicknames clickable when the visitor is not logged in
- [x] [예외] `ChatPanel` — should stop nicknames being clickable when LOGIN_REQUIRED arrives in my channel

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `StudioChatRestrictionController` — should answer 403 on list, restrict and release when the member is not a streamer | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:66` (`/api/studio/**` 권한) | 기존 스튜디오 권한 |
| [예외] `ChatPanel` — should not make nicknames clickable when the channel belongs to someone else | `frontend/src/components/ChatAuthor.tsx:7`, `ChatDonation.tsx:7` (닉네임이 글자) | #67, #75 |
| [예외] `ChatPanel` — should not make nicknames clickable when the visitor is not logged in | 위와 같음 | #67, #75 |
| [경계] `ChatPanel` — should never show the member id when chats and donations carry it | `frontend/src/components/useChat.ts:66` (받은 것 중 정한 항목만 옮김) | #63, #75 |

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/StudioRestrictionsPage.test.tsx:8` (`should show the restriction list first`) | "활동 제한" 탭이 선택돼 있고 빈 목록 문구가 보인다 | 탭 없이 빈 목록 문구가 보인다. 이름은 `should show the empty text when nobody is restricted` | 탭 줄을 없앤다 |
| `frontend/src/pages/StudioRestrictionsPage.test.tsx:15` (`should show the release requests when that tab is chosen`) | 해제 요청 탭을 누르면 "해제 요청이 없습니다." | 해제 요청 탭, "등록자" 칸, 전체 수가 없다. 이름은 `should offer no release requests, registrar column or total count when the page opens` | 이슈가 지우기로 정했다 |
| `frontend/src/pages/StudioBroadcastPage.test.tsx:357` (`should open the chat settings menu from the ⋮ button`) | 메뉴 6줄에 "활동 제한 해제 요청0건"이 있다 | 그 줄만 빠진 5줄 | 이슈가 지우기로 정했다 |

`StudioRestrictionsPage.test.tsx:23`(닉네임을 넣기 전 "추가" 비활성)은 기대값이 그대로이고 그리는 준비만 바뀐다. `ChatService`·`DonationService` 생성자와 `useChat` 가짜 값을 쓰는 테스트는 인자와 `hides: []`만 맞춘다.

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 막힌 회원의 채팅 거절과 문구 | 테스트 | `ChatService.send` RESTRICTED only to the sender · permanent wording · another channel<br>`ActiveRestriction.message` 3개<br>10분은 예시값이고 기간 끝의 경계는 AC 3에서 본다 |
| 2. 후원 거절, 포인트 그대로, 같은 거절 재생 | 테스트 | `DonationService.donate` 2개 |
| 3. 기간 만료·먼저 풀기·다시 막기·안 막힌 회원 풀기 | 테스트 | `ChatService.send` before the end and after it<br>`requireNotRestricted` 2개(후원)<br>`list` the end has just been reached<br>`release` 2개, `restrict` restart at seven days · each duration<br>뺀 경계: 채팅의 정확히 같은 밀리초. Redis `TIME`을 테스트가 정할 수 없어 끝의 앞뒤로 본다 |
| 4. "제한 없음"이 담긴 뒤 막기, Redis를 비운 뒤 | 테스트 | `ChatService.send` on both servers · after logging in again |
| 5. 읽는 중 막기, 10초 넘는 읽기, 겹침과 마무리 실패 | 테스트 | `ChatService.send` between the database read and the fill · outlasts the ten second reading number<br>`ChatControlCopies.change` 겹침 3개<br>뺀 경계: 9초. 번호가 살아 있는 쪽은 "between the read and the fill"이 본다. 10초는 기다리지 않고 번호를 지워 만든다 |
| 6. 표시 실패 503, 읽기 실패 `CHECK_FAILED` | 테스트 | `restrict`·`release` 503 2개, `ChatService.send` CHECK_FAILED 2개 |
| 7. 내 채널에만, 막기 오류, 403 | 테스트 | `restrict` only to the caller's channel · CANNOT_RESTRICT_SELF 2개 · MEMBER_NOT_FOUND 2개 · INVALID_INPUT(둘 다, 없음, 101자) · 100자<br>컨트롤러 duration · not a streamer |
| 8. 활동 제한 화면 | 테스트 | `list` 21명·20명·필터<br>`StudioRestrictionsPage` 전부<br>`StudioBroadcastPage` not list 활동 제한 해제 요청 |
| 9. 채팅 칸에서 막는 창 | 테스트 | `ChatPanel` 열기 2개 · 못 누름 4개<br>`StudioBroadcastPage` 열기 2개<br>`RestrictMemberModal` 2개(기간 네 가지는 첫 시나리오에서 함께 본다) |
| 10. 지난 글 가리기 | 테스트 | `ChatService.send` same member id<br>`restrict` HIDE 3개(두 서버·닉네임·다시 막기)<br>`useChat` 2개<br>`ChatPanel` never show the member id<br>OBS 채팅창은 `useChat`의 목록을 그대로 그린다(`OverlayChatPage.tsx:17`) |
| 11. 후원 알림·TTS의 대기열 | 테스트 | `OverlayDonationsPage`·`OverlayTtsPage` HIDE 각 1개 |
| 12. `HIDE` 발행 실패, 롤백 | 테스트 | `restrict` publishing HIDE fails · rolls back |

**커버리지:** AC 12개 / 시나리오 86개 / 미커버 0개 / 테스트 아닌 확인 0개

AC에 없는데 더한 것

- 제한이 풀린 뒤 새로 온 글은 보인다(`useChat`·`OverlayDonationsPage`·`OverlayTtsPage` after HIDE 3개): 시그니처 승인 때 붙은 조건
- 도배 제한 기록을 남기지 않음, 방송 종료가 먼저, 사본 만료 10분: PRD chat C4
- `restrict`가 동시에 두 번, 열린 트랜잭션 거부, 롤백 뒤 표시 지우기: 아래 위험
- 빈 사유, 검색어 12·13자, 음수 `offset`, 목록의 회원 확인 헤더, 검색 중 추가: 시그니처에서 정한 값

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 영구 제한은 `expires_at`이 NULL이라, 조회가 그 열만 읽으면 "제한 없음"으로 읽혀 통과한다 | 시나리오 | [정상] `ChatService.send` — should reject with the permanent wording from both the database and the copy when the member is restricted permanently |
| 처음 막는 요청 둘이 동시에 오면 늦은 쪽이 기본 키에 걸려 500이 난다 | 시나리오 | [경계] `ChatRestrictionService.restrict` — should keep one row and fail neither request when the same member is first restricted twice at once |
| 열린 트랜잭션 안에서 부르면 커밋보다 마무리가 먼저 끝나 옛 값이 사본에 남는다. #170이 팔로우에서 같은 메서드를 쓴다 | 시나리오 | [예외] `ChatControlCopies.change` — should refuse to run when a transaction is already open |
| 제한이 풀린 회원의 새 글까지 계속 가려진다 | 시나리오 | [정상] `useChat` — should keep new chats and donations from the same member when they arrive after HIDE |
| 다른 탭에서 다른 스트리머로 로그인을 바꾼 뒤 남은 채팅 칸에서 막으면 새 계정의 채널에 적용된다 | 범위 밖 | 방송 제목 저장 등 기존 스튜디오 쓰기가 모두 같다. 채널은 요청에서 받지 않는 것이 PRD 결정이다 |

---

## Red 기록

- 백엔드(`ActiveRestrictionTest`·`ChatRestrictionServiceTest`·`ChatRestrictionIntegrationTest`와 인자를 맞춘 `ChatWebSocketIntegrationTest`·`DonationServiceTest`): 종료 코드 1, 115개 중 실패 56개. 새 테스트 57개 중 통과 1개는 아래 선언한 것이다.
- 프론트(`useChat`·`ChatPanel`·`StudioBroadcastPage`·`StudioRestrictionsPage`·`RestrictMemberModal`·오버레이 테스트): 종료 코드 1, 113개 중 실패 27개. 새 테스트 29개 중 26개와 기대값을 바꾼 `should open the chat settings menu from the ⋮ button`이 실패했다.
- 실패 이유는 단언 실패나 stub의 `not implemented`다. 예외로 네 개는 다른 모양이다. "between the database read and the fill"과 "outlasts the ten second reading number"는 V28 테이블이 아직 없어서, "first restricted twice at once"는 매퍼 SQL이 아직 없어서, "Redis cannot be read"는 지금 코드가 Redis 예외를 그대로 던져서 실패했다. 넷 다 이 이슈가 만들 것이 없다는 뜻이다.
- 시나리오 대조: 시나리오 86 · 더한 테스트 86 · 불일치 0

### 기존 구현으로 통과

- `should answer 403 on list, restrict and release when the member is not a streamer` — `SecurityConfig.java:66`
- `should not make nicknames clickable when the channel belongs to someone else` — `ChatAuthor.tsx:7`, `ChatDonation.tsx:7`
- `should not make nicknames clickable when the visitor is not logged in` — 위와 같음
- `should never show the member id when chats and donations carry it` — `useChat.ts:66`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

---

## Green 기록

- 백엔드: `chat`·`donation`·`member` 패키지 테스트 종료 코드 0. 프론트: `components`·`pages`·`api` 테스트 565개 통과. 전체 테스트와 `npm run build`는 PR 전에 돌린다.
- 새 파일 `components/restrictionDurations.ts`: 활동 제한 화면과 팝업이 같이 쓰는 기간 목록.
- 남은 것: `OverlayChatPage.test.tsx`의 `useChat` 목에 `hides`가 없어 `tsc -b`가 실패한다(Vitest는 통과). 목에 `hides: []` 한 줄이 필요하다.
