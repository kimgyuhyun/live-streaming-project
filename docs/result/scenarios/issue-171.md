# 이슈 #171 — 금칙어가 든 채팅과 후원을 막는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/171
> PRD: `docs/result/prd/chat.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- PRD chat C4: 원본은 DB, `chat:rules` 사본(DB 값을 Redis에 복사해 둔 것)에 비교용 목록을 더한다. 확인 순서는 로그인 → 방송 중 → 활동 제한 → 참여 범위 → 금칙어 → 도배 → 저속 → 발행이다. 채널 주인은 금칙어를 건너뛴다. 거부된 글은 도배·저속 기록에 남지 않는다.
- 등록과 지우기는 `ChatControlCopies.change(ChatSettingsService.rules(channelId), ...)`를 지난다. 100개 제한은 채널 행을 잠그고 세어 지킨다.
- PRD donation 작은 결정·D2: 방송 중 → 활동 제한 → 금칙어 → 포인트 차감. 사본이 아니라 DB를 읽고, 거절은 요청 기록에 남아 같은 키에 재생된다.

### 저장

V30 `chat_banned_word`: `id`(IDENTITY 기본 키), `channel_id`(channel FK), `word` VARCHAR2(200 CHAR), `normalized_word` VARCHAR2(600 CHAR). 모두 NOT NULL이고 `(channel_id, normalized_word)`가 유니크다. NFC(글자를 합친 모양으로 맞추는 유니코드 규칙)로 바꾸면 코드 포인트가 최대 세 배로 늘 수 있어 비교용 열이 더 길다.

`chat:rules:{채널ID}` 사본에 `bannedWords`(비교용 단어 배열)를 더한다. 이 항목이 없는 사본은 "모른다"로 보고 DB에서 다시 채운다.

### 타입

```java
// com.livestream.chat
record BannedWord(long id, String word) {}
record RegisterBannedWordRequest(String word) {}
// Redis 사본 전용. API 응답 ChatSettings는 그대로다
record ChatRules(Audience audience, boolean slowModeEnabled, int slowModeSeconds, List<String> bannedWords) {}

public class ChatBannedWordService {
    List<BannedWord> list(long streamerMemberId)                 // 최근에 등록한 순
    BannedWord register(long streamerMemberId, String word)
    void delete(long streamerMemberId, long bannedWordId)
    List<String> normalizedWords(long channelId)                 // 사본을 채울 때
    public void requireNoBannedWord(long channelId, String text) // 후원. 빈 메시지면 조회하지 않는다
    static String comparable(String text)                        // 단어와 메시지에 같이 쓴다
}

static final ChatSendResult BANNED_WORD                          // Code.BANNED_WORD
```

`ChatService.send`와 `DonationService.donate`의 시그니처는 그대로다. 두 생성자의 마지막에 `ChatBannedWordService`를 더한다.

| 경로 | 요청 | 성공 |
| --- | --- | --- |
| GET /api/studio/chat-banned-words | 없음 | 200 `[{id, word}]` |
| POST /api/studio/chat-banned-words | `{word}` | 201 `{id, word}` |
| DELETE /api/studio/chat-banned-words/{id} | 없음 | 204 |

- `comparable`: 모든 공백(`\s`, `\p{Z}`) 제거 → NFC → 소문자(`Locale.ROOT`). 자모 사이에 공백을 넣은 글도 합쳐진다.
- 단어의 앞뒤 공백도 같은 기준(`\s`, `\p{Z}`)으로 뺀다. 비교용으로 바꾼 뒤 빈 글자가 되는 단어는 거절한다.
- 단어는 적힌 글자 그대로 찾는다. `.`이나 `%`를 패턴 기호로 읽지 않는다.
- 남의 금칙어 ID나 이미 지운 ID를 지우면 204이고 바뀌는 것이 없다.
- 권한은 `/api/studio/**`의 기존 규칙만 쓴다. 운영자도 자기 채널의 금칙어를 바꿀 수 있다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP·전달 |
| --- | --- | --- |
| 단어가 없음, 비교용으로 바꾸면 빈 글자, 보이는 글자 20자 초과, 코드 포인트 200개 초과 | INVALID_INPUT | 400 |
| 비교용으로 같은 단어가 있음(100개일 때도 이쪽이 먼저) | BANNED_WORD_DUPLICATED "이미 등록된 금칙어입니다" | 409 |
| 이미 100개 | BANNED_WORD_LIMIT "금칙어는 100개까지 등록할 수 있습니다" | 409 |
| 변경 표시 실패(등록·지우기) | CHAT_CONTROL_UNAVAILABLE | 503 |
| 후원 메시지에 금칙어 | BANNED_WORD "사용할 수 없는 단어가 있습니다" | 400 |
| 채팅에 금칙어 | BANNED_WORD(같은 문구) | 보낸 연결에만 ERROR |
| 확인 실패 | CHECK_FAILED | 보낸 연결에만 ERROR |

### 컴포넌트 Props

```ts
// api/chatBannedWords.ts
type BannedWord = { id: number; word: string }
fetchBannedWords(): Promise<BannedWord[]>
addBannedWord(word: string): Promise<BannedWord>
deleteBannedWord(id: number): Promise<void>

// pages/BannedWords.tsx — 설정 카드의 "채팅 금칙어 설정" 줄과 "금칙어 관리" 창
BannedWords({ memberId: number })
```

React Query 키는 `['chatBannedWords', memberId]`다. `StudioDashboardPage`와 `ChatSettingsSections`는 Props가 없다. 대시보드의 "금칙어 설정"은 `/studio/broadcast/settings#banned-words`로 가고, 도착하면 그 줄로 스크롤한다. `useChat.ts`의 오류 코드 타입에 `BANNED_WORD`를 더한다.

### 이 이슈에서 만들지 않는 것

- 폭이 없는 문자(U+200B 등)나 특수문자를 끼워 피하는 글 막기: PRD의 비교 규칙 밖이다
- 금칙어 수정·검색·페이지 나누기, 방송하기 화면에서 금칙어 관리
- 전달 지연에 주는 영향 측정: 배포 후(PRD chat C4)

## 범위 확인

| 구분 | 이슈와 대조 |
| --- | --- |
| 저장 | V30 `chat_banned_word`, `chat:rules`의 `bannedWords` — 목록 안 |
| API | GET·POST·DELETE 세 개, 후원 `BANNED_WORD`, 채팅 `ERROR` `BANNED_WORD` — 목록 안 |
| 기존 파일 | ChatService, ChatSendResult, DonationService, ErrorCode, ChatSettingsSections, StudioDashboardPage, useChat과 관련 테스트 — 목록 안. ChatWebSocketHandler는 결과 코드와 문구를 그대로 내보내 고칠 것이 없다 |

---

## 테스트 시나리오

### 정상

- [x] [정상] `StudioChatBannedWordController` — should return the created word and list only the caller's words newest first when words are registered
- [x] [정상] `ChatBannedWordService.comparable` — should give the same text when only spaces case or jamo composition differ
- [x] [정상] `ChatService.send` — should apply a registration and a deletion to the next message on both servers when copies are warm and after eviction
- [x] [정상] `ChatService.send` — should deliver the owner's message when it contains a banned word
- [x] [정상] `ChatService.send` — should deliver the word in another channel when only one channel bans it
- [x] [정상] `ChatService.send` — should use one send script and no database reads when the copy holds 100 words and the message has 200 characters
- [x] [정상] `DonationService.donate` — should accept a donation without a message when the channel has a banned word
- [x] [정상] `BannedWords` — should update the list and the count when a word is added and deleted in the window
- [x] [정상] `BannedWords` — should warn that a short word may block other words when the window opens
- [x] [정상] `StudioDashboardPage` — should scroll to the banned word row of the settings page when 금칙어 설정 is clicked
- [x] [정상] `StudioDashboardPage` — should offer 금칙어 설정 and hide unsupported settings when showing the dashboard and all three settings controls

### 경계

- [x] [경계] `ChatService.send` — should match symbols literally when the banned words contain a dot or a percent sign
- [x] [경계] `ChatBannedWordService.register` — should accept 1 and 20 visible characters and reject 0 and 21 with INVALID_INPUT when registering
- [x] [경계] `ChatBannedWordService.register` — should reject with INVALID_INPUT when the word has only ideographic or no-break spaces
- [x] [경계] `ChatBannedWordService.register` — should accept 200 code points and reject 201 with INVALID_INPUT when 20 visible characters carry combining marks
- [x] [경계] `ChatBannedWordService.register` — should answer BANNED_WORD_DUPLICATED when only spaces and case differ even at 100 words
- [x] [경계] `ChatBannedWordService.register` — should accept the 100th word and answer BANNED_WORD_LIMIT for the 101st when registering one by one
- [x] [경계] `ChatBannedWordService.register` — should register only one and keep 100 words when two servers add different words at once to 99
- [x] [경계] `ChatBannedWordService.register` — should register only one when two servers add the same word at once
- [x] [경계] `ChatService.send` — should avoid caching the old word list when a registration commits between database read and refill
- [x] [경계] `ChatService.send` — should avoid caching the old word list when a deletion commits between database read and refill
- [x] [경계] `ChatService.send` — should reject a banned word when the rules copy was written without a word list
- [x] [경계] `ChatService.send` — should answer RESTRICTED then FOLLOWERS_ONLY then BANNED_WORD when several rules reject the same message
- [x] [경계] `ChatService.send` — should leave the rate and slow mode records unchanged when a banned word is rejected

### 예외

- [x] [예외] `ChatWebSocketHandler` — should send only the sender BANNED_WORD without the word and publish nothing when spaces case or jamo differ
- [x] [예외] `DonationService.donate` — should answer 400 BANNED_WORD and leave balances ledger and donations unchanged when the message has a banned word
- [x] [예외] `DonationService.donate` — should replay the same BANNED_WORD rejection when the same key is sent again after the word is deleted
- [x] [예외] `ChatBannedWordService.delete` — should keep the word when another streamer deletes it by id
- [x] [예외] `ChatBannedWordService` — should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged when marking a registration or a deletion fails
- [x] [예외] `StudioChatBannedWordController` — should answer 400 INVALID_INPUT when the word is missing or null
- [x] [예외] `StudioChatBannedWordController` — should answer 403 on list register and delete when the member is not a streamer
- [x] [예외] `ChatService.send` — should return CHECK_FAILED and publish nothing when the banned words cannot be read
- [x] [예외] `BannedWords` — should show the reason and keep the input when adding a word fails
- [x] [예외] `BannedWords` — should show the reason and keep the row when deleting a word fails
- [x] [예외] `BannedWords` — should keep word lists separate when another member signs in

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `StudioChatBannedWordController` — should answer 403 on list register and delete when the member is not a streamer | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:66` | #171 이전 |

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/StudioBroadcastPage.test.tsx`의 `should hide rules and banned words when showing the dashboard and all three settings controls` | 화면에 "금칙어"가 없다 | [정상] `StudioDashboardPage` — should offer 금칙어 설정 and hide unsupported settings when showing the dashboard and all three settings controls. "금칙어 설정" 링크가 있고, 나머지 숨긴 항목은 그대로 없다 | #171이 금칙어 칸을 살린다 |
| `backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java`의 `should reload from the database when an access or rules copy lacks a required field` | 다시 채운 사본이 세 항목 | 세 항목 + `"bannedWords":[]`. 빠진 항목을 하나씩 만드는 목록에도 `bannedWords`를 더한다 | 사본의 필수 항목이 늘었다 |

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `ChatRestrictionIntegrationTest.java:1016`, `:1105` | `new ChatService(...)`에 새 인자 |
| `ChatRestrictionIntegrationTest.java`의 `deliversOnlyOneOfFiveConcurrentMessagesAcrossTwoServers` | 손으로 넣는 `chat:rules` 사본에 `"bannedWords":[]` |
| `ChatWebSocketIntegrationTest.java:775` | `new ChatService(...)`에 새 인자 |
| `DonationServiceTest.java:61` | `new DonationService(...)`에 새 인자 |
| `StudioBroadcastPage.test.tsx` | `../api/chatBannedWords.ts`를 가짜로 바꾼다 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1 공백·대소문자·자모가 달라도 채팅 거절, 본인에게만, 단어를 알리지 않음 | 테스트 | [예외] `ChatWebSocketHandler` — should send only the sender BANNED_WORD without the word and publish nothing when spaces case or jamo differ<br>[정상] `ChatBannedWordService.comparable` — should give the same text when only spaces case or jamo composition differ<br>[경계] `ChatService.send` — should match symbols literally when the banned words contain a dot or a percent sign |
| 2 후원 400, 돈 불변, 같은 요청 재생, 메시지 없는 후원 | 테스트 | [예외] `DonationService.donate` — should answer 400 BANNED_WORD and leave balances ledger and donations unchanged when the message has a banned word<br>[예외] `DonationService.donate` — should replay the same BANNED_WORD rejection when the same key is sent again after the word is deleted<br>[정상] `DonationService.donate` — should accept a donation without a message when the channel has a banned word<br>보유·적립·원장·후원 줄을 모두 확인한다 |
| 3 채널 주인과 다른 채널 | 테스트 | [정상] `ChatService.send` — should deliver the owner's message when it contains a banned word<br>[정상] `ChatService.send` — should deliver the word in another channel when only one channel bans it |
| 4 두 서버의 다음 메시지, 사본 삭제 후, 옛 목록이 남지 않음 | 테스트 | [정상] `ChatService.send` — should apply a registration and a deletion to the next message on both servers when copies are warm and after eviction<br>[경계] `ChatService.send` — should avoid caching the old word list when a registration commits between database read and refill<br>[경계] `ChatService.send` — should avoid caching the old word list when a deletion commits between database read and refill<br>[경계] `ChatService.send` — should reject a banned word when the rules copy was written without a word list |
| 5 중복 409, 공백뿐·20자 초과 400 | 테스트 | [경계] `ChatBannedWordService.register` — should answer BANNED_WORD_DUPLICATED when only spaces and case differ even at 100 words<br>[경계] `ChatBannedWordService.register` — should accept 1 and 20 visible characters and reject 0 and 21 with INVALID_INPUT when registering<br>[경계] `ChatBannedWordService.register` — should reject with INVALID_INPUT when the word has only ideographic or no-break spaces<br>[예외] `StudioChatBannedWordController` — should answer 400 INVALID_INPUT when the word is missing or null |
| 6 99개에서 동시 등록 | 테스트 | [경계] `ChatBannedWordService.register` — should register only one and keep 100 words when two servers add different words at once to 99<br>[경계] `ChatBannedWordService.register` — should accept the 100th word and answer BANNED_WORD_LIMIT for the 101st when registering one by one |
| 7 남의 금칙어, 등록·지우기 503과 DB 불변 | 테스트 | [예외] `ChatBannedWordService.delete` — should keep the word when another streamer deletes it by id<br>[예외] `ChatBannedWordService` — should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged when marking a registration or a deletion fails |
| 8 100개·200자에서 스크립트 한 번, DB 0번 | 테스트 | [정상] `ChatService.send` — should use one send script and no database reads when the copy holds 100 words and the message has 200 characters<br>뺀 경계: 100개와 200자는 들어올 수 있는 최댓값이다. 101개는 등록에서, 201자는 `ChatWebSocketHandler`에서 거절된다 |
| 9 목록·개수, 짧은 단어 안내, 실패 이유와 입력 유지, 대시보드 이동 | 테스트 | [정상] `BannedWords` — should update the list and the count when a word is added and deleted in the window<br>[정상] `BannedWords` — should warn that a short word may block other words when the window opens<br>[예외] `BannedWords` — should show the reason and keep the input when adding a word fails<br>[예외] `BannedWords` — should show the reason and keep the row when deleting a word fails<br>[정상] `StudioDashboardPage` — should scroll to the banned word row of the settings page when 금칙어 설정 is clicked<br>[정상] `StudioDashboardPage` — should offer 금칙어 설정 and hide unsupported settings when showing the dashboard and all three settings controls |

AC에 없는 목록 API의 모양·순서와 권한은 [정상] `StudioChatBannedWordController` — should return the created word and list only the caller's words newest first when words are registered, [예외] `StudioChatBannedWordController` — should answer 403 on list register and delete when the member is not a streamer 이 확인한다.

**커버리지:** AC 9개 / 시나리오 35개 / 미커버 0개 / 테스트 아닌 확인 0개

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 금칙어를 읽지 못했는데 통과시킨다 | 시나리오 | [예외] `ChatService.send` — should return CHECK_FAILED and publish nothing when the banned words cannot be read |
| 같은 단어를 동시에 두 번 등록하면 두 줄이 되거나 500이 난다 | 시나리오 | [경계] `ChatBannedWordService.register` — should register only one when two servers add the same word at once |
| 거절된 글이 도배·저속 기록을 써서 고쳐 쓴 다음 글까지 막힌다 | 시나리오 | [경계] `ChatService.send` — should leave the rate and slow mode records unchanged when a banned word is rejected |
| 결합 문자를 남용한 단어가 열 길이를 넘어 500이 난다 | 시나리오 | [경계] `ChatBannedWordService.register` — should accept 200 code points and reject 201 with INVALID_INPUT when 20 visible characters carry combining marks |
| 화면에 이전 회원의 금칙어가 보인다 | 시나리오 | [예외] `BannedWords` — should keep word lists separate when another member signs in |

---

## Red 기록

### 기존 구현으로 통과

- `should answer 403 on list register and delete when the member is not a streamer` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:66`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

### 실행 결과

- 백엔드: Gradle 종료 코드 1. 105건 중 28건 실패. 새 테스트 27건과 기대값을 바꾼 `should reload from the database when an access or rules copy lacks a required field` 1건이다. 새 테스트는 모두 `not implemented`이고, 바꾼 테스트는 사본에 `bannedWords`가 없어 단언에서 실패했다.
- 프론트엔드: Vitest 종료 코드 1. 53건 중 7건 실패. `BannedWords` 5건은 `not implemented`, 대시보드 2건은 "금칙어 설정" 링크를 찾지 못했다.
- 테스트가 금칙어를 DB에 직접 넣고 세므로 V30을 이 단계에서 함께 만들었다.

## Green 기록

- 이번 이슈의 시나리오 35건(백엔드 28건·프론트 7건)이 모두 통과했다. 같은 영역까지 합쳐 백엔드 `com.livestream.chat`·`com.livestream.donation` 513건, 프론트 `src/pages`·`src/components` 569건이 통과했다.
- 장치를 빼면 테스트가 실패하는지 한 번씩 확인하고 되돌렸다.
  - 채널 행 잠금을 빼면 99개에서 동시에 등록한 두 건이 모두 등록에 성공했고(한 건만 성공해야 한다), 같은 단어의 동시 등록은 유니크 제약에 걸려 `DuplicateKeyException`이 났다. 잠금을 두면 한 건만 성공한다.
  - Lua `string.find`의 "글자 그대로" 인자를 빼면 "a.b"가 "acb"를 막았다.
- `ChatWebSocketHandler`는 결과 코드와 문구를 그대로 내보내 고치지 않았다.
- 금칙어 관리 창의 틀은 `PointChargeModal.module.css`를 가져다 썼다.
- 실제 화면은 미확인이다. 커버리지 측정 명령은 설정되어 있지 않다.

### 준비 코드 수정

- `DonationServiceTest.java`의 `setUp`, `ChatRestrictionIntegrationTest.java`의 `readingBefore`·`reportsDatabaseFailure`, `ChatWebSocketIntegrationTest.java`의 닉네임 변경 테스트: 생성자에 `ChatBannedWordService` 인자를 더했다. 두 생성자가 금칙어 확인을 받기 때문이다. 단언은 그대로다.
