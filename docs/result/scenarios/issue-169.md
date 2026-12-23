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
- [x] [경계] `ChatService.send` — should reject the next message when the database is read during an open restriction and the fill comes after it finishes
- [x] [경계] `ChatControlCopies.change` — should let no read fill the copy when one of two overlapping changes is still open
- [x] [경계] `ChatControlCopies.change` — should judge as the database does when changes overlap and the restriction fails to finish its mark
- [x] [경계] `ChatControlCopies.change` — should judge as the database does when changes overlap and the release fails to finish its mark
- [x] [경계] `ChatControlCopies.change` — should reject the next message when no restriction was copied and the only restriction fails to finish its mark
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
- [x] [경계] `StudioBroadcastPage` — should not make my own nickname clickable when my chat and donation are in the list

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
- [x] [예외] `StudioChatRestrictionController.restrict` — should answer 400 INVALID_INPUT and restrict nobody when the member id is a decimal
- [x] [예외] `StudioChatRestrictionController` — should answer 403 on list, restrict and release when the member is not a streamer
- [x] [예외] `StudioChatRestrictionController.list` — should answer 403 when the expected member differs from the logged-in member
- [x] [예외] `ChatRestrictionService.list` — should reject with INVALID_INPUT when the offset is negative
- [x] [예외] `ChatRestrictionService.restrict` — should succeed and reject the next chat when publishing HIDE fails
- [x] [예외] `ChatRestrictionService.restrict` — should send no HIDE when the restriction rolls back
- [x] [예외] `StudioRestrictionsPage` — should show the server reason and keep the inputs when adding fails
- [x] [예외] `StudioRestrictionsPage` — should show the server reason and keep the row when releasing fails
- [x] [예외] `StudioRestrictionsPage` — should clear the inputs and show the list error with the old rows when 추가 succeeds but the refresh fails
- [x] [예외] `StudioRestrictionsPage` — should show the list error with the old rows when 해제 succeeds but the refresh fails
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
| 5. 읽는 중 막기, 10초 넘는 읽기, 겹침과 마무리 실패 | 테스트 | `ChatService.send` between the database read and the fill · outlasts the ten second reading number · read during an open restriction<br>`ChatControlCopies.change` 겹침 3개 · only restriction fails to finish its mark<br>뺀 경계: 9초. 번호가 살아 있는 쪽은 "between the read and the fill"이 본다. 10초는 기다리지 않고 번호를 지워 만든다 |
| 6. 표시 실패 503, 읽기 실패 `CHECK_FAILED` | 테스트 | `restrict`·`release` 503 2개, `ChatService.send` CHECK_FAILED 2개 |
| 7. 내 채널에만, 막기 오류, 403 | 테스트 | `restrict` only to the caller's channel · CANNOT_RESTRICT_SELF 2개 · MEMBER_NOT_FOUND 2개 · INVALID_INPUT(둘 다, 없음, 101자) · 100자<br>컨트롤러 duration · decimal member id · not a streamer |
| 8. 활동 제한 화면 | 테스트 | `list` 21명·20명·필터<br>`StudioRestrictionsPage` 전부<br>`StudioBroadcastPage` not list 활동 제한 해제 요청 |
| 9. 채팅 칸에서 막는 창 | 테스트 | `ChatPanel` 열기 2개 · 못 누름 4개<br>`StudioBroadcastPage` 열기 2개 · 내 글 못 누름 1개<br>`RestrictMemberModal` 2개(기간 네 가지는 첫 시나리오에서 함께 본다) |
| 10. 지난 글 가리기 | 테스트 | `ChatService.send` same member id<br>`restrict` HIDE 3개(두 서버·닉네임·다시 막기)<br>`useChat` 2개<br>`ChatPanel` never show the member id<br>OBS 채팅창은 `useChat`의 목록을 그대로 그린다(`OverlayChatPage.tsx:17`) |
| 11. 후원 알림·TTS의 대기열 | 테스트 | `OverlayDonationsPage`·`OverlayTtsPage` HIDE 각 1개 |
| 12. `HIDE` 발행 실패, 롤백 | 테스트 | `restrict` publishing HIDE fails · rolls back |

**커버리지:** AC 12개 / 시나리오 92개 / 미커버 0개 / 테스트 아닌 확인 0개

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

테스트 파일 약칭: 통합 = `backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java`, 단위 = 같은 폴더의 `ChatRestrictionServiceTest.java`. 구현은 따로 적지 않으면 `backend/src/main/java/com/livestream/chat/` 아래다.

### AC 1 — 10분 막힌 회원이 채팅하면 본인에게만 RESTRICTED와 문구, 다른 채널은 그대로

✅ 충족
- 테스트: 통합:344(본인에게만, 두 서버의 다른 화면은 조용함), 통합:361(영구 문구, DB와 사본 둘 다), 통합:376(다른 채널), `ActiveRestrictionTest.java:18`·`25`·`32`
- 구현: `ChatService.java:56`(스크립트의 거절), `ActiveRestriction.java`의 `message()`, `ChatWebSocketHandler.java:105`
- 근거: 받은 JSON 전체를 `{type, code, message}`와 같은지 비교한다. 한국 시간은 09:40 UTC → 18:40과 날짜가 넘어가는 15:05 UTC → 1월 1일 00:05를 글자 그대로 본다.

### AC 2 — 막힌 회원의 후원은 403이고 포인트·원장·후원 내역이 그대로, 같은 요청은 같은 거절

✅ 충족
- 테스트: 통합:1079(403·코드·문구·보유 잔액·적립 계정·원장·후원 줄 수), 통합:1093(푼 뒤 같은 키로 다시 보내도 본문이 같고 돈이 그대로)
- 구현: `backend/src/main/java/com/livestream/donation/DonationService.java:68`(포인트를 빼기 전), `ChatRestrictionService.java:79`(DB를 읽음)
- 변이 검사
  - 확인을 지움 → 2개 실패(잡음)
  - 차감 뒤로 확인을 옮기고 `DonationService`와 `PointRequestCompleter` 둘 다 거절에도 커밋하게 함 → 2개 실패(잡음)
  - 차감 뒤로 옮기고 `DonationService`만 거절에 커밋하게 함 → 통과. 바깥 트랜잭션(`PointRequestCompleter`)이 롤백해 포인트가 그대로이므로 동작이 같은 변이다. 갭이 아니다.

### AC 3 — 기간 만료·먼저 풀기·다시 막기·안 막힌 회원 풀기

✅ 충족
- 테스트: 통합:438(채팅, 끝의 앞뒤), 통합:947·959(후원, 2초 전과 끝에 닿은 때), 통합:1039(목록), 통합:907(먼저 풀면 채팅·후원·목록), 통합:736(7일로 다시 시작, 한 줄), 통합:721(기간 네 가지), 통합:921(안 막힌 회원 204)
- 구현: `ChatService.java:57`, `ChatRestrictionMapper.xml:17`·`37`·`51`, `ChatRestrictionService.java:72`
- 근거: `뺀 경계:`(채팅의 정확히 같은 밀리초)는 이유가 성립한다. 판정에 쓰는 시각이 Redis `TIME`이라 테스트가 정할 수 없다.

### AC 4 — "제한 없음"이 Redis에 담긴 뒤 막기, Redis를 비운 뒤 다시 로그인

✅ 충족
- 테스트: 통합:389(`NONE`이 담긴 것을 확인한 뒤 막고 두 서버 모두 거절), 통합:401(`flushDb` 뒤 새 세션으로 거절)
- 구현: `ChatControlCopies.java:30`·`33`(사본 지우기), `ChatService.java:151`(모르면 DB)
- 변이 검사
  - 표시와 마무리 모두 사본을 지우지 않음 → 3개 실패(통합:389 포함, 잡음)
  - DB에서 읽은 기간 제한을 `NONE`으로 적음 → 13개 실패(통합:389·401 포함, 잡음)

### AC 5 — 읽는 중 막기, 10초를 넘는 읽기, 겹침과 마무리 실패

⚠️ 부분 충족 — 구현은 맞다. 막기가 **읽기보다 먼저 시작**한 순서를 지키는 테스트가 없다.
- 테스트: 통합:492(읽기와 채우기 사이에 막기 전체가 끝남), 통합:504(읽기 번호가 사라진 뒤), 통합:613·628·646(겹침, 막기 또는 풀기의 마무리 실패)
- 구현: `ChatControlCopies.java:49`(번호가 그대로이고 "변경 중"이 비었을 때만 채움), `:30`(표시 때 지우기), `:33`(마무리 때 지우기)
- 변이 검사
  - "변경 중" 확인을 지움 → 3개 실패(잡음)
  - 읽기 번호 확인을 지움 → 2개 실패(잡음)
  - 마무리가 자기 번호만이 아니라 집합 전체를 지움 → 3개 실패(잡음)
  - **마무리 때 사본을 지우지 않음(`:33` 삭제) → 46개 모두 통과(못 잡음)**
  - 표시 때 사본을 지우지 않음(`:30`) → 46개 모두 통과(못 잡음). 아래 `(선택)` 참고
- 근거: `:33`이 없으면 다음 순서로 "제한 없음"이 최대 10분 남는다. 막기가 "변경 중"을 적음 → 채팅이 읽기 번호를 적고 DB에서 "제한 없음"을 읽음(아직 커밋 전) → 막기가 커밋하고 번호를 뺌 → 채팅이 채움. AC의 "읽고 아직 채우지 않음, 그사이 막기가 끝나고 채우기가 이어지면"에 그대로 들어가는 순서다. 통합:492·504는 읽은 뒤에 막기를 시작하므로 표시 때의 지우기(`:30`)가 대신 막아 준다.
- 실행: `./gradlew test --tests "ChatRestrictionIntegrationTest*"` → 변이를 넣은 채 종료 코드 0

### AC 6 — 표시 실패 503, 읽기 실패 CHECK_FAILED

✅ 충족
- 테스트: 통합:854(막기 503, DB 0줄), 통합:928(풀기 503, 줄 유지), 통합:519(Redis 실패), 통합:534(DB 실패)
- 구현: `ChatControlCopies.java:76`부터의 `change`·`begin`, `ChatService.java:107`
- 근거: 실패 두 경우 모두 다른 서버의 화면이 조용하고, `close`가 불리지 않으며, 같은 연결로 다시 보낸 채팅이 전달되는 것까지 본다.

### AC 7 — 내 채널에만, 막기 오류, 스트리머가 아니면 403

✅ 충족
- 테스트: 통합:754(부른 사람의 채널에만), 단위:69·75(자기 자신), 단위:81·87(없는 닉네임·회원), 단위:93·99(둘 다 있음·없음), 단위:105와 통합:834(101자 거절·100자 통과), 통합:1115(없음·모르는 값·숫자 0), 통합:1126(403 세 API)
- 구현: `ChatRestrictionService.java:50`~`67`, `StudioChatRestrictionController.java`(채널을 요청에서 받지 않음), `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:66`
- 근거: 단위 테스트는 거절 때 DB·Redis·채팅에 손대지 않은 것도 확인한다. HTTP 상태는 `ErrorCode`에서 400·404로 확인했다.

### AC 8 — 활동 제한 화면

✅ 충족
- 테스트: 통합:993(21명: 20명 + 다음 쪽, 지금 닉네임), 통합:1017(정확히 20명), 통합:1028(필터), `frontend/src/pages/StudioRestrictionsPage.test.tsx:87`·`108`·`118`·`126`·`139`·`151`·`181`·`192`·`206`, `frontend/src/pages/StudioBroadcastPage.test.tsx:615`
- 구현: `ChatRestrictionMapper.xml:51`~`60`, `frontend/src/pages/StudioRestrictionsPage.tsx:32`·`132`
- 근거: 추가 뒤 맨 위 표시, 해제 뒤 빠짐, 실패 때 서버 문구와 입력 세 칸 유지를 각각 본다.

### AC 9 — 채팅 칸에서 닉네임을 눌러 막기

⚠️ 부분 충족 — 구현은 맞다. 방송하기 화면에서 **내가 쓴 글을 누를 수 없다**는 테스트가 없다.
- 테스트: `frontend/src/components/ChatPanel.test.tsx:359`·`367`(열기), `:375`(내 글), `:395`(남의 채널), `:405`(비로그인), `:420`(로그인 풀림), `frontend/src/pages/StudioBroadcastPage.test.tsx:640`·`646`(열기), `frontend/src/components/RestrictMemberModal.test.tsx:29`·`46`(기간 네 가지·닫힘·실패 때 남음)
- 구현: `frontend/src/components/ChatPanel.tsx:75`, `frontend/src/pages/StudioBroadcastPage.tsx:548`, `frontend/src/components/RestrictMemberModal.tsx`
- 근거: 두 화면은 `selectAuthor`를 따로 갖는다. `StudioBroadcastPage.tsx`의 `memberId === myId`가 빠져도 실패할 테스트가 없다. `grep -n "memberId" frontend/src/pages/StudioBroadcastPage.test.tsx` 결과 채팅 메시지의 회원 번호는 31과 32뿐이고, 로그인한 회원 번호 12로 온 메시지가 없다. 이 AC는 변이 검사 대상이 아니어서 읽기로 판정했다.

### AC 10 — 닉네임을 바꾸기 전과 뒤의 글이 모두 사라짐

✅ 충족
- 테스트: 통합:415(이름을 바꿔도 채팅 2개와 후원의 회원 번호가 같음), 통합:766(회원 번호로 막기, 두 서버에 하나씩), 통합:780(닉네임으로 막기), 통합:792(다시 막기), `frontend/src/components/useChat.test.ts:170`(그 회원 글만 지움), `frontend/src/components/ChatPanel.test.tsx:383`(번호가 화면에 없음)
- 구현: `ChatService.java:64`·`191`·`202`, `ChatRestrictionService.java:67`, `frontend/src/components/useChat.ts:77`
- 근거: `useChat`을 쓰는 화면은 `ChatPanel`·`StudioBroadcastPage`·`OverlayChatPage`·`OverlayDonationsPage`·`OverlayTtsPage` 다섯이고(grep), 앞의 셋은 `messages`를 그대로 그린다. 뒤의 둘은 AC 11에서 본다.

### AC 11 — 후원 알림과 TTS의 재생 중·대기열

✅ 충족
- 테스트: `frontend/src/pages/OverlayDonationsPage.test.tsx:199`, `frontend/src/pages/OverlayTtsPage.test.tsx:201`
- 구현: `frontend/src/pages/OverlayDonationsPage.tsx:36`~`43`, `frontend/src/pages/OverlayTtsPage.tsx:23`~`30`과 `:63`(읽기 멈춤)
- 근거: 철수 둘과 민수 하나를 넣고 바로 민수로 바뀌는 것, 음성은 `cancel` 한 번과 읽은 문장 목록을 본다. 재생이 끝난 항목을 `slice(1)`이 아니라 객체로 빼서 `HIDE`와 겹쳐도 다음 후원이 함께 빠지지 않는다.

### AC 12 — HIDE 발행 실패, 롤백

✅ 충족
- 테스트: 통합:868(발행 실패에도 성공하고 다음 채팅 거절), 통합:882(롤백이면 줄도 없고 화면도 조용함)
- 구현: `ChatService.java:202`, `ChatRestrictionService.java:65`~`67`(`change`가 커밋까지 끝난 뒤 발행)

### 시그니처 승인 때 붙은 조건 — HIDE는 받기 전에 온 글에만, 풀린 뒤 새 글은 모두 보임

✅ 충족
- 테스트: `useChat.test.ts:187`(새 채팅과 새 후원), `OverlayDonationsPage.test.tsx:214`, `OverlayTtsPage.test.tsx:217`(HIDE와 새 후원이 한 번에 그려져도 남음)
- 구현: `useChat.ts:77`은 받은 순간의 목록에서만 지우고 회원 번호를 기억하지 않는다. 오버레이는 `HIDE` 객체마다 한 번만 적용하고, 기다리던 것에서 뺀 다음 새 후원을 더한다. OBS 채팅창(`OverlayChatPage.tsx`)은 `messages`를 그대로 그리므로 같은 결과다.

### 범위 대조

✅ 이슈의 "건드리는 것"과 승인된 예외 안에 있다(`git diff main..HEAD --name-only`). 시그니처에 없던 세 가지의 판단:

- `frontend/src/components/restrictionDurations.ts`: 문제없음. 시그니처에 있는 두 화면이 같은 기간 목록을 쓰려고 나눈 상수이고 새 동작이 없다.
- 기간의 처음 선택값 "10분": 문제없음. AC가 정하지 않은 값이고 선택 칸에는 처음 값이 필요하다. 가장 짧은 기간이라 잘못 눌렀을 때 영향도 가장 작다.
- `MemberSignUpIntegrationTest`·`OperatorAccountIntegrationTest`의 5줄씩: 문제없음. `MemberMapper`를 직접 구현한 테스트용 클래스라 새 메서드가 없으면 컴파일되지 않는다. 넘겨주기만 하고 단언은 바뀌지 않았다.

### 요약

```
AC 12개 중 — ✅ 10 / ⚠️ 2 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

```
- [ ] [경계] `ChatService.send` — should reject the next message when the database is read during an open restriction and the fill comes after it finishes
- [ ] [경계] `StudioBroadcastPage` — should not make my own nickname clickable when my chat and donation are in the list
```

- 첫째(AC 5): `open(...)`으로 막기를 연 채 `readingBefore`의 `duringRead`에서 `complete()`를 부르면 된다. `ChatControlCopies.java:33`을 지우면 실패해야 한다.
- 둘째(AC 9): `memberId: 12`(로그인한 회원)인 메시지를 넣고 닉네임이 버튼이 아닌지 본다.

### 가짜 테스트 목록

가짜 테스트는 없다. 아래는 판정을 바꾸지 않는 것이다.

- `(선택)` 표시 때의 사본 지우기(`ChatControlCopies.java:30`)를 지키는 테스트가 없다. "제한 없음"이 담긴 상태에서 막기 **하나만** 있고 그 마무리가 실패하면 이 줄만 옛 값을 막는다. AC 5는 막기와 풀기가 겹친 경우를 말하고, 그때는 다른 변경의 마무리가 사본을 지워 판정이 맞다. 붙인다면 `[경계] ChatControlCopies.change — should reject the next message when no restriction was copied and the only restriction fails to finish its mark`

### 확인하지 않은 것

전체 테스트, `npm run build`, 브라우저에서 본 실제 화면.

### 실행한 명령 목록

```
1. git status --short, git diff --stat main..HEAD      → 깨끗함, 51개 파일
2. cat .claude/harness.json                            → scenariosDir 확인
3. gh issue view 169                                   → AC 12개 확인
4. git diff main..HEAD, cat (구현·테스트·PRD·사양)     → 본문의 근거를 읽음
5. grep -rn "useChat(" frontend/src                    → 쓰는 화면 5개
6. grep -n "memberId" StudioBroadcastPage.test.tsx     → 메시지의 회원 번호는 31·32뿐
7. gradlew test --tests "ChatRestrictionIntegrationTest*" --rerun → 46개 통과(변이 전)
8. 같은 테스트를 변이마다 실행(10번)                   → 잡음 7(AC 2 둘, AC 4 둘, AC 5 셋), 통과 3(AC 2의 동작이 같은 변이 하나, AC 5의 :30·:33)
9. npx vitest run useChat ChatPanel RestrictMemberModal Overlay 3개 StudioRestrictionsPage StudioBroadcastPage → 8개 파일 110개 통과
10. gradlew test --tests ActiveRestrictionTest* ChatRestrictionServiceTest* ChatRestrictionIntegrationTest* DonationServiceTest* → 종료 코드 0(되돌린 뒤)
11. git status --short                                 → 변이를 모두 되돌려 깨끗함
```

### 갭 판단

사용자가 "3개 모두 추가"로 정했다(2026-12-23). ⚠️ 둘의 추가 시나리오와 `(선택)` 하나를 `## 테스트 시나리오`에 더한다.

동작은 이미 구현돼 있어 세 테스트는 처음부터 통과했다. 지키는 코드를 하나씩 빼서 그 테스트가 실패하는지 보고 되돌렸다.

| 시나리오 | 뺀 코드 | 뺐을 때 |
| --- | --- | --- |
| `ChatService.send` read during an open restriction | `ChatControlCopies.java:33`(마무리 때 사본 지우기) | 48개 중 이 테스트만 실패(마지막 단언에서 `RESTRICTED`가 아님) |
| `ChatControlCopies.change` only restriction fails to finish its mark | `ChatControlCopies.java:30`(표시 때 사본 지우기) | 48개 중 이 테스트만 실패(마지막 단언에서 `RESTRICTED`가 아님) |
| `StudioBroadcastPage` my own nickname | `memberId === myId` 조건 | 37개 중 이 테스트만 실패(닉네임이 버튼이 됨) |

되돌린 뒤 `ChatRestrictionIntegrationTest`는 종료 코드 0(48개)이고 운영 코드에 남은 변경은 없다. 순서를 보는 두 테스트는 말한 순서가 실제로 일어났는지도 단언한다(읽을 때 변경 번호가 1개이고 채우기 전에 막기가 끝남 / 막은 뒤 번호가 남아 있음).

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 테이블 `chat_restriction`, 색인 `idx_chat_restriction_member` — `backend/src/main/resources/db/migration/V28__create_chat_restriction.sql`
- ✅ Redis 키 `chat:access:*`, `chat:access:changing:*` — `ChatControlCopies.java`
- ✅ API `GET·POST /api/studio/chat-restrictions`, `DELETE …/{memberId}` — `StudioChatRestrictionController.java`
- ✅ 후원 `CHANNEL_RESTRICTED`, 채팅 `RESTRICTED`·`CHECK_FAILED`, 막기 오류 코드 — `ErrorCode.java`, `ChatSendResult.java`, `ChatWebSocketHandler.java`
- ✅ `CHAT`·`DONATION`의 `memberId`, 새 메시지 `HIDE` — `ChatService.java`, `ChatMessage.java`
- ✅ 보내기 스크립트, `publishDonation` — `ChatService.java`
- ✅ 후원 확인 순서 — `DonationService.java`
- ✅ 닉네임으로 회원 찾기(승인된 예외) — `MemberMapper.java`, `MemberMapper.xml`
- ✅ 화면 — `StudioRestrictionsPage.tsx`, `StudioBroadcastPage.tsx`, `useChat.ts`, `ChatPanel.tsx`, `ChatAuthor.tsx`, `ChatDonation.tsx`, `OverlayDonationsPage.tsx`, `OverlayTtsPage.tsx`, `StudioViewers.module.css`, `ChatPanel.module.css`
- ✅ `UserOffIcon` 삭제(승인된 예외) — `icons.tsx`
- ✅ 새 파일 `api/chatRestrictions.ts`, `RestrictMemberModal.tsx`와 스타일, `restrictionDurations.ts`(두 화면이 같이 쓰는 상수, 새 동작 없음)
- ✅ 기존 테스트 기대값 세 개(`## 기대값이 바뀌는 기존 테스트`에 있음) — `StudioRestrictionsPage.test.tsx`, `StudioBroadcastPage.test.tsx`
- ✅ 그 밖의 기존 테스트는 생성자 인자, 가짜 매퍼의 새 메서드, 받는 메시지 타입, `hides`만 맞췄다. 지우거나 느슨하게 한 단언이 없다

목록에 있으나 바뀌지 않음: 없음

### 🔴 1 — 소수 회원 번호를 보내면 다른 정수로 바뀌어 그 회원이 막힌다

- 위치: `backend/src/main/java/com/livestream/chat/RestrictMemberRequest.java`(`Long memberId`), 쓰는 곳 `ChatRestrictionService.java:59`
- 상황: 스트리머가 `POST /api/studio/chat-restrictions`에 `{"memberId":31.9,"duration":"PERMANENT"}`를 보냄 → 없는 번호라 400이어야 하는데, 31번 회원이 있으면 200이고 31번 회원의 제한이 DB에 저장된다. 그 회원의 채팅과 후원이 막히고 `HIDE`로 지난 글도 사라진다
- 근거: Jackson은 `ACCEPT_FLOAT_AS_INT`가 기본으로 켜져 있어 `Long` 자리에 온 소수의 소수점 아래를 버린다. 이 저장소가 고정한 2.21.7로 같은 모양의 record를 읽어 `memberId=31`이 나오는 것을 확인했다. 이를 끄는 설정은 `application.yml`과 설정 클래스에 없다. 서비스가 받을 때는 이미 31이라 거를 수 없다. 화면은 정수만 보내므로 API로 직접 보낼 때만 나지만, 잘못된 값이 저장되는 조건에 든다. #113의 🔴 1(소수 카테고리 ID)과 같은 결함이고, `UpdateCategoryRequest.java`가 정수 토큰만 받는 방식으로 고쳤다. 실제 HTTP 요청으로는 확인하지 않았다
- 제안 시나리오: - [ ] [예외] `StudioChatRestrictionController.restrict` — should answer 400 INVALID_INPUT and restrict nobody when the member id is a decimal

같은 자리에서 `{"nickname":"철수","memberId":"","duration":"PERMANENT"}`는 빈 문자열이 null로 바뀌어 "철수"가 막힌다. 막히는 사람은 보낸 쪽이 적은 회원이 맞아 따로 🔴로 세지 않는다. 정수 토큰만 받게 고치면 함께 막힌다.

### ⚪ 1 — 해제나 추가 뒤 목록을 다시 읽지 못하면 옛 목록이 안내 없이 남는다

- 위치: `frontend/src/pages/StudioRestrictionsPage.tsx:89`, `:115-116`
- 상황: "해제"는 204로 성공했는데 이어지는 목록 조회가 500이나 연결 끊김으로 실패 → 풀린 회원이 목록에 남고 이유가 보이지 않는다. "추가"도 같아서 새 줄이 보이지 않는다
- 근거: 조회 오류 문구는 `emptyText`에 들어가고 `EmptyTable`은 줄이 0개일 때만 그것을 그린다. 따로 보이는 것은 "더 보기" 실패(`isFetchNextPageError`)뿐이다
- 🔴로 올리지 않은 이유: 막기와 풀기는 저장된 대로 맞고, 새로고침하거나 "해제"를 다시 누르면 맞춰진다. 목록 조회 하나만 실패해야 나온다. 고친다면 줄이 있을 때도 `restrictions.isError`의 문구를 보이면 된다

### ⚪ 2 — 막는 순간과 겹친 채팅은 HIDE보다 늦게 도착해 화면에 남을 수 있다

- 두 경로가 있다. (1) 채팅이 DB에서 "제한 없음"을 읽은 뒤 막기가 끝나면, 스크립트는 사본을 채우지는 않지만 읽어 온 값으로 판정해 발행한다(`ChatControlCopies.java:52`). (2) `ChatRedisConfig.java`의 수신 컨테이너는 메시지마다 새 스레드로 넘겨(spring-data-redis 3.5.13의 기본 실행기) 바로 앞 채팅과 `HIDE`의 순서가 뒤바뀔 수 있다
- PRD chat C4("실어 온 값으로 판정만 한다", "이미 확인을 지난 채팅과 후원은 나갈 수 있다")와 사양 6절("이미 처리 중이던 채팅이나 후원은 그대로 나올 수 있다. 다시 막으면 그것도 가려진다")이 받아들인 동작이다. 그다음 채팅은 거절된다

### ⚪ 3 — `ChannelRestrictedException`의 풀리는 때는 후원 경로에서만 나간다

- `GlobalExceptionHandler.handleBusiness`는 예외의 문구가 아니라 `ErrorCode`의 기본 문구를 보낸다. 지금은 `requireNotRestricted`를 부르는 곳이 후원 하나이고, `PointRequestFailureRecorder`가 `getMessage()`를 저장해 문구가 맞다. 다른 API가 이 메서드를 부르면 "{풀리는 때}까지"가 빠진다

### ⚪ 4 — 닉네임을 누를 수 있는지 정하는 코드가 두 화면에 따로 있다

- `ChatPanel.tsx`와 `StudioBroadcastPage.tsx`의 `selectAuthor`와 `restricting` 상태. "내 글과 번호 없는 글은 못 누른다"가 양쪽에 있다. 앞 조건(내 채널인지, 로그인했는지)이 달라 합칠지는 판단이 갈린다

**요약** — 🔴 1 / 🟡 0 / ⚪ 4 · 범위 ❌ 0

**확인했고 결함을 찾지 못한 곳**

- "변경 중" 순서(`ChatControlCopies`): 표시 → 커밋 → 마무리, 겹친 변경, 읽기 번호 덮어쓰기, 마무리 실패, 표시가 시간 초과로 실패한 경우를 코드로 따라갔다. 옛 값이 사본에 남는 경로를 찾지 못했다
- 스크립트 최대 세 번 호출: 한 번 읽은 값은 다음 호출에 실려 가서 닉네임과 제한을 한 번씩 읽으면 끝난다
- 후원: 확인이 포인트를 빼기 전이고 같은 트랜잭션이다. 거절은 요청 기록에 문구째 남는다
- 처음 막는 요청 둘: 중복 키 뒤 같은 트랜잭션에서 MERGE를 한 번 더 한다
- 승인 때 붙은 조건: `useChat`은 회원 번호를 기억하지 않고, 두 오버레이는 `HIDE` 객체마다 한 번만 기다리던 것에서 뺀 뒤 새 후원을 더한다. 풀린 뒤의 새 글을 거르는 코드가 없다
- `## 놓치기 쉬운 위험`의 `시나리오` 네 줄: 영구 제한은 `member_id`를 함께 읽어 막고(`ChatRestrictionMapper.xml`의 `findActive`), 동시 막기는 `ChatRestrictionService.java:86-91`, 열린 트랜잭션은 `ChatControlCopies.java:77-79`, 새 글은 `useChat.ts:80`이 막는다

**판단하지 않은 것**

- AC를 채웠는지, 테스트가 충분한지: `harness:ac-verifier`가 이미 봤다
- 회원 번호가 모든 시청자에게 가는 것, 권한 설정, 의존성: `/harness:security-review`의 몫이고 앞의 것은 PRD chat C5가 받아들였다
- 다른 탭에서 계정을 바꾼 뒤 남은 화면에서 막기: 문서가 `범위 밖`으로 정했다
- Redis와 DB의 시계 차이(1초 안): PRD chat C4가 받아들였다
- 참여 범위·저속 모드·금칙어: #170·#171

**실행한 명령 목록**

1. `cat .claude/harness.json`, `git status --short`, `git diff main...HEAD --stat`, `gh issue view 169` → 깨끗함, 51개 파일, AC와 건드리는 것 확인
2. `sed`로 이 문서의 시그니처·시나리오·위험·Red·Green·갭 판단, `prd/chat.md` C3~C5와 작은 결정, `spec-fixed.md` 6절, `conventions.md`, `cat CORE.md` → 기준 확인
3. `cat -n`과 `git diff main...HEAD`로 백엔드·프론트 운영 코드, SQL, 스타일 → 위 판정의 근거
4. `git diff --diff-filter=M main...HEAD -- 테스트` 중 `+`가 아닌 줄 → 승인된 기대값 말고 지운 단언 없음
5. `cat` `PointRequestGuard`·`PointRequestFailureRecorder`·`PointRequestClaimer`·`GlobalExceptionHandler` → 후원 거절의 문구가 저장되는 경로 확인
6. `cat application.yml`, `grep -rn "Coercion\|JsonNode"`, `grep -rn "ObjectMapper"`(설정 클래스), `cat UpdateCategoryRequest.java`, `issue-113.md` → 소수를 막는 설정 없음, 앞선 같은 결함 확인
7. Jackson 2.21.7 jar로 임시 폴더의 짧은 Java 파일 실행 → `31.9`는 `memberId=31`, `""`는 `memberId=null`
8. `javap -c -p RedisMessageListenerContainer`(3.5.13) → 기본 실행기가 `SimpleAsyncTaskExecutor`이고 메시지를 실행기로 넘김
9. `grep -A45 "function EmptyTable"` → 줄이 0개일 때만 `emptyText`를 그림
10. `git ls-tree main …/db/migration` → `main`의 마지막 번호는 27이라 V28이 겹치지 않음

테스트와 빌드는 돌리지 않았고 코드를 바꾸지 않았다.

### 결함 처리

재리뷰는 하지 않았다. Red에서 세 테스트가 모두 실패한 것을 보고 고쳤다.

- 🔴 1 고침: 소수 회원 번호를 보내면 Red에서 400 대신 200이 나왔다. `RestrictMemberRequest`의 `memberId`가 정수 토큰만 받게 해 400 `INVALID_INPUT`이고 아무도 막히지 않는다.
- ⚪ 1 고침(사용자 결정): 추가·해제 뒤 목록 조회가 실패하면 Red에서 안내가 없었다. 남은 목록 아래에 기존 조회 실패 문구를 보인다. 다음 쪽 조회 실패도 같은 자리에 그대로 보인다.

나머지 ⚪ 3개는 기록만 남긴다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

**요약** — 🔴 0 / 🟡 0 / ⚪ 4. `security-scope`가 `scan: true`(로그 2, 권한 1)라 스캔했다.

- 타입: `compileJava`·`compileTestJava` 성공, `tsc -b` 종료 코드 0
- 의존성: `npm audit` 0건, Trivy 0건(종료 코드 0). 이 이슈는 의존성을 바꾸지 않았다
- 비밀값: 운영 코드와 `perf`에서 하드코딩된 값과 알려진 접두사가 없고, 이 브랜치가 커밋한 `.env`도 없다
- 권한: `/api/studio/**`가 스트리머·운영자만 받고, 채널은 요청이 아니라 로그인한 회원으로 정한다. SQL 값은 모두 `#{}`로 묶었다

⚪ 무시 가능

- 예외 대장의 Trivy 항목들: 재검토 날짜(2027-03-10)가 지나지 않았다.
- 새 경고 로그 4개(`ChatControlCopies.java`, `ChatService.java`): 채널·회원 번호가 든 Redis 키와 예외 클래스 이름만 적는다. 이메일·닉네임·채팅 내용·세션 번호는 없다.
- `memberId`가 채팅 메시지로 모든 시청자에게 간다: PRD chat C5가 받아들였다. 화면에는 보이지 않고, 이 번호로 막는 API는 부른 사람의 채널에만 적용된다.
- `ChatAuthor.tsx`의 권한 적중: 닉네임을 누를 수 있게 할지 정하는 화면 표시일 뿐이고, 실제 권한은 서버가 확인한다.

마지막 변경 뒤에 돌린 전체 검증(종료 코드 0): 백엔드 1346개, 프론트 572개 통과, 실패·건너뜀 0. 린트 경고는 이 이슈가 건드리지 않은 `MyPointsPage.tsx`의 것이다.

전체 검증: {verify} 통과, 코드 지문 1444cfca0b6928ee588c7f337eeb84d4cfb8c54e
