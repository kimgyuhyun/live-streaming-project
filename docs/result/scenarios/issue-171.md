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
- [x] [예외] `BannedWords` — should clear the reason and keep the input when the window is closed after adding a word fails
- [x] [예외] `BannedWords` — should clear the reason when the input is edited after adding a word fails
- [x] [예외] `BannedWords` — should clear the reason when the window is closed after deleting a word fails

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
| 9 목록·개수, 짧은 단어 안내, 실패 이유와 입력 유지, 대시보드 이동 | 테스트 | [정상] `BannedWords` — should update the list and the count when a word is added and deleted in the window<br>[정상] `BannedWords` — should warn that a short word may block other words when the window opens<br>[예외] `BannedWords` — should show the reason and keep the input when adding a word fails<br>[예외] `BannedWords` — should show the reason and keep the row when deleting a word fails<br>[예외] `BannedWords` — should clear the reason and keep the input when the window is closed after adding a word fails<br>[예외] `BannedWords` — should clear the reason when the input is edited after adding a word fails<br>[예외] `BannedWords` — should clear the reason when the window is closed after deleting a word fails<br>[정상] `StudioDashboardPage` — should scroll to the banned word row of the settings page when 금칙어 설정 is clicked<br>[정상] `StudioDashboardPage` — should offer 금칙어 설정 and hide unsupported settings when showing the dashboard and all three settings controls |

AC에 없는 목록 API의 모양·순서와 권한은 [정상] `StudioChatBannedWordController` — should return the created word and list only the caller's words newest first when words are registered, [예외] `StudioChatBannedWordController` — should answer 403 on list register and delete when the member is not a streamer 이 확인한다.

**커버리지:** AC 9개 / 시나리오 38개 / 미커버 0개 / 테스트 아닌 확인 0개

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

약칭: `CRIT` = `backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java`, `BWS` = `backend/src/main/java/com/livestream/chat/ChatBannedWordService.java`, `CS` = `backend/src/main/java/com/livestream/chat/ChatService.java`

### AC 1 — Given 금칙어 "Bad 말", When "이건 b a d말 이야"를 보내면, Then 본인에게만 `BANNED_WORD`

✅ 충족
- 테스트: `should send only the sender BANNED_WORD without the word ...` (CRIT:1060), `should give the same text when only spaces case or jamo composition differ` (`ChatBannedWordServiceTest.java:19`), `should match symbols literally ...` (CRIT:972)
- 구현: `comparable` (BWS:78), 스크립트 비교 (CS:81), 오류 전송 (`ChatWebSocketHandler.java:106`)
- 근거: AC의 문장, 전각 공백, 자모로 나뉜 "말", 자모 사이 공백까지 네 가지를 보낸다. 오류 JSON 전체를 비교하므로 단어가 섞여 나가면 실패한다. 보낸 연결과 다른 서버의 연결 모두 그 밖의 메시지가 없음을 확인한다.
- `ChatWebSocketHandler`는 `result.code().name()`과 `result.message()`를 그대로 내보낸다. 고칠 것이 없다는 설명이 맞다.

### AC 2 — Given 같은 금칙어, When 후원하면, Then 400이고 돈이 그대로, 같은 요청은 같은 거절, 메시지 없는 후원은 된다

✅ 충족
- 테스트: `should answer 400 BANNED_WORD and leave balances ledger and donations unchanged ...` (CRIT:2105), `should replay the same BANNED_WORD rejection ...` (CRIT:2119), `should accept a donation without a message ...` (CRIT:2093)
- 구현: `requireNoBannedWord` (BWS:67), 포인트 차감 전 호출 (`DonationService.java:73`)
- 근거: `money()`(CRIT:2045)가 보유 잔액, 적립 계정 수, 원장 줄 수, 후원 줄 수를 DB에서 읽는다. 적립 계정이 0개이므로 적립된 포인트도 없다. 재생은 단어를 지운 뒤에 보내 다시 판정한 결과가 아님을 확인한다. 메시지 항목이 없는 요청과 공백 메시지가 모두 201이다.
- 변이 검사: 아래 표의 A1·B1을 테스트가 잡았다.

### AC 3 — Given 금칙어가 있는 채널, When 주인이 채팅하면, Then 전달된다. 다른 채널에서는 쓸 수 있다

✅ 충족
- 테스트: `should deliver the owner's message ...` (CRIT:931), `should deliver the word in another channel ...` (CRIT:944)
- 구현: 주인이면 규칙을 읽지 않는다 (CS:49), 사본 키가 채널별이다 (`ChatSettingsService.rules`)
- 근거: 두 테스트 모두 같은 단어가 일반 회원에게는 `BANNED_WORD`임을 먼저 확인한다. 주인의 글은 다른 서버의 연결이 실제로 받는다.

### AC 4 — Given 방송 중, When 등록하거나 지우면, Then 두 서버 모두 다음 메시지부터, 옛 목록이 남지 않는다

✅ 충족
- 테스트: `should apply a registration and a deletion to the next message on both servers ...` (CRIT:912), `should avoid caching the old word list when a registration commits ...` (CRIT:1004), `... when a deletion commits ...` (CRIT:1011), `should reject a banned word when the rules copy was written without a word list` (CRIT:1019)
- 구현: `copies.change(rules)`로 감싼 등록과 삭제 (BWS:44, BWS:56), `bannedWords`가 없는 사본 다시 읽기 (CS:63)
- 근거: 두 서버의 사본이 담긴 상태와 `chat:rules`를 지운 상태에서 확인한다. 옛 목록은 DB를 읽은 뒤 사본을 채우기 직전에 다른 서버가 커밋하게 만들어, 사본이 비어 있고 다음 메시지가 새 목록을 따르는지 본다.

### AC 5 — Given "bad", When "B a D"를 등록하면, Then 409. 공백뿐이거나 20자를 넘으면 400

✅ 충족
- 테스트: `should answer BANNED_WORD_DUPLICATED ...` (CRIT:1147), `should accept 1 and 20 visible characters and reject 0 and 21 ...` (CRIT:1116), `should reject with INVALID_INPUT when the word has only ideographic or no-break spaces` (CRIT:1128), `should answer 400 INVALID_INPUT when the word is missing or null` (CRIT:1248)
- 구현: 길이와 빈 글자 검사 (BWS:47), 중복 검사 (BWS:84)
- 근거: 0·1자와 20·21자 양쪽 경계가 있다. 문구와 HTTP 상태는 `ErrorCode`에서 409와 400으로 확인했다.

### AC 6 — Given 99개, When 서로 다른 두 개를 동시에 등록하면, Then 하나만 등록되고 100개

✅ 충족
- 테스트: `should register only one and keep 100 words when two servers add different words at once to 99` (CRIT:1166), `should accept the 100th word and answer BANNED_WORD_LIMIT for the 101st ...` (CRIT:1157)
- 구현: 채널 행 잠금 (BWS:85) 뒤에 세고 넣는다. 잠금은 `ChatSettingsMapper.xml:10`의 `FOR UPDATE WAIT 5`다
- 근거: 두 서버의 서비스를 동시에 출발시켜 5번 되풀이하고, 매번 결과가 `OK` 하나와 `BANNED_WORD_LIMIT` 하나이며 DB에 100줄인지 본다.
- 변이 검사: 아래 표의 A2·B2를 테스트가 잡았다.

### AC 7 — Given 스트리머 A, When B의 금칙어 ID로 지우면, Then 남는다. "변경 중"을 쓸 수 없으면 503이고 DB는 그대로다

✅ 충족
- 테스트: `should keep the word when another streamer deletes it by id` (CRIT:1190), `should answer 503 CHAT_CONTROL_UNAVAILABLE and leave the database unchanged ...` (CRIT:1202)
- 구현: `DELETE ... WHERE id = ? AND channel_id = ?` (`ChatBannedWordMapper.xml`의 `delete`), 표시 실패 시 DB 변경 전에 던짐 (`ChatControlCopies.begin`)
- 근거: 남이 지우면 남고 주인이 지우면 사라지는 것을 함께 본다. 503은 등록과 지우기를 각각 HTTP로 불러 확인하고 DB의 단어 목록을 비교한다.

### AC 8 — Given 100개와 200자, When 채팅하면, Then 스크립트 한 번, DB 0번

✅ 충족
- 테스트: `should use one send script and no database reads when the copy holds 100 words and the message has 200 characters` (CRIT:956)
- 구현: 비교 목록을 사본에서 읽고 비교용 메시지를 인자로 넘긴다 (CS:81, CS:239)
- 근거: 사본에 100개가 있음을 확인한 뒤 보내기 스크립트 호출 1번과 `verifyNoInteractions(sql)`을 확인한다. 이어 200자 메시지 끝의 금칙어가 막히는 것도 본다.
- `뺀 경계`의 이유는 성립한다. 101개는 등록에서, 201자는 `ChatWebSocketHandler`의 길이 검사에서 거절된다.

### AC 9 — Given 설정 화면, When "금칙어 관리"에서 등록하고 지우면, Then 목록·개수·안내·실패 이유·입력 유지, 대시보드 이동

✅ 충족
- 테스트: `BannedWords.test.tsx:61`(목록과 개수), `:74`(안내), `:80`(등록 실패 이유와 입력 유지), `:91`(지우기 실패), `StudioDashboardPage.test.tsx:35`(대시보드에서 금칙어 줄로 스크롤), `StudioBroadcastPage.test.tsx:236`("금칙어 설정" 링크)
- 구현: `frontend/src/pages/BannedWords.tsx`, `ChatSettingsSections.tsx`, `StudioDashboardPage.tsx`
- 근거: API는 가짜지만 가짜가 목록 상태를 가지므로 다시 읽어 화면이 바뀌는 경로를 지난다. `api/chatBannedWords.ts`의 경로와 메서드는 컨트롤러와 같음을 읽어서 확인했다. 실제 브라우저에서는 확인 안 함.

### 승인 조건

- 조건 1(기호를 글자 그대로): 지켜졌다. 채팅은 `string.find(..., 1, true)`(CS:81), 후원은 `String.contains`(BWS:67)다. CRIT:972가 "a.b"는 "acb"를 막지 않고, "100%"는 "100"을 통과시키고 "100% 확실"을 막는 것을 확인한다. 후원 쪽의 기호는 코드로만 확인했다.
- 조건 2(빈 글자가 되는 단어, 같은 공백 기준): 지켜졌다. 앞뒤 공백과 전체 공백 제거가 같은 `WHITESPACE` 상수를 쓰고, 단어와 메시지가 같은 `comparable`을 지난다. CRIT:1128이 전각 공백, 줄바꿈 없는 공백, 섞인 공백의 400을 확인한다.

### 변이 검사 (AC 2·AC 6)

| 묶음 | 변이 | 실패해야 할 테스트 | 결과 |
| --- | --- | --- | --- |
| A1 | 후원의 금칙어 확인 제거 | 후원 거절, 후원 재생 | 둘 다 실패 |
| A2 | 채널 행 잠금 제거 | 99개 동시 등록, 같은 단어 동시 등록 | 둘 다 실패 |
| B1 | 금칙어 확인을 돈 이동 뒤로 옮기고 거절에도 커밋(`noRollbackFor`) | 후원 거절, 후원 재생 | 둘 다 돈 단언에서 실패(`[4000, 1, 2, 1]`, 기대 `[5000, 0, 0, 0]`) |
| B2 | 100개 비교를 `>=`에서 `>`로 | 99개 동시 등록, 101번째 등록 | 둘 다 실패 |

묶음마다 104건 중 예상한 4건만 실패했다. 되돌린 뒤 모두 통과했고 `git status`가 깨끗했다.

### 요약

AC 9개 중 — ✅ 9 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음

### 실행한 명령

1. `cat .claude/harness.json`, `gh issue view 171` → 설정과 AC 9개 확인
2. `git diff main -- backend/src/main docs/result/prd`, `-- backend/src/test`, `-- frontend` → 구현과 테스트 본문 확인
3. `cat`으로 `ChatService`·`ChatControlCopies`·`ChatWebSocketHandler`·`MessageText`·`ChatSettingsService`·`DonationController`·`PointRequestGuard`, `sed`로 `DonationService` → 실제 경로 확인
4. `grep`으로 CRIT의 `money()`·`atOnce`·`assertSilent`·`keysWith`와 테스트 줄 번호, PRD와 사양의 금칙어 규칙 확인
5. 변이 묶음 A 적용 후 `./gradlew test --tests "ChatRestrictionIntegrationTest*"` → 104건 중 4건 실패(예상대로), 되돌림
6. 변이 묶음 B 적용 후 같은 명령 → 104건 중 4건 실패(예상대로), 되돌림
7. `./gradlew test --tests "ChatRestrictionIntegrationTest*" --tests "ChatBannedWordServiceTest*"` → BUILD SUCCESSFUL, 실패 0
8. `npx vitest run src/pages/BannedWords.test.tsx src/pages/StudioDashboardPage.test.tsx src/pages/StudioBroadcastPage.test.tsx` → 53건 통과
9. `git status --short` → 변이가 남지 않음

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 테이블 `chat_banned_word`(V30) — `backend/src/main/resources/db/migration/V30__create_chat_banned_word.sql`
- ✅ `chat:rules`에 비교용 금칙어 목록 — `backend/src/main/java/com/livestream/chat/ChatRules.java`, `ChatService.java`
- ✅ `GET·POST /api/studio/chat-banned-words`, `DELETE …/{id}` — `backend/src/main/java/com/livestream/chat/StudioChatBannedWordController.java`
- ✅ 후원 실패 코드 `BANNED_WORD`(400) — `backend/src/main/java/com/livestream/common/error/ErrorCode.java`, `donation/DonationService.java`
- ✅ 채팅 `ERROR` `BANNED_WORD` — `backend/src/main/java/com/livestream/chat/ChatSendResult.java`
- ✅ #170의 사본 읽기 — `backend/src/main/java/com/livestream/chat/ChatService.java`(`readRules`)
- ✅ 화면 — `frontend/src/pages/ChatSettingsSections.tsx`, `StudioDashboardPage.tsx`, `frontend/src/components/useChat.ts`
- ✅ 기존 테스트 기대값(승인된 표에 있음) — `frontend/src/pages/StudioBroadcastPage.test.tsx`, `ChatRestrictionIntegrationTest.java`의 사본 다시 채우기 테스트
- ✅ 준비 코드만 수정 — `DonationServiceTest.java`, `ChatWebSocketIntegrationTest.java`, `ChatRestrictionIntegrationTest.java`(생성자 인자, 사본의 `bannedWords`, `donate` 도우미에 본문 인자), `StudioDashboardPage.test.tsx`(가짜 API)
- ✅ PRD 비교 순서 수정(승인됨) — `docs/result/prd/chat.md`

목록에 있으나 바뀌지 않음:
- `ChatWebSocketHandler.java` — 결과 코드와 문구를 그대로 내보내므로 고칠 것이 없다

### 🟡 1 — 등록 요청 DTO에 형식 검증이 없다

- 위치: `backend/src/main/java/com/livestream/chat/RegisterBannedWordRequest.java:3`, `StudioChatBannedWordController.java:34`
- 어긋난 규칙: CORE.md "계층과 DTO"의 "형식 검증은 요청 DTO에서, 불변식 검증은 엔티티에서 한다. 한쪽만 하지 않고". Service에서만 검증하는 예외는 저장소 `CLAUDE.md`에 후원·충전 요청만 있다.
- 동작은 맞다. `word`가 없거나 null이면 Service의 `wordOf`가 빈 글자로 바꿔 400 `INVALID_INPUT`을 낸다.
- 바꿀 방향: `word`에 `@NotBlank`, 컨트롤러에 `@Valid`를 붙인다(`UpdateTitleRequest`와 같은 방식). 보이는 글자 수와 전각 공백은 애노테이션으로 셀 수 없으므로 Service 검증은 그대로 둔다. 같은 패키지의 `RestrictMemberRequest`(#169)도 Service에서만 검증하므로, 그 관례를 따르기로 하면 버려도 된다.

### ⚪ 1 — 등록에 실패한 뒤 창을 닫아도 지난 실패 문구가 남는다

- 위치: `frontend/src/pages/BannedWords.tsx`의 `failure = save.error ?? query.error`와 `{!open && alert}`
- 상황: 중복 단어로 409를 받고 창을 닫으면 설정 카드의 금칙어 줄에 "이미 등록된 금칙어입니다"가 다음 저장이나 화면 이동까지 남는다. 입력을 고쳐도 문구가 지워지지 않는다. `DonationModal`은 입력을 바꾸면 `mutation.reset()`으로 지운다.
- ⚪인 이유: 저장되는 값은 맞고, 이유를 보이고 입력을 남긴다는 AC와도 어긋나지 않는다. 창을 닫을 때나 입력을 바꿀 때 `save.reset()`을 부르면 없어진다.

### ⚪ 2 — 대문자 시그마(Σ)로 끝나는 그리스어 단어는 뒤에 글자가 이어지면 막히지 않는다

- 위치: `backend/src/main/java/com/livestream/chat/ChatBannedWordService.java`의 `comparable`
- 상황: 금칙어 "ΟΣ"는 "ος"(단어 끝 모양)로, 메시지 "ΟΣ Α"는 공백이 빠진 뒤 "οσα"로 바뀌어 서로 맞지 않는다. JDK 21로 실행해 확인했다. `toLowerCase`가 Σ만 앞뒤 글자를 보고 바꾸기 때문이다.
- ⚪인 이유: 비교 규칙은 PRD가 정한 그대로이고, 한국어 서비스에서 정상 흐름으로 보기 어렵다.

### ⚪ 3 — 보이지 않는 문자만으로 된 금칙어가 등록된다

- 위치: `ChatBannedWordService.java`의 `WHITESPACE`
- 상황: API나 붙여넣기로 U+200B만 보내면 201이고 목록에 빈 줄처럼 보인다. U+200B는 `\s`에도 `\p{Z}`에도 없다.
- ⚪인 이유: 조건 2는 "비교용으로 바꾼 뒤 빈 글자"를 기준으로 하고, 시나리오 문서가 폭이 없는 문자를 이번 범위에서 뺐다. 단어와 메시지에 같은 기준이 적용되고, 지우기도 된다.

### ⚪ 4 — 금칙어 목록을 한 번에 100줄 읽는데 가져오는 묶음 크기를 정하지 않았다

- 위치: `backend/src/main/resources/mapper/chat/ChatBannedWordMapper.xml`의 `findNormalizedWords`
- 상황: 매퍼와 설정에 `fetchSize`가 없다. Oracle JDBC의 기본값은 10줄이라, 금칙어가 100개면 메시지 있는 후원 한 건마다 트랜잭션 안에서 DB를 열 번쯤 오간다.
- ⚪인 이유: 결과는 맞고 포인트 행을 잠그기 전이라 잠금 시간은 늘지 않는다. 실제 왕복 수와 시간은 확인 안 함. select에 `fetchSize="100"`을 두면 줄어든다.

### ⚪ 5 — `ownChannelId`가 `ChatRestrictionService`의 것과 똑같다

- 위치: `ChatBannedWordService.java`의 `ownChannelId`
- ⚪인 이유: 회원의 채널을 찾아 없으면 `CHANNEL_NOT_FOUND`를 던지는 코드는 이미 다섯 개가 넘는 서비스에 같은 모양으로 있다. 이번 이슈만 고치면 오히려 방식이 둘이 된다.

### 승인 조건과 놓치기 쉬운 위험

- 조건 1(적힌 글자 그대로): 어긋나는 코드가 없다. 채팅은 `string.find(…, 1, true)`, 후원은 `String.contains`다.
- 조건 2(빈 글자, 같은 공백 기준): 어긋나는 코드가 없다. 앞뒤 공백과 전체 공백이 같은 `WHITESPACE`를 쓰고, 단어와 메시지가 같은 `comparable`을 지난다. 전각 공백·줄바꿈 없는 공백·U+2028만 든 단어가 빈 글자가 됨을 실행해 확인했다.
- 금칙어를 읽지 못했는데 통과: 막혔다. DB 오류는 `DataAccessException`으로 올라와 `CHECK_FAILED`가 되고, `bannedWords`가 없는 사본은 다시 읽는다.
- 같은 단어 동시 등록: 막혔다. 채널 행을 잠근 뒤 중복과 개수를 보고, 유니크 제약이 한 번 더 막는다.
- 거절된 글이 도배·저속 기록을 씀: 막혔다. 두 기록을 쓰기 전에 돌아간다.
- 열 길이 초과로 500: 막혔다. 단어는 코드 포인트 200개까지다. 모든 코드 포인트를 하나씩 바꿔 보니 가장 많이 늘어난 것이 3개라 600자 열에 들어간다.
- 이전 회원의 금칙어가 보임: 막혔다. 조회 키와 컴포넌트 `key`에 회원 ID가 들어간다.
- 거절된 후원 뒤 메시지를 고쳐 다시 보내기: 화면이 400을 받거나 메시지를 바꾸면 요청 키를 버리므로 지난 거절이 재생되지 않는다.

### 요약

🔴 0 / 🟡 1 / ⚪ 5 · 범위 ❌ 0

### 판단하지 않은 것

- 남의 금칙어 ID를 지울 때 404가 아니라 204인 것 — CORE.md "인가와 입력"은 404지만, 승인된 시그니처와 PRD의 "풀기와 지우기는 204"가 정했다
- 다른 탭에서 계정을 바꿨을 때 이 목록 API에 `X-Studio-Member-Id` 확인이 없는 것 — 팔로워·활동 제한 목록에는 있지만 이번 이슈의 AC·시그니처·PRD에 없는 요구다. 채팅 설정 API(#170)에도 없다
- JSON 숫자·참거짓이 글자로 바뀌어 등록되는 것(`{"word": 123}` → "123") — 값이 틀어지지 않고, 다른 글자 입력 API도 같은 방식으로 받는다
- 채널 행 잠금을 5초 안에 얻지 못했을 때의 응답 — `lockChannel`은 #170의 코드다
- AC 충족 여부와 비밀값·의존성 취약점 — `harness:ac-verifier`와 `/harness:security-review`의 몫이다
- 실제 브라우저의 모습 — 읽어서만 봤다

### 실행한 명령 목록

1. `cat .claude/harness.json`, `git diff main...HEAD --stat` → 설정과 변경 파일 27개 확인
2. `git diff main...HEAD -- backend/src/main`, `-- frontend` → 운영 코드 변경 전체를 읽음
3. `gh issue view 171`, 이 문서와 PRD chat C4·작은 결정, `docs/conventions.md`, CORE.md의 해당 절 → 범위와 규칙 확인
4. `cat`으로 `ChatService`·`ChatControlCopies`·`ChatSettingsService`·`ChatRestrictionService`·`MessageText`·`ChatWebSocketHandler`·`DonationService`·`DonationController`·`PointRequestGuard` 등 → 호출 경로와 트랜잭션 확인
5. `cat`으로 `useChat.ts`·`client.ts`·`usePointRequestKey.ts`·`pointRequest.ts`·`DonationModal.tsx`·`StudioSettingsPage.tsx`와 스타일 → 화면 쪽 실패 처리와 요청 키 확인
6. `git diff --diff-filter=M main...HEAD`(테스트 파일) → 바뀐 기존 단언이 승인된 표의 두 건뿐임을 확인
7. `ls …/db/migration` → 마지막 번호가 V30이고 겹치지 않음
8. `grep`으로 `fetchSize`, `@Valid`, `findByMemberId(`, `X-Studio-Member-Id` → `fetchSize` 설정 없음, 다른 요청 DTO의 검증 방식과 중복 위치 확인
9. 비교 규칙만 옮긴 임시 Java 파일을 저장소 밖에서 JDK 21로 실행 → 공백만 든 단어는 빈 글자, 띄어 쓴 자모는 합쳐짐, 시그마 불일치, U+200B는 남음, 늘어나는 길이 최대 3배. 파일은 지웠다
10. `git diff main...HEAD --check` → 공백 오류 없음

테스트 스위트는 돌리지 않았다.

### 결함 처리

- ⚪ 1 — 고침: 새 테스트 3건(등록 실패 뒤 창 닫기, 입력 고치기, 삭제 실패 뒤 창 닫기)의 실패를 확인하고 고쳤다. 저장 중에 창을 닫으면 지우지 않아, 그 저장이 실패한 이유는 설정 줄에 나온다.
- ⚪ 4 — 고침: `findNormalizedWords`에 `fetchSize="100"`을 줬다. 100개를 읽을 때 DB 왕복이 4번에서 2번으로, 10개를 읽을 때 2번에서 1번으로 줄었다. 테스트 Oracle에서 이 조회 앞뒤 세션 통계 `SQL*Net roundtrips to/from client`의 차이를 한 번씩 쟀다. 리뷰가 예상한 열 번보다는 적었다. 사본을 채울 때와 후원이 같은 조회를 쓴다.

⚪ 2·3·5는 고치지 않고 기록만 남긴다. 고친 뒤 재리뷰는 하지 않았다.

## 리팩터

| 항목 | 내용 |
| --- | --- |
| 고친 것 | `RegisterBannedWordRequest.java`, `StudioChatBannedWordController.java` — 컨벤션 불일치. `word`에 `@NotBlank`, 요청 인자에 `@Valid`를 붙였다. 서비스 검증은 그대로다 |
| 포기한 것 | 없음 |
| 손대지 않은 것 | 없음 |
| 테스트 | 기준선은 Green과 AC 검증의 통과다. 고친 뒤 `ChatRestrictionIntegrationTest`·`ChatBannedWordServiceTest`·`DonationServiceTest` 126건이 통과했다. 이 실행에는 ⚪ 4의 `fetchSize`도 들어 있다 |

등록 요청 8가지(값 없음, null, 빈 글자, 공백, 제어 문자, 전각 공백, 21자, 정상)를 약관 동의 전과 후로 보내, 고치기 전과 후의 상태 코드와 본문(ID 값 제외)이 같음을 확인했다.

## 보안 점검

스캔 생략 — security-scope: 해당 파일 없음

- 백엔드 빌드와 테스트 1402건, 프론트 린트·빌드와 테스트 590건, 부하 측정 검사가 모두 통과했다. 건너뛴 백엔드 테스트는 없다.
- 린트 경고 2건은 이번에 바꾸지 않은 `MyPointsPage.tsx`의 것이다.

전체 검증: {verify} 통과, 코드 지문 41bcc863b34f5a8da6467c3db5e32b58f6279996

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
