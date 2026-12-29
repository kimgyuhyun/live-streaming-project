# 이슈 #198 — 다시보기에서 방송 때의 채팅이 영상에 맞춰 흐른다
## Red 기록

### 리뷰 후 추가

방송 중 영상 행이 없으면 최근 100개 대신 101개가 남았다. 작업 예정 시각을 설정해 실제 저장 작업이 `NO_RECORDING`으로 끝나게 한 뒤 24시간 정리에서 0행 대신 1행이 남았다. 시나리오 38개와 테스트 38개 일치.

### 재검증 후 추가

세 시나리오는 기존 동작 확인이다. 패키지 전용 반환값 대신 소켓 응답을 검증했다. 소켓 ID를 넣고 로그인 호출을 모의 객체 설정 전에 마쳐 ReplayChatTest 25개가 통과했다.

### AC 검증 후 추가

관련 63개 중 최초 4건 실패. 수신용 소켓을 열린 상태로 준비하고 9,900개를 실제 채팅으로 넣었다. 다시 실행해 기존 구현 6건 통과. `firstReconcile`은 최초 대조와 다음 저장까지 최대 70초로 60초 제한을 넘었다. 시나리오와 테스트 33개 일치.


### 검증 후 추가

- [예외] `move` — should deliver to existing and new viewers during an archive outage and recover every sequence with the latest hundred
- [경계] `reconcile` — should process an existing broadcast within the first minute without another start notification
- [경계] `move` — should trim only above eight and forty MiB and warn once for one lost entry after normal cleanup while login and chat work
- [경계] `restrict` — should hide chat and donations through the cutoff after immediate release and show both one millisecond later
- [경계] `delete` — should skip a pending batch after deletion is marked and reject direct inserts after the video is gone
- [경계] `chat` — should advance to the end at one thousand tied messages and by one millisecond at one thousand and one
- [정상] `handleTextMessage` — should deliver two hundred Korean characters and replay the original nickname after a change
- 백엔드 종료 1. 방송 교체·종료 직후 스트림이 사라졌고 10,000개 대신 100개였다. 4,001바이트도 전송됐다. ReplayChatTest 16개는 저장·조회·회차 미구현, 저장 대기 지점 미도달 또는 음수 위치의 400 대신 401로 실패했다. 기존 테스트 26개 통과.
- 프런트 종료 1. 영상 조회 호출 0회, 두 제한 안내 부재로 6개 실패, 기존 25개 통과.
- check-scenarios.mjs 26개 일치, 누락 0.

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

세션 저장소의 제네릭 타입과 스트림 ID 생성, 패키지 전용 반환값 대신 저장 결과 확인으로 컴파일·주입을 바로잡았다. 한도 테스트와 경고 테스트의 위치를 대상 메서드 그룹 안으로 옮겼다.

## Green 기록

### 리뷰 후 추가

방송 번호를 조회에 포함해 영상 행이 없어도 최근 100개를 남겼다. `NO_RECORDING`도 만료 대상에 포함해 24시간 뒤 남은 채팅을 0행으로 만들었다. 영상 패키지 173개 통과, Green에서 테스트 변경 없음.

### AC 검증 후 추가

첫 대조를 기동 직후로 옮기고 이후 1분 간격을 유지했다. 방송 패키지와 ReplayChatTest 463개 통과. 시나리오와 테스트 33개 일치, Green에서 테스트 파일 변경 없음. C9의 제한 해제 직후 10초까지 가리는 규칙을 적용했다. 저장 장애는 저장 호출에서, 용량 경계는 Redis가 돌려주는 바이트 수를 바꿔 재현했다.

백엔드 관련 87개와 프런트 31개 통과. 종료 직전 새 글 보존과 탐색 시작 시 취소를 보완한 뒤 ReplayChatTest 16개와 프런트 31개를 재실행해 통과했다. 시나리오 26개와 테스트 26개 일치. 커버리지 명령은 설정에 없다.

### 준비 코드 수정

- VideoUploadServiceTest.java:498 회차 생성자에 채팅 작업을 추가했다. VideoIntegrationTest.java:775와 StudioVideoServiceTest.java:850에는 짧은 영상과 저장 한도 삭제 전후의 채팅 확인을 추가했다.
- ReplayChatTest.java:65,114,123,329,362 저장 시각에 UTC를 명시하고 중단을 실제 커밋 뒤에 발생시켰다. 실시간 전송 시험은 진행 중인 방송으로 준비했다. 제한 요청의 준비 확인은 기존 컨트롤러가 주는 200과 회원 번호를 확인한다. 최초 201 기대는 잘못된 값이었다.
- 1차 실패 9건. 녹화 시각에 9시간 차이, 제한 요청의 잘못된 상태 기대, 커밋 전 중단, 업로드에 방송 번호가 있는 경우를 확인했다. 2차는 종료 시각 뒤에 보낸 글을 저장할 수 없어 1건 실패했다. 진행 중인 방송으로 바꾼 뒤 통과했다.

### 동시성 재현

테스트용 Oracle의 별도 스키마에 보호 없는 임시 표를 만들어 두 스레드를 동시에 출발시키고, 두 번째 실행이 먼저 끝나는 순서는 래치로 맞췄다. 이후 실제 저장 회차를 Oracle과 Redis에서 시험했다. 앱 중단과 DB 장애는 커밋 직후 및 다음 저장 때 예외를 발생시켰다.

| 순서 | 방어 전 | 방어 후 |
| --- | --- | --- |
| 두 실행이 같은 1,200건 저장 | 2,400행, 중복 1,200건 | 1,200행, 중복 0, 마지막 100개 |
| 500건 커밋 직후 중단 후 재시작 | 1,700행, 중복 500건 | 1,200건과 장애 중 새 글 1건, 중복 0 |
| 삭제 뒤 늦은 저장 | 남은 행 1 | 0 |
| 제한 뒤 늦은 저장 | 글 1개 노출 | 0, 다른 채널과 이후 글은 보임 |

### 장치에 기대는 테스트

- markedForDeletion — ChatReplayMapper.xml의 삭제 상태 확인과 V41__replay_chat.sql의 외래 키를 각각 확인한다.
- lossAfterCleanup — ChatLogRound.java의 정상 삭제 건수 기록과 유실 계산의 차감을 각각 확인한다.
- cutoff — ChatReplayMapper.xml의 채팅·후원 숨김 기준을 각각 확인한다.

- competing, recover — V41__replay_chat.sql:9 기본 키와 ChatLogRound.java의 마지막 저장 번호 조회.
- deletion — ChatReplayMapper.xml:15 영상 잠금과 V41__replay_chat.sql:10 외래 키.
- hide — ChatRestrictionMapper.xml:4의 기준 시각 기록과 ChatReplayMapper.xml의 두 NOT EXISTS.
- snapshot, memory — ChatLogRound.java:50 이후 처리 범위와 삭제 개수 기록 스크립트.
- trimsStream — ChatService.java:60 MAXLEN 10000.

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/198
> PRD: `docs/result/prd/chat.md`
> 담당: 미지정 · 선행: #197, #193, #194
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR

C6·C7·C9와 채팅 다시보기 조회, VD1~3을 따른다. Redis 스트림(순서가 매겨진 기록)에서 마지막 번호를 먼저 읽고 저장한 다음에만 처리한 범위를 줄인다. 영상별 저장은 기본 키로 중복을 막고, 가리기는 조회 때 채널별 기준 시각을 적용해 늦게 옮긴 글도 뺀다. 영상 저장과 조회에 같은 영상 권한을 적용한다.

### 타입

- `ChatLogRound.move(): void` 10초마다 독립 실행. `chat:logs`의 채널:방송 단위로 500개씩 읽는다. `ChatReplayMapper`는 방송별 저장 대상, 마지막 번호, 구간별 글을 읽고 `ChatArchive.save(long videoId, List<StoredChat> messages): void`로 저장한다. `StoredChat(long sentMs, long seq, long memberId, String nickname, String text, boolean streamer)`. `ChatArchive.delete(long videoId): void`는 1,000개씩 지운다.
- `ChatRestrictionMapper.hide(long channelId, long memberId): void`는 제한 저장과 같은 트랜잭션에서 DB 시각 +10초로 갱신한다. 해제는 그대로다.
- `GET /api/videos/{id}/chat` → `ReplayChatService.chat(long videoId, Long viewerId, long fromMs, boolean withBefore): ReplayChatPage`. 기본값은 0·false. `ReplayChatPage(List<ReplayChatItem> items, long untilMs, boolean hasAny)`, `ReplayChatItem(String id, long atMs, String type, String nickname, String text, String badge, Long amount)`. CHAT·DONATION, badge·amount·text는 값이 없으면 null. 위치는 녹화 시작부터의 밀리초에서 설정값 3초를 뺀 값이다.
- `fetchReplayChat(videoId: number, fromMs: number, withBefore: boolean, signal: AbortSignal): Promise<ReplayChatPage>`. 응답은 위와 같은 필드와 타입이다. 이동하면 이전 요청을 취소한다.

### 에러 케이스

| 상황 | 코드 | HTTP |
| --- | --- | --- |
| 음수 위치 | INVALID_INPUT | 400 |
| 볼 수 없는 영상 | VIDEO_NOT_FOUND | 404 |
| 본문 4,000바이트 초과 | INVALID_MESSAGE | WebSocket 오류 |
| 조회 실패 | 채팅을 불러오지 못했습니다 · 다시 시도 | 화면 |

### 컴포넌트 Props

`ReplayChat({videoId, player}: {videoId: number, player: HTMLVideoElement})`는 재생 위치를 구독한다. 영상별로 다시 시작한다.

### 이 이슈에서 만들지 않는 것

다시보기에서 쓰기·후원·제한, 검색, 부하 측정.

## 범위 확인

- V41에 chat_message(영상·시각·순번 기본 키, 영상 외래 키)와 chat_hidden(채널·회원 기본 키, 기존 제한 이관)을 추가한다. C7의 9만 행 크기와 실행 계획 비교로 저장 방식을 고른다.
- 기존 방송 열기·닫기, ChatService, ChatWebSocketHandler, ChatRestrictionService·Mapper·XML, ReplayProcessor, VideoCleanup, SecurityConfig, application.yml, VideoPage와 스타일, 두 제한 화면과 관련 테스트를 수정한다. 신규 조회·저장 코드는 video 패키지에 둔다.
- chat:logs, chat:logs:lock, chat:log:stats:{방송ID}, 기존 chat:log:{방송ID} 한도 변경과 조회 API가 이슈 범위에 맞는다.

## 테스트 시나리오

### 정상

- [x] [정상] `chat` — should combine chats and donations in sent order with chat first at ties and original names when a guest opens a replay
- [x] [정상] `chat` — should return only donations for old replays and no chat for uploads or missing recording times
- [x] [정상] `VideoPage` — should show chat and donations at playback time and freeze them while paused
- [x] [정상] `RestrictMemberModal` — should warn about irreversible replay hiding before restricting a viewer
- [x] [정상] `StudioRestrictionsPage` — should warn about irreversible replay hiding before restricting a viewer in studio

### 경계

- [x] [경계] `chat` — should clamp early messages to zero and exclude both outside edges when playback starts and ends
- [x] [경계] `chat` — should return all 2500 items once with a full tied boundary on the next page when following untilMs
- [x] [경계] `chat` — should advance one millisecond when over a thousand items share one position
- [x] [경계] `chat` — should prepend the last fifty mixed items before the cursor when seeking and omit them on continuation
- [x] [경계] `restrict` — should hide prior chats and donations across replays even after release including a pending batch but preserve later and other channel items
- [x] [경계] `move` — should store each of 1200 messages once and retain the latest hundred when two workers overlap after lock expiry
- [x] [경계] `move` — should keep recent chat without saving unrecorded messages and stop at the ten second grace boundary
- [x] [경계] `move` — should clear closed streams only after processing all messages and keep a replacement live
- [x] [경계] `move` — should avoid orphan rows when deletion overtakes a pending batch and when a failed replay expires
- [x] [경계] `delete` — should remove chat in batches for owner deletion quota eviction and short replays but keep the full minute
- [x] [경계] `move` — should discard the oldest entries and log only counts and broadcast ids when one stream exceeds eight MiB or all exceed forty MiB
- [x] [경계] `move` — should recover pending entries when one stream fails and preserve newer messages written during a round
- [x] [경계] `send` — should retain the newest ten thousand records when the ten thousandth and next messages arrive
- [x] [경계] `openChat` — should register existing broadcasts and preserve the previous stream when a replacement opens before the old close
- [x] [경계] `closeChat` — should retain the stream for processing and serve no history when a broadcast ends and restarts
- [x] [경계] `handleTextMessage` — should accept four thousand bytes and two hundred Korean characters but reject one extra byte without publishing
- [x] [경계] `VideoPage` — should replace history on forward and backward seeks and ignore stale responses
- [x] [경계] `VideoPage` — should show an empty state for empty replays and omit chat for uploads

### 예외

- [x] [예외] `chat` — should reject negative positions and hide private processing and missing videos from outsiders while allowing the owner
- [x] [예외] `move` — should resume after a committed batch and a database outage without duplicating messages or stopping delivery
- [x] [예외] `VideoPage` — should keep visible chat on failure and retry from the current position with history

### 검증 후 추가

- [x] [예외] `move` — should deliver to existing and new viewers during an archive outage and recover every sequence with the latest hundred
- [x] [경계] `reconcile` — should process an existing broadcast within the first minute without another start notification
- [x] [경계] `move` — should trim only above eight and forty MiB and warn once for one lost entry after normal cleanup while login and chat work
- [x] [경계] `restrict` — should hide chat and donations through the cutoff after immediate release and show both one millisecond later
- [x] [경계] `delete` — should skip a pending batch after deletion is marked and reject direct inserts after the video is gone
- [x] [경계] `chat` — should advance to the end at one thousand tied messages and by one millisecond at one thousand and one
- [x] [정상] `handleTextMessage` — should deliver two hundred Korean characters and replay the original nickname after a change
- [x] [예외] `send` — should keep cached chat flowing and reject unverified first senders until the database recovers
- [x] [예외] `login` — should retain the active session but require a database check for a new login during overflow
- [x] [경계] `sweep` — should preserve failed replay chat at 86399 seconds and remove it at 86400 seconds

### 리뷰 후 추가

- [x] [경계] `move` — should keep only the newest hundred entries without archiving when a live broadcast has no video row and receives 101 chats before the round
- [x] [예외] `sweep` — should remove archived chat when a recording has no source files, the worker marks it NO_RECORDING and the cleanup round runs after 24 hours

## 기존 구현으로 이미 동작하는 시나리오

- [예외] `send` — should keep cached chat flowing and reject unverified first senders until the database recovers
- [예외] `login` — should retain the active session but require a database check for a new login during overflow
- [경계] `sweep` — should preserve failed replay chat at 86399 seconds and remove it at 86400 seconds

- [예외] `move` — should deliver to existing and new viewers during an archive outage and recover every sequence with the latest hundred
- [경계] `move` — should trim only above eight and forty MiB and warn once for one lost entry after normal cleanup while login and chat work
- [경계] `restrict` — should hide chat and donations through the cutoff after immediate release and show both one millisecond later
- [경계] `delete` — should skip a pending batch after deletion is marked and reject direct inserts after the video is gone
- [경계] `chat` — should advance to the end at one thousand tied messages and by one millisecond at one thousand and one
- [정상] `handleTextMessage` — should deliver two hundred Korean characters and replay the original nickname after a change

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| ChatWebSocketIntegrationTest.java:533 | 100개 | 10,000개 | 저장 전 한도 변경 |
| BroadcastIntegrationTest.java:297,316 | 교체·종료 시 즉시 삭제 | 다음 회차까지 보존, 새 방송에는 이전 글 없음 | 저장 후 삭제 |

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| VideoPage.test.tsx:41 | 채팅 조회의 빈 응답 준비 |
| VideoIntegrationTest.java:774, StudioVideoServiceTest.java:598,847 | 삭제 전 채팅을 넣고 삭제 여부 확인 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 영상 동기화·일시정지·탐색·늦은 응답 | 테스트 + 수동 확인 | [정상] `chat` — should combine chats and donations in sent order with chat first at ties and original names when a guest opens a replay<br>[경계] `chat` — should clamp early messages to zero and exclude both outside edges when playback starts and ends<br>[경계] `chat` — should prepend the last fifty mixed items before the cursor when seeking and omit them on continuation<br>[정상] `VideoPage` — should show chat and donations at playback time and freeze them while paused<br>[경계] `VideoPage` — should replace history on forward and backward seeks and ignore stale responses<br>실제 송출 시계와 3초 오차는 수동 확인 절 |
| 두 대·중단·DB 복구·전달·최근 100개 | 테스트 | [경계] `move` — should store each of 1200 messages once and retain the latest hundred when two workers overlap after lock expiry<br>[예외] `move` — should resume after a committed batch and a database outage without duplicating messages or stopping delivery<br>[경계] `move` — should recover pending entries when one stream fails and preserve newer messages written during a round (1,200은 예시값) |
| 비녹화·10초·종료·기존 방송 | 테스트 | [경계] `move` — should keep recent chat without saving unrecorded messages and stop at the ten second grace boundary<br>[경계] `move` — should clear closed streams only after processing all messages and keep a replacement live<br>[경계] `openChat` — should register existing broadcasts and preserve the previous stream when a replacement opens before the old close<br>[경계] `closeChat` — should retain the stream for processing and serve no history when a broadcast ends and restarts |
| 개수·용량·경고·로그인 | 테스트 | [경계] `move` — should discard the oldest entries and log only counts and broadcast ids when one stream exceeds eight MiB or all exceed forty MiB<br>[경계] `send` — should retain the newest ten thousand records when the ten thousandth and next messages arrive (로그인 세션 보존 확인) |
| 가리기·해제·다른 채널·경고 | 테스트 | [경계] `restrict` — should hide prior chats and donations across replays even after release including a pending batch but preserve later and other channel items<br>[정상] `RestrictMemberModal` — should warn about irreversible replay hiding before restricting a viewer<br>[정상] `StudioRestrictionsPage` — should warn about irreversible replay hiding before restricting a viewer in studio |
| 삭제·한도·1분·24시간·경합 | 테스트 | [경계] `move` — should avoid orphan rows when deletion overtakes a pending batch and when a failed replay expires<br>[경계] `delete` — should remove chat in batches for owner deletion quota eviction and short replays but keep the full minute |
| 비공개·저장 중·없는 영상·회원 번호 | 테스트 | [정상] `chat` — should combine chats and donations in sent order with chat first at ties and original names when a guest opens a replay<br>[예외] `chat` — should reject negative positions and hide private processing and missing videos from outsiders while allowing the owner |
| 2,500개·동점·음수 | 테스트 | [경계] `chat` — should return all 2500 items once with a full tied boundary on the next page when following untilMs<br>[경계] `chat` — should advance one millisecond when over a thousand items share one position<br>[예외] `chat` — should reject negative positions and hide private processing and missing videos from outsiders while allowing the owner |
| 빈 영상·이전 영상·업로드·끝 이후·재시도 | 테스트 | [경계] `chat` — should clamp early messages to zero and exclude both outside edges when playback starts and ends<br>[정상] `chat` — should return only donations for old replays and no chat for uploads or missing recording times<br>[예외] `VideoPage` — should keep visible chat on failure and retry from the current position with history<br>[경계] `VideoPage` — should show an empty state for empty replays and omit chat for uploads |
| 4,000바이트·한글·닉네임 | 테스트 | [정상] `chat` — should combine chats and donations in sent order with chat first at ties and original names when a guest opens a replay<br>[경계] `handleTextMessage` — should accept four thousand bytes and two hundred Korean characters but reject one extra byte without publishing |

**커버리지:** AC 10개 / 시나리오 26개 / 미커버 0개 / 테스트 아닌 확인 1개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 처리 중 들어온 글을 함께 지움 | 시나리오 | [경계] `move` — should recover pending entries when one stream fails and preserve newer messages written during a round |
| 같은 위치에서 무한 조회 | 시나리오 | [경계] `chat` — should advance one millisecond when over a thousand items share one position |
| 녹화 시작 시각 누락 | 시나리오 | [정상] `chat` — should return only donations for old replays and no chat for uploads or missing recording times |

## 수동 확인

별도 로컬 전체 스택(api-1·api-2, Oracle, Redis, MediaMTX, 영상 저장소, nginx)에서 FFmpeg로 초 단위 시계를 넣은 80초 영상을 송출했다. 공개 다시보기 77초를 새 Chrome 프로필에서 비로그인으로 재생했다. 송출 시작부터 전송까지의 경과 시간에서 3초를 뺀 값과 각 항목이 처음 보인 화면의 시계를 비교했다.

| 항목 | 전송 | 목표 | 화면 | 차이 |
| --- | --- | --- | --- | --- |
| 채팅 | 10.119초 | 7.119초 | 8.367초 | 1.248초 |
| 100P 후원 | 17.628초 | 14.628초 | 16.133초 | 1.505초 |

6.198초에 1초간 일시정지하자 재생 위치와 채팅이 유지됐다. 21초로 옮기면 두 항목, 3초로 돌아가면 빈 목록, 12초로 옮기면 채팅만 보였다. 50개와 늦은 응답은 자동 테스트에서 확인한다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 시계가 보이는 방송에서 채팅과 후원을 보내고 비로그인으로 재생하면 송신 시점보다 3초 앞선 화면과 3초 이내로 동기화되고 정지·탐색·늦은 응답을 처리한다

✅ 충족

- 테스트: `mixed`, `edges`, `before` (ReplayChatTest.java:183,203,250), `should show chat and donations at playback time and freeze them while paused`, `should replace history on forward and backward seeks and ignore stale responses` (VideoPage.test.tsx:74,89).
- 구현: ReplayChatService.java:28–38, ChatReplayMapper.xml:29–36,61–63, application.yml:57, ReplayChat.tsx:29–95.
- 근거: 5초에 쓴 채팅·후원은 2초에 채팅부터 나온다. 탐색 직전 50개에 후원을 포함하고 다음 조회에는 붙이지 않는다. 정지 중 후원이 안 보이고 재생하면 나타난다. 앞뒤 이동 후 늦게 도착한 첫 응답은 버린다.
- 수동 확인 ✅ 시나리오 171행의 전체 스택 송출과 비로그인 재생 기록에서 채팅 1.248초, 후원 1.505초 차이로 각각 3초 이내다. 정지와 세 번의 이동 결과도 있다. 기록으로 판정했다.

### AC 2 — 1,200개를 두 앱이 옮기거나 중단·DB 복구를 겪어도 한 번씩 저장하고 최근 100개와 실시간 전달을 유지한다

⚠️ 부분 충족

- 테스트: `competing`, `recover`, `snapshot` (ReplayChatTest.java:348,361,492).
- 구현: ChatLogRound.java:76–92,115–145, ChatArchive.java:18–32, V41__replay_chat.sql:9, ChatService.java:60–68,220–227.
- 근거: 두 번째 회차를 먼저 마치고 1,200개 순번 전체와 Redis 100개 및 첫 글을 대조한다. 커밋 뒤 중단과 다음 저장 실패를 모의하고 복구 뒤 1,201행과 새 한글 글을 확인한다. 기본 키를 빼면 1,800행, 마지막 번호 조회를 빼면 500행으로 실패한다. 처리 끝 번호를 무시하면 1,201행, 정리 범위를 풀면 100개로 `snapshot`이 실패한다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 366–381행에서 저장 호출에만 오류를 넣고 수신자가 받은 글을 확인하지 않는다. 실제 DB 장애 때 캐시가 비어 있으면 ChatService.java:220–227에서 DB를 읽는다. 새 접속자의 전달과 복구 후 순번 전체를 확인해야 한다.

### AC 3 — 비녹화·녹화 중단 뒤 채팅은 저장하지 않고 최근 글을 유지하며, 종료 후 정리하고 기존 방송은 1분 안에 회차에 넣는다

⚠️ 부분 충족

- 테스트: `recordingWindow`, `completed` (ReplayChatTest.java:385,404), `replacesStream`, `closesStream`, `restoresMissingLiveChatKeyDuringReconcile` (BroadcastIntegrationTest.java:297,318,768).
- 구현: ChatLogRound.java:51–63,115–138, BroadcastService.java:30–46,252–259, BroadcastReconciler.java:27–30, VideoScheduler.java:45–47.
- 근거: 비녹화 101개에서 100개가 남고 DB는 비어 있다. 녹화 중단 뒤 9,999·10,000·10,001ms 중 앞 두 글만 저장한다. 종료 후 1,200행과 스트림 삭제 및 교체 방송 보존을 확인한다.
- `rg -n "reconcile|saveChat|initialDelay|@Scheduled" backend/src/main/java/com/livestream/video/VideoScheduler.java backend/src/main/java/com/livestream/broadcast/BroadcastReconciler.java` 결과 최초 대조는 1분 뒤이고 채팅 회차는 별도 10초 간격이다. 첫 대조가 끝나기 전에 회차가 돌면 1분을 넘길 수 있다. 기존 방송 테스트는 방송 시작 알림을 다시 보내거나 직접 대조해 키만 확인한다. 시작 직후 등록과 첫 회차 진입 시각을 함께 검증해야 한다.

### AC 4 — DB 장애 중 10,000개·8MiB·합계 40MiB 초과 시 오래된 글부터 버리고 개인정보 없이 건수를 경고하며 채팅과 로그인을 유지한다

⚠️ 부분 충족

- 테스트: `memory` (ReplayChatTest.java:449), `trimsStream` (ChatWebSocketIntegrationTest.java:533).
- 구현: ChatService.java:60, ChatLogRound.java:22–63,80–108.
- 근거: 10,000번째와 10,001번째에서 첫·끝 글을 대조한다. MAXLEN을 빼면 10,001개로 실패했다. 7개 스트림을 채워 절반 이하로 줄고 경고에 방송 번호와 1,250이 있으며 닉네임·본문이 빠지는지 확인한다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 451–480행은 기존 세션 조회와 새 글 저장만 확인한다. 정확한 용량 경계, 합계 상한, 실제 로그인, 건수 초과 뒤 경고, 정상 정리와 유실이 섞인 경우가 빠졌다. 정상 삭제 건수 기록과 유실 계산의 차감을 각각 제거해도 `memory`가 통과했다. 정상 정리 뒤 유실만 세는 검증을 추가해야 한다.

### AC 5 — 제한 전 채팅·후원을 모든 다시보기에서 가리고 해제 후에도 유지하며 이후 글과 다른 채널 글은 보이고 두 화면에 경고한다

⚠️ 부분 충족

- 테스트: `hide` (ReplayChatTest.java:298), `should warn about irreversible replay hiding before restricting a viewer` (RestrictMemberModal.test.tsx:28), `should warn about irreversible replay hiding before restricting a viewer in studio` (StudioRestrictionsPage.test.tsx:78).
- 구현: ChatRestrictionService.java:63–75,86–93, ChatRestrictionMapper.xml:4–12, ChatReplayMapper.xml:37–42,54–58, RestrictMemberModal.tsx:37, StudioRestrictionsPage.tsx:164.
- 근거: 제한과 해제 뒤 Redis에 있던 글을 저장해도 두 영상의 이전 글과 후원은 사라지고 다른 채널 글은 남는다. 기준 시각을 과거로 돌리거나 채팅·후원 제외 조건을 각각 무력화하면 `hide`가 실패했다. 두 안내 문구도 일치한다.
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/chat/ChatRestrictionMapper.xml` 7행은 DB 시각에 10초를 더한다. `ReplayChatTest.java` 317–320행은 20초 뒤 글만 검사한다. 즉시 해제 뒤 10초 안에 쓴 글도 가려진다. PRD C9에 명시된 예외와 이슈의 해제 후 노출 조건을 맞추고 기준 시각 양쪽을 확인해야 한다.

### AC 6 — 직접 삭제·한도·짧은 영상·실패 후 24시간 및 저장 경합에서 채팅 행이 남지 않는다

⚠️ 부분 충족

- 테스트: `deletion`, `delete` (ReplayChatTest.java:416,437), `fit` (StudioVideoServiceTest.java:847), 59초·60초 경계 (VideoIntegrationTest.java:775).
- 구현: ChatArchive.java:18–38, ChatReplayMapper.xml:15–19, V41__replay_chat.sql:10, VideoCleanup.java:37–42,79–84, ReplayProcessor.java:98–101, VideoMapper.xml:239–243.
- 근거: 1,200행 직접 삭제, 한도 1바이트 초과의 가장 오래된 영상, 59초 삭제와 60초 보존, 실패 후 정확히 24시간에 0행을 확인한다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 420–427행은 영상 삭제 완료 뒤 저장을 재개하고 다음 회차 뒤에만 확인한다. 잠금 조회를 무조건 성공시키거나 외래 키를 빼도 각각 통과했다. 잠금 없이 저장하면 외래 키가 막고, 외래 키 없이 저장하면 영상 조회가 막는다. 영상 행이 살아 있는 삭제 중간과 이미 지운 뒤의 삽입을 각각 검증해야 한다.

### AC 7 — 비공개·저장 중·없는 영상은 외부인에게 404이고 주인은 비공개 글을 보며 회원 번호는 제외한다

✅ 충족

- 테스트: `visibility`, `mixed` (ReplayChatTest.java:263,183).
- 구현: SecurityConfig.java:67, ReplayChatController.java:20–25, ReplayChatService.java:22, ChatReplayMapper.xml:21–24, ReplayChatItem.java:3.
- 근거: 주인에게 비공개 글이 나오고 외부인에게 READY 비공개와 PROCESSING이 모두 404 `VIDEO_NOT_FOUND`다. 없는 영상도 같은 응답이고 비로그인 혼합 목록의 모든 항목에 회원 번호가 없다.

### AC 8 — 60초 안의 2,500개는 중복·누락 없이 이어지고 같은 시각 1,000개 초과에도 전진하며 음수는 400이다

⚠️ 부분 충족

- 테스트: `pages`, `tied`, `visibility` (ReplayChatTest.java:220,239,263).
- 구현: ReplayChatService.java:21,29–50, ChatReplayMapper.xml:36,61–63.
- 근거: 999개 뒤 동점 묶음을 다음 페이지로 넘겨 2,500개 순서를 모두 대조한다. 같은 위치 1,200개에서는 PRD에 따라 1,000개를 보내고 2,001ms로 전진한다. -1은 400이고 0은 조회된다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 220–246행에는 같은 위치에서 분기가 갈리는 1,000개와 1,001개가 없다. 정확히 1,000개일 때는 60초 끝까지 진행하고 하나 더 있을 때만 1ms 전진하는지 확인해야 한다.

### AC 9 — 빈 영상·이전 영상·업로드·영상 뒤 후원을 구분하고 실패 시 기존 글을 유지해 현재 위치에서 재시도한다

✅ 충족

- 테스트: `oldReplay`, `edges` (ReplayChatTest.java:282,203), `should show an empty state for empty replays and omit chat for uploads`, `should keep visible chat on failure and retry from the current position with history` (VideoPage.test.tsx:121,106).
- 구현: ReplayChatService.java:25–32,52–54, ChatReplayMapper.xml:22,52–53, VideoPage.tsx:137–143, ReplayChat.tsx:42–62,111–130.
- 근거: 과거 영상은 후원만 반환하고 종료 위치에 해당하는 후원만 남기면 `hasAny=false`다. 빈 문구와 업로드 조회 생략, 실패 후 첫 글 보존, 50초부터 앞의 글을 포함해 재시도하고 중복 없이 표시하는 것을 확인한다.

### AC 10 — 4,000바이트 초과는 안내하고 거절하며 한글 200자를 전달·저장하고 닉네임을 바꿔도 당시 이름을 표시한다

⚠️ 부분 충족

- 테스트: `limitsBodyBytes` (ChatWebSocketHandlerTest.java:168), `recover`, `mixed` (ReplayChatTest.java:361,183).
- 구현: ChatWebSocketHandler.java:139–150, ChatService.java:49–52,151–156, ChatLogRound.java:138–140, ChatArchive.java:29–30, ChatReplayMapper.xml:32–34.
- 근거: 4,000바이트와 한글 200자는 전송 호출을 확인하고 4,001바이트는 호출 없이 지정 문구를 확인한다. 한글 200자 DB 저장과 당시 이름 반환도 확인했다.
- `rg -n "nickname|닉네임|chat_message" backend/src/test/java/com/livestream/video/ReplayChatTest.java` 결과 이름을 직접 심어 조회한다. 실제 이름 변경 후 다시보기와 한글 200자 수신을 함께 확인할 필요가 있다. ChatWebSocketIntegrationTest.java:1078의 수신 사례는 영문 200자다.

### 요약

AC 10개 중 — ✅ 3 / ⚠️ 7 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [예외] `move` — 저장 DB가 멈춘 동안 기존 접속자와 새 접속자가 받은 글을 대조하고 복구 후 순번 전체와 최근 100개를 확인한다.
- [ ] [경계] `reconcile` — 등록 목록이 비어 있는 진행 중 방송에서 시작 알림 없이 앱 기동 후 60초 안에 첫 채팅 회차가 처리하는지 확인한다.
- [ ] [경계] `move` — 각각 8MiB와 40MiB 이하 및 1바이트 초과를 대조하고 정상 정리 뒤 10,001번째 글로 유실 경고가 1건만 나오는지 확인한다. 새 로그인과 채팅 수신도 확인한다.
- [ ] [경계] `restrict` — 즉시 해제 뒤 기준 시각과 그 다음 1ms의 채팅·후원을 조회해 확정된 노출 조건을 확인한다.
- [ ] [경계] `delete` — 삭제 표시 뒤 영상 행 제거 전 저장을 재개하고, 별도로 삭제 완료 뒤 직접 삽입하여 외래 키 거절을 확인한다.
- [ ] [경계] `chat` — 같은 위치 1,000개와 1,001개를 조회해 각각 60초 끝과 해당 위치 다음 1ms로 이어지는지 확인한다.
- [ ] [정상] `handleTextMessage` — 한글 200자를 다른 접속자가 받은 뒤 회원 이름을 변경하고 회차를 돌려 다시보기에서 전송 당시 이름과 전체 글을 확인한다.

### 가짜 테스트 목록

해당 없음. `recover`, `memory`, `deletion`의 약한 단언은 각 AC 판정에 반영했다.

### 실행한 명령 목록

- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
- `rg -n "^##" docs/result/scenarios/issue-198.md` → 절 위치.
- `rg -n "②|^## 6" C:\tdd-harness\skills\test-scenarios\SKILL.md` → 경계 원칙 ②.
- `Get-Command bash` → Windows bash 위치.
- `git status --short --branch` → 이슈 브랜치와 시나리오 변경.
- `git diff --name-only main` → main 대비 변경 파일.
- `Get-Date -Format yyyy-MM-dd` → 2026-12-29.
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md` → AC 대조 10개와 수동 기록.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` → 16개 본문.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ChatLogRound.java` → 회차 범위와 유실 계산.
- `Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V41__replay_chat.sql` → 기본 키와 외래 키.
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/ChatReplayMapper.xml` → 잠금과 조회 조건.
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/chat/ChatRestrictionMapper.xml` → 기준 시각.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ChatArchive.java` → 저장·삭제.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ReplayChatService.java` → 구간 분기.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java` → 상한과 전달.
- `rg -n "chat|회차|REPLAY" backend/src/main/java/com/livestream/{broadcast,video} -g "BroadcastService.java" -g "VideoScheduler.java" -g "VideoCleanup.java" -g "ReplayProcessor.java"` → PowerShell 중괄호 구문 오류.
- `rg -n "mutation|mutate|변이" C:/tdd-harness/scripts` → 변이 규칙.
- `rg -n "trimsStream|4000|4_000|4001|too long|byte|ten thousand|200 Korean|한글" backend/src/test/java/com/livestream/chat` → 바이트와 개수 테스트.
- `rg -n "reuse|Oracle|reuse|docker" backend/src/test/java/com/livestream/TestcontainersConfiguration.java` → 테스트 컨테이너 재사용.
- `Get-Item backend/gradlew.bat,backend/gradle/wrapper/gradle-wrapper.jar,~/.jdks/liberica-21.0.7/bin/java.exe` → Gradle과 JDK 21.
- `docker compose ps --services` → Docker 접근 거절.
- `Get-Command git,java,gradle,python,sh -ErrorAction SilentlyContinue | Select-Object Name,Source` → Git 실행 경로.
- `rg -n "chat|회차|REPLAY" backend/src/main/java/com/livestream -g "BroadcastService.java" -g "VideoScheduler.java" -g "VideoCleanup.java" -g "ReplayProcessor.java"` → 회차 및 등록 위치.
- `rg -n "ReplayChat|재생|채팅|후원|seek|stale|retry" frontend/src/pages/VideoPage.test.tsx` → 영상 테스트 위치.
- `rg -n "MAX|4000|4_000|길|200|INVALID_MESSAGE" backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java` → 본문 조건.
- `Get-Content -Encoding UTF8 backend/build.gradle.kts` → Gradle 설정.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java | Select-Object -Skip 529 -First 31` → 10,000개 단언.
- `Get-Item "C:/Program Files/Git/bin/bash.exe"` → Git Bash 경로.
- `rg -n "chat|기존 방송|시각|10초|1000" docs/result/prd/chat.md | Select-Object -Last 20` → PRD 조회 규칙.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketHandlerTest.java | Select-Object -Skip 166 -First 23` → 4,000바이트 단언.
- `$env:JAVA_HOME = "$HOME/.jdks/liberica-21.0.7" / Set-Location backend / .\gradlew.bat test --tests "ReplayChatTest*" --tests "BroadcastIntegrationTest*" --tests "VideoIntegrationTest*" --tests "StudioVideoServiceTest*" --tests "ChatWebSocketHandlerTest*" --tests "ChatWebSocketIntegrationTest*" --console=plain` → 백엔드 종료 0, 종료 중 Redis 예외 로그.
- `rg -n "chat|[Cc]hat|move" backend/src/main/java/com/livestream/video/VideoScheduler.java` → 채팅 회차.
- `rg -n "지난 다시보기|should warn" frontend/src/components/RestrictMemberModal* frontend/src/pages/StudioRestrictionsPage*` → 와일드카드 경로 오류.
- `rg -n "ReplayChat|player|kind|videoRef" frontend/src/pages/VideoPage.tsx` → 재생 화면 연결.
- `rg -n "chat:logs|openChat|closeChat|chat:log:|chat:live:" backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java` → 방송 테스트.
- `rg -n "archive|Archive|delete\(|deleteBatch|deleteVideo|deleteReplay|24|86400|60" backend/src/main/java/com/livestream/video/-g VideoWorker.java -g VideoCleanup.java -g ReplayProcessor.java` → 경로 오류.
- `rg -n "chat|ReplayChat" backend/src/main/java/com/livestream/video/ReplayChatController.java backend/src/main/java/com/livestream/common/security/SecurityConfig.java` → 공개 GET.
- `rg -n "hide\(|restrict\(|release\(" backend/src/main/java/com/livestream/chat/ChatRestrictionService.java` → 제한 호출.
- `rg -n "chat-delay|chat-log|chat-logs|video" backend/src/main/resources/application.yml` → 3,000ms.
- `Get-Content -Encoding UTF8 frontend/src/pages/ReplayChat.tsx` → 정지·탐색·재시도.
- `rg -n "trimsStream|competing|recover|deletion|hide|memory|snapshot" backend/build/test-results/test -g "TEST-*.xml" -m 1 | Select-Object -First 10` → 테스트 결과 위치.
- `rg -n "chat_message|60|59|quota" backend/src/test/java/com/livestream/video -g VideoIntegrationTest.java -g StudioVideoServiceTest.java | Select-Object -Last 20` → 한도 관련 단언.
- `Get-Content -Encoding UTF8 frontend/src/pages/VideoPage.test.tsx | Select-Object -Skip 54 -First 80` → 영상 테스트 본문.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ReplayChatItem.java` → 응답 필드.
- `rg -n "지난 다시보기|should warn" frontend/src -g "RestrictMemberModal*" -g "StudioRestrictionsPage*"` → 두 경고와 단언.
- `rg -n "archive|Archive|delete\(|deleteBatch|deleteVideo|deleteReplay|24|86400|60" backend/src/main/java/com/livestream/video -g VideoWorker.java -g VideoCleanup.java -g ReplayProcessor.java` → 삭제 경로.
- `rg -n "Scheduled|saveChat" backend/src/main/java/com/livestream/video/VideoScheduler.java` → 회차 주기.
- `rg -n "chat_message|59 seconds|60 seconds|full minute|one minute|short" backend/src/test/java/com/livestream/video/VideoIntegrationTest.java` → 59초·60초.
- `git ls-files backend/gradle* backend/*.kts infra/nginx/nginx.conf` → 빌드 입력.
- `rg -n "chat:logs|openChat|restoreChat" backend/src/main/java` → 등록 경로.
- `rg -n "TEST-|testsuite" backend/build/test-results/test -g "TEST-*.xml" -m 1 --no-filename | Measure-Object` → 47개 결과 파일.
- `rg -n "chat:logs|OPEN_CHAT|openChat|closeChat|CHAT_LIVE|recover|schedule" backend/src/main/java/com/livestream/broadcast/BroadcastService.java` → 기존 방송 대조.
- `rg -n "chat|기록|10초|8MB|40MB" docs/result/prd/chat.md | Select-Object -Skip 40 -First 15` → PRD 검색.
- `rg -n "refresh|sync|reconcile|scheduled|Schedule|cleanup" backend/src/main/java/com/livestream/broadcast` → 첫 대조 1분.
- `rg -n "expire|24|86400|failed" backend/src/main/resources/mapper/video/VideoMapper.xml` → 만료 쿼리.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastService.java | Select-Object -Skip 248 -First 53` → 기존 방송 등록.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCleanup.java | Select-Object -Skip 65 -First 27` → 실패 영상 정리.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatRestrictionService.java | Select-Object -Skip 46 -First 51` → 제한 해제 경로.
- `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Skip 175 -First 44` → C6·C7.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java | Select-Object -Skip 291 -First 44` → 방송 교체와 종료 단언.
- `Get-ChildItem backend/build/test-results/test/TEST-*.xml | ForEach-Object { ([xml](Get-Content -Raw -Encoding UTF8 $_.FullName)).testsuite.tests } | Measure-Object -Sum` → 190개.
- `Set-Location frontend / npx vitest run VideoPage.test.tsx RestrictMemberModal.test.tsx StudioRestrictionsPage.test.tsx` → 프런트 31개 통과.
- `git ls-files backend/src backend/gradle backend/gradle.lockfile backend/gradlew.bat backend/settings.gradle.kts backend/build.gradle.kts infra/nginx/nginx.conf`와 `[IO.File]::Copy` → 임시 빌드 복사본 소스 526개.
- 임시 복사본에서 `Get-Content -Encoding UTF8`, `[IO.File]::WriteAllLines`, `.\gradlew.bat test --console=plain --tests <선택한 메서드>`, `Get-ChildItem build/test-results/test/TEST-*.xml`, `[IO.File]::Copy`로 각 묶음 실행 후 복원했다. 기본 키·기준 시각·유실 차감·MAXLEN 묶음은 인덱스 구성 테이블의 기본 키 제거로 Flyway 초기화 실패. 마지막 번호·채팅 제외 묶음은 두 테스트 모두 실패. 영상 잠금·후원 제외와 외래 키·처리 범위 묶음은 각각 삭제만 통과. 정리 범위 단독은 실패, 정상 삭제 건수 기록 단독은 통과.
- `rg -n "chat|기준|시간" docs/result/scenarios/issue-198.md -m 1` → 시나리오 제목 확인.
- `git diff --stat -- backend/src/main frontend/src` → 작업 트리 운영 코드 차이 없음.
- `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Skip 169 -First 6` → C6 회차.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastService.java | Select-Object -Skip 27 -First 23` → 등록 스크립트.
- `rg -n "class RecentChat|class .*Chat|@Nested|@DisplayName" backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java | Select-Object -Last 26` → 중첩 테스트 이름.
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/VideoMapper.xml | Select-Object -Skip 236 -First 14` → 만료 조건.
- 같은 명령으로 단독 재검사했다. 기본 키와 인덱스 구성 옵션을 함께 제거하면 1,800행으로 실패했다. 기준 시각, MAXLEN, 처리 범위, 후원 제외는 각각 해당 테스트가 실패했다. MAXLEN은 `--tests "*ChatWebSocketIntegrationTest*RecentChat*"`로 실행해 12개 중 대상만 실패했다. 유실 차감, 영상 잠금, 외래 키는 각각 통과했다.
- `rg -n "reconcile\(|reconciler|restore|live key|repair|marker" backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java` → 기존 방송 테스트.
- `git diff --exit-code -- backend/src/main frontend/src` → 운영 코드 차이 없음.
- `rg -n "nickname|닉네임|chat_message" backend/src/test/java/com/livestream/video/ReplayChatTest.java` → 닉네임 단언.
- `rg -n "replay|채팅|chat" frontend/src/api/replayChat.ts` → 요청 경로.
- `rg -n "1,000|1000|초과|초" docs/result/prd/chat.md | Select-Object -Skip 31 -First 6` → PRD 검색.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java | Select-Object -Skip 838 -First 33` → 한도 1바이트 경계.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoScheduler.java | Select-Object -Skip 40 -First 48` → 채팅 회차 간격.
- `rg -n "should|rejects.toThrow\(\)|await|assert" frontend/src/pages/VideoPage.test.tsx | Select-Object -First 10` → 비동기 단언.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java | Select-Object -Skip 1075 -First 17` → 영문 200자 수신.
- `rg -n "reconcile|saveChat|initialDelay|@Scheduled" backend/src/main/java/com/livestream/video/VideoScheduler.java backend/src/main/java/com/livestream/broadcast/BroadcastReconciler.java` → 최초 대조와 회차 간격.
- `rg -n "replay|nickname" frontend/src/components/ChatAuthor.tsx` → 닉네임 표시.
- `rg -n "chat|broadcast" backend/src/main/java/com/livestream/broadcast/BroadcastReconciler.java` → 대조 호출.
- `git status --short --branch` → 시나리오만 변경.
- `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Skip 263 -First 10` → 조회 한도.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ChatReplayMapper.java` → 커서 타입.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java | Select-Object -Skip 765 -First 17` → 대조 테스트 본문.
- `rg -n "getByText\(|queryByText\(" frontend/src/components/RestrictMemberModal.test.tsx frontend/src/pages/StudioRestrictionsPage.test.tsx | Select-Object -First 12` → 경고 단언.
- `rg -n "send\(|nickname|text" backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java | Select-Object -First 15` → 본문 검증.
- `Resolve-Path -LiteralPath backend/build/ac198-1798497905317` → 경로 비교 불일치로 중단.
- `Resolve-Path -LiteralPath backend/build/ac198-1798497905317` → 경로 비교 불일치로 중단.
- `(Resolve-Path -LiteralPath 'backend/build/ac198-1798497905317').Path` → 임시 경로 확인.
- `Resolve-Path -LiteralPath backend/build/ac198-1798497905317`와 `Get-FileHash`, `Remove-Item -LiteralPath $root -Recurse -Force` → 해시 일치 후 임시 복사본 정리.
- `$env:JAVA_HOME = "$HOME/.jdks/liberica-21.0.7" / Set-Location backend / .\gradlew.bat test --tests "ReplayChatTest*" --tests "ChatWebSocketIntegrationTest*RecentChat*" --console=plain / $result = $LASTEXITCODE / Get-ChildItem build/test-results/test/TEST-*.xml | ForEach-Object { ([xml](Get-Content -Raw -Encoding UTF8 $_.FullName)).testsuite.tests } | Measure-Object -Sum / exit $result` → 원본 재실행 성공, 종료 중 Redis 재접속 경고.
- `Get-ChildItem backend/build/test-results/test/TEST-*.xml | ForEach-Object { ([xml](Get-Content -Raw -Encoding UTF8 $_.FullName)).testsuite.tests } | Measure-Object -Sum` → 28개.

---

## AC 검증 (재검증 2026-12-29)

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 2 — 두 앱의 회차가 겹치거나 앱 중단·DB 장애 뒤 복구되면 1,200개를 한 번씩 저장하고 최근 100개와 실시간 전달을 유지한다

⚠️ 부분 충족

- 테스트: `deliveryDuringOutage`, `competing`, `recover`, `snapshot` (ReplayChatTest.java:436,501,514,721).
- 구현: ChatLogRound.java:76–92,115–145, ChatArchive.java:19–32, V41__replay_chat.sql:9, ChatService.java:195–227.
- 근거: 두 회차를 겹치게 하고 커밋 직후 중단을 재현한다. 새 시험은 저장 호출에 장애를 넣고 기존·신규 수신자가 같은 글을 받는지 확인한다. 복구 뒤 1,200개 순번 전체와 추가 글 1개, Redis 100개와 양 끝을 확인했다. 첫 검증에서 수행한 기본 키·마지막 번호·회차 범위 변이는 재사용했다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 439–451행은 저장 호출만 실패시킨다. `rg -n -C 6 'load|cache|find|repository|getSettings|send\(' backend/src/main -g ChatService.java` 결과 201–203,220–227행에서 캐시가 비어 DB 조회가 실패하면 CHECK_FAILED를 돌려준다. 장애 중 첫 발신자가 캐시를 채워야 하는 경우에는 전달이 끊긴다. 저장 장애와 DB 전체 장애 중 어느 범위를 보장할지 명시하고 그 조건을 시험해야 한다.

### AC 3 — 녹화하지 않는 방송과 녹화 중지 10초 뒤 글은 저장하지 않고 최근 글을 유지하며 종료 후 정리하고 기존 방송을 1분 내 등록한다

✅ 충족

- 테스트: `firstReconcile`, `replacesStream`, `closesStream` (BroadcastIntegrationTest.java:298,320,341), `recordingWindow`, `completed` (ReplayChatTest.java:538,557).
- 구현: BroadcastReconciler.java:28–31, BroadcastService.java:31–48,164,252–259, VideoScheduler.java:45–47, ChatLogRound.java:51–63,115–144.
- 근거: C6의 기존 방송 등록 기준으로 판정했다. 시작 알림 없이 대조를 직접 실행해 빠진 목록 항목을 복구한다. 최초 대조 지연 0초와 다음 회차 간격 10초의 합이 60초 미만임을 확인했다. 실제 기동 시간을 재지는 않았다. 비녹화 101개 중 최근 100개 유지, 중지 후 9,999·10,000·10,001ms 중 앞 두 글 저장, 종료 후 1,200건 처리와 교체 방송 보존을 확인했다.

### AC 4 — DB 장애 중 10,000개·8MiB·합계 40MiB 초과 시 오래된 글부터 버리고 개인정보 없이 건수를 경고하며 채팅과 로그인을 유지한다

⚠️ 부분 충족

- 테스트: `lossAfterCleanup`, `memory` (ReplayChatTest.java:645,602), `trimsStream` (ChatWebSocketIntegrationTest.java:534).
- 구현: ChatService.java:60, ChatLogRound.java:28–63,76–108, MemberService.java:77–81.
- 근거: 10,000개와 10,001개에서 첫·끝 글을 확인했다. Redis 용량 응답을 바꿔 8MiB와 40MiB에서 유지하고 각각 1바이트 초과 시 줄이는지 확인했다. 실제 Redis에서도 7개 스트림을 줄이고 경고에 닉네임·본문이 없는지 확인했다. 정상 삭제 1,100개 뒤 1개 유실을 한 번만 경고한다. 정상 삭제 건수 기록을 빼면 651행에서 null, 차감을 빼면 676행에서 1,100건과 1,101건 경고로 실패했다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 189–195,663–669행은 저장 호출만 실패시킨 후 DB에서 이메일을 읽고 로그인한다. `rg -n 'findByEmail|login\(' backend/src/main/java/com/livestream -g '*Member*.java'` 결과 MemberService.java:81의 로그인도 DB 조회가 필요하다. DB 전체가 멈추면 새 로그인은 실패한다. C6의 기존 로그인 세션 보존과 신규 로그인 조건을 구분해 확인해야 한다.

### AC 5 — 제한 전 채팅·후원을 모든 다시보기에서 가리고 해제 후 유지하며 이후 글과 다른 채널 글은 보이고 두 화면에 경고한다

✅ 충족

- 테스트: `cutoff`, `hide` (ReplayChatTest.java:386,407), 제한 경고 (RestrictMemberModal.test.tsx:30, StudioRestrictionsPage.test.tsx:80).
- 구현: ChatRestrictionService.java:72–75,92, ChatRestrictionMapper.xml:7–11, ChatReplayMapper.xml:37–42,54–58, RestrictMemberModal.tsx:37, StudioRestrictionsPage.tsx:164.
- 근거: PRD C9의 즉시 해제 후 10초까지 가리는 예외를 적용했다. 이전 영상과 Redis에서 뒤늦게 저장된 글, 후원은 숨기고 다른 채널과 이후 글은 보여 준다. 기준 시각을 밀리초로 내린 값과 1ms 뒤를 대조한다. 채팅·후원 숨김 조건을 각각 제거하면 400행에 “숨김” 또는 “응원”이 추가돼 실패했다. 두 화면의 안내 문구도 일치한다.

### AC 6 — 직접 삭제·한도·1분 미만·저장 실패 후 24시간과 삭제 경합에서 채팅 행이 남지 않는다

⚠️ 부분 충족

- 테스트: `markedForDeletion`, `deletion`, `delete` (ReplayChatTest.java:462,569,590), `minLength` (VideoIntegrationTest.java:776), `fit`, `restart`, `expired` (StudioVideoServiceTest.java:849,562,599).
- 구현: ChatArchive.java:19–36, ChatReplayMapper.xml:15–19, V41__replay_chat.sql:10, VideoCleanup.java:37–45,72–84, ReplayProcessor.java:100–101, VideoMapper.xml:239–243.
- 근거: 삭제 표시 직후 저장을 재개해 0행을 확인하고 영상 삭제 뒤 직접 삽입이 지정된 외래 키로 거절되는지 확인했다. 상태 확인을 빼면 467행에서 1행이 남고 외래 키를 빼면 470행에서 삽입이 성공했다. 직접 삭제 1,200행, 한도 초과 1바이트, 59초 삭제와 60초 보존, 실패 영상 24시간 시점의 삭제를 확인했다.
- `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java` 562–584행은 86,399초에 재시도만 확인한다. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 580–585행은 86,400초 정리만 확인한다. 직전 회차에서 채팅이 남는지 확인해야 한다.

### AC 8 — 60초 안 2,500개를 한 번씩 받고 같은 위치에 1,000개를 넘겨도 전진하며 음수는 400이다

✅ 충족

- 테스트: `tiedBoundary`, `pages`, `tied`, `visibility` (ReplayChatTest.java:256,308,327,351).
- 구현: ReplayChatService.java:20–21,29–50, ChatReplayMapper.xml:36,61–63.
- 근거: 세 페이지에서 글0부터 글2499까지 순서와 개수를 비교했다. 같은 위치 1,000개는 60,000ms, 1,001개는 2,001ms로 전진한다. PRD 조회 규칙에 따라 한 위치에 몰리면 1,000개를 반환하고 1ms 뒤로 이동한다. -1은 HTTP 400과 INVALID_INPUT, 0은 정상 조회다.

### AC 10 — 4,000바이트 초과를 거절하고 안내하며 한글 200자를 전달·저장하고 이름 변경 뒤에도 당시 닉네임을 표시한다

✅ 충족

- 테스트: `limitsBodyBytes` (ChatWebSocketHandlerTest.java:169), `originalNickname` (ReplayChatTest.java:231).
- 구현: ChatWebSocketHandler.java:136–145, ChatService.java:60–68, ChatLogRound.java:138–143, ChatReplayMapper.xml:32–36, ReplayChat.tsx:119–121.
- 근거: 4,000바이트와 한글 200자만 전송하고 4,001바이트에서 안내문과 추가 전송 없음을 확인했다. 실제 핸들러와 수신 큐를 거쳐 한글 200자를 받은 후 이름을 바꾸고 저장 회차를 실행한다. 조회된 한 건의 글과 작성 당시 닉네임이 일치했다.

### 요약

AC 7개 중 — ✅ 4 / ⚠️ 3 / ❌ 0

### 추가 시나리오 제안

- [ ] [예외] `send` — should verify delivery for a first sender with cold caches during a database outage and recover every chat after reconnection
- [ ] [예외] `login` — should verify existing sessions and new login attempts independently while the database is unavailable and chat streams exceed their limits
- [ ] [경계] `sweep` — should preserve failed replay chat at 86399 seconds and remove it at 86400 seconds

### 가짜 테스트 목록

발견 없음. (선택) ReplayChatTest.java:393–402의 기준 시각은 DB에서 읽어 밀리초로 내린다. 채팅·후원 비교를 각각 `>=`에서 `>`로 바꿔도 통과했다. 기준을 밀리초 단위로 고정하고 정확히 같은 시각과 1ms 뒤를 비교하면 등호도 검증할 수 있다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차.
2. `rg -n '^## |^### 장치|markedForDeletion|lossAfterCleanup|cutoff' docs/result/scenarios/issue-198.md`, `rg -n '②|^## 6' C:/tdd-harness/skills/test-scenarios/SKILL.md` → 장치 6개와 경계 원칙.
3. `git status --short --branch`, `git log -5 --oneline`, `rg --files | rg 'ChatReplay|ChatLog|V41|ChatRestriction|ChatWebSocket'` → 이슈 브랜치와 대상 파일.
4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md` 1–76,183–199행 → 추가 시나리오와 AC 대조표.
5. `git diff --stat 3644f3f..HEAD`, `rg -n 'void |class |@DisplayName' backend/src/test -g ReplayChatTest.java`, `rg -n 'cutoff|hidden|DELETE|FOREIGN|loss|removed|deleted|trim|video_id|status|reconcile' backend/src/main -g ChatReplayMapper.xml -g V41__replay_chat.sql -g ChatLogRound.java -g '*Chat*Job.java'`, `rg -n '변이|AC [234568]|AC 10|실행한 명령' docs/result/scenarios/issue-198.md` → 변경 4개 파일과 시험·장치 위치.
6. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/ReplayChatTest.java` 143–268,307–740행 → 수신·저장·조회·삭제 단언.
7. `rg -n`으로 backend/src에서 BroadcastReconciler·BroadcastIntegrationTest·BroadcastService의 대조, ChatService·ChatWebSocketHandler·Chat 테스트의 개수와 바이트, 영상 조회·저장·숨김·삭제 조건을 확인했다. `rg -n '지난 다시보기|이모지를 줄여' frontend/src` → 안내 문구. `rg -n 'test|flyway|oracle|resource|jvm|gradle' backend/build.gradle.kts`, `Get-ChildItem -Name backend -Force`, `Get-Date -Format yyyy-MM-dd`, `rg -n 'chat_message|replay|60|24' backend/src/test -g VideoIntegrationTest.java -g StudioVideoServiceTest.java` → 빌드 입력, 날짜, 삭제 경계.
8. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md` 234–278,331–419행 → 첫 판정과 기존 변이 결과.
9. `rg -n`으로 backend/src/test의 Oracle 설정과 backend/src/main의 영상 회차·삭제·조회·채팅 캐시, `rg -n 'C9|10초|다시보기 조회' docs/result/prd/chat.md` → 회차와 C9 예외. `Get-Command bash`, `Get-ChildItem -Name $HOME/.jdks` → Windows bash와 JDK 21.
10. `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/ChatReplayMapper.xml` 1–65행과 `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ChatLogRound.java` 25–147행 → 저장 잠금, 숨김, 유실 계산.
11. `rg -n -C 10 'firstReconcile' backend/src/test -g BroadcastIntegrationTest.java`, `rg -n -C 7 'String korean|void trimsStream' backend/src/test -g ChatWebSocket*Test.java`, `rg -n -C 6 'load|cache|find|repository|getSettings|send\(' backend/src/main -g ChatService.java` → 대조, 전송, DB 조회. `rg -n`으로 VideoMapper.xml 만료, 영상 시험 24시간, TestcontainersConfiguration.java, build.gradle.kts 및 시나리오의 C9·24시간 기록 확인.
12. `git ls-files backend/src backend/gradle backend/gradle.lockfile backend/gradlew.bat backend/settings.gradle.kts backend/build.gradle.kts infra/nginx/nginx.conf`와 `[IO.File]::Copy` → 임시 복사본 533개 파일.
13. 임시 복사본에서 `Get-Content -Encoding UTF8`, `[IO.File]::WriteAllLines`, `.\gradlew.bat test --console=plain --tests '*ReplayChatTest*markedForDeletion' --tests '*ReplayChatTest*lossAfterCleanup' --tests '*ReplayChatTest*cutoff'`, `Get-ChildItem build/test-results/test/TEST-*.xml`, `[IO.File]::Copy`로 묶음마다 실행·복원했다. 각 묶음에서 세 시험이 각각 실패할 것으로 예상했다. 삭제 상태·삭제 건수 기록·채팅 등호 묶음에서 앞 두 개만 실패했다.
14. `rg -n 'testcase|testsuite' <임시 복사본>/backend/build/test-results/test -g 'TEST-*.xml'`, `rg -n 'hidden_until|created_at|TIMESTAMP' backend/src/main/resources/db/migration/V41__replay_chat.sql`, `rg -n 'cutoff|replay|hidden|donat|base' backend/src/test/java/com/livestream/video/ReplayChatTest.java`, `rg -n 'chat|@Scheduled|@EnableScheduling|spring.task.scheduling' backend/src/main -g '*Scheduling*.java' -g 'application.yml'` → 통과한 시험과 시각 정밀도 확인.
15. 13번 명령으로 첫 묶음을 각각 재실행했다. 상태와 기록은 각 1건 실패, 채팅 등호는 통과했다. 외래 키·유실 차감·후원 등호 묶음도 앞 두 개만 실패했다.
16. 13번 명령으로 외래 키, 차감, 후원 숨김 제거, 채팅 숨김 제거, 후원 숨김 제거를 각각 실행했다. 각 대상만 실패했다. 복원 뒤 3개 통과.
17. `git diff --exit-code -- backend/src/main frontend/src`, `Get-ChildItem <임시 복사본>/backend/src/main -File -Recurse`와 `Get-FileHash` → 운영 코드 차이 0. `rg -n`으로 방송 대조, 바이트 단언, 영상 시험 이름, ReplayChat.tsx 표시, ChatRestrictionService.java 제한, PRD 경계 확인.
18. backend에서 `$env:JAVA_HOME="$HOME/.jdks/liberica-21.0.7"` 설정 후 `.\gradlew.bat test --console=plain --tests 'ReplayChatTest*' --tests '*BroadcastIntegrationTest*RecentChat*' --tests '*ChatWebSocketHandlerTest*limitsBodyBytes' --tests '*ChatWebSocketIntegrationTest*trimsStream' --tests '*VideoIntegrationTest*minLength' --tests '*StudioVideoServiceTest*fit' --tests '*StudioVideoServiceTest*restart' --tests '*StudioVideoServiceTest*expired'` → 종료 0, 종료 중 Redis 재연결 경고. `Get-ChildItem backend/build/test-results/test/TEST-*.xml`과 `Get-Content -Raw -Encoding UTF8` → 31개 통과.
19. `rg -n`으로 인증·회원 조회, PRD C6, 시나리오, 방송 대조·시험 준비·로그인·조회 조건 확인. `git status --short --branch` → 임시 복사본만 추가됨.
20. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java` 561–615행, `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCleanup.java` 64–92행 → 만료 경계.
21. `Get-Item -LiteralPath`로 임시 복사본의 경로 확인 후 `Remove-Item -LiteralPath` → 복사본 정리.
22. frontend에서 `npx vitest run RestrictMemberModal.test.tsx StudioRestrictionsPage.test.tsx --reporter=dot` → 18개 통과.
23. `Get-Content -Encoding UTF8 docs/result/prd/chat.md` 258–274행 → 구간 규칙. `rg -n`으로 BroadcastService.java 등록, ChatRestrictionService.java 제한, ChatArchive.java 저장과 시나리오 절 확인. `git status --short --branch` → 작업 트리 깨끗함.

나머지 AC는 첫 검증 판정을 유지한다.

---

## AC 검증 (재검증 2026-12-29 2차)

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 2 — 두 앱의 회차가 겹치거나 앱 중단·DB 장애 뒤 복구되면 1,200개를 한 번씩 저장하고 최근 100개와 실시간 전달을 유지한다

✅ 충족

- 테스트: `cachedDelivery` (ReplayChatTest.java:233–259). 기존 `deliveryDuringOutage`, `competing`, `recover`, `snapshot` (같은 파일:509,574,587,794).
- 구현: ChatService.java:60,156,195–227, ChatWebSocketHandler.java:148–152, ChatLogRound.java:56–61,76–89,143.
- 근거: 저장 호출과 회원 조회에 장애를 주고 첫 회차에 0행을 확인했다. 이미 확인한 발신자의 글은 수신 큐에서 본문을 대조했다. 첫 발신자는 C4에 따라 필요한 정보를 확인할 수 없어 CHECK_FAILED를 받았다. 스트림에는 두 건만 남았고 복구 뒤 DB에서 준비 글과 장애 중 글을 순서대로 한 번씩 확인했다. 1,200개 중복 방지와 최근 100개 보존은 앞선 검증 결과를 적용했다.

### AC 4 — DB 장애 중 10,000개·8MiB·합계 40MiB 초과 시 오래된 글부터 버리고 개인정보 없이 건수를 경고하며 채팅과 로그인을 유지한다

✅ 충족

- 테스트: `sessionDuringOverflow` (ReplayChatTest.java:267–280), `viewerLogin` (같은 파일:191–197). 기존 `lossAfterCleanup`, `memory` (같은 파일:718,675), `trimsStream` (ChatWebSocketIntegrationTest.java:534).
- 구현: ChatService.java:60,195–200, ChatLogRound.java:76–89, AuthController.java:25–29, MemberService.java:77–81.
- 근거: 저장과 이메일 조회에 장애를 주고 10,001번째 글을 보낸 뒤 Redis에 10,000건이 남는지 확인했다. 실제 로그인으로 얻은 세션은 신규 로그인 시도 전후 모두 조회됐다. M1에 따라 회원 조회 실패가 세션 발급 전에 전파됐다. 저장만 실패할 때의 신규 로그인과 수신, 유실 1건 경고, 개수·용량 경계와 개인정보 제외는 앞선 검증 결과를 적용했다.

### AC 6 — 직접 삭제·한도·1분 미만·저장 실패 후 24시간과 삭제 경합에서 채팅 행이 남지 않는다

✅ 충족

- 테스트: `retention` (ReplayChatTest.java:288–296). 기존 `markedForDeletion`, `deletion`, `delete` (같은 파일:535,642,663).
- 구현: StudioVideoService.java:18,36–37, VideoCleanup.java:67–84, VideoMapper.xml:241.
- 근거: 저장 실패 영상에 채팅 한 건을 넣고 같은 영상에 정리 회차를 두 번 실행했다. 기준 시각에서 86,399초에는 1행, 86,400초에는 0행이었다. 만료 기준은 24시간 전을 포함한다. 직접 삭제·한도·59초와 60초·삭제 경합은 앞선 검증 결과를 적용했다.

### 요약

AC 3개 중 — ✅ 3 / ⚠️ 0 / ❌ 0

커밋 4f3b93e의 세 테스트만 실행했다. 장애는 저장과 회원 조회 호출에서 재현했다. DB 서버 전체 중단, 추가 변이 검사와 전체 검증은 이번에 실행하지 않았다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

세 테스트에서 발견된 항목 없음.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
2. `git show --stat --oneline 4f3b93e`, `git status --short --branch` → 테스트와 시나리오 두 파일 변경, feat/chat/issue-198 작업 트리 깨끗함.
3. `rg -n`으로 issue-198.md 절, test-scenarios/SKILL.md ②, chat.md C4·C6·C7·C9, member.md M1 검색 → 대조표 194행, 경계 규칙 190행, C4 106행, C6 162행, M1 27행.
4. `Get-Content -Encoding UTF8`으로 issue-198.md 194–210·443–506행, chat.md 106–119행, member.md 27–37행 확인 → 앞선 판정과 권한·인증 조건 확인.
5. `git show --format= 4f3b93e -- '*ReplayChatTest.java'`, `git rev-parse --short HEAD`, `rg -n 'class |@Test|void ' backend/src/test/java/com/livestream/video/ReplayChatTest.java` → HEAD 일치, 신규 세 메서드와 기존 메서드 위치 확인.
6. backend에서 `$env:JAVA_HOME = "$HOME/.jdks/liberica-21.0.7"` 설정 후 `.\gradlew.bat test --tests 'com.livestream.video.ReplayChatTest$Send.cachedDelivery' --tests 'com.livestream.video.ReplayChatTest$Login.sessionDuringOverflow' --tests 'com.livestream.video.ReplayChatTest$Sweep.retention'` → BUILD SUCCESSFUL, 34초.
7. `rg -n 'testsuite |testcase ' backend/build/test-results/test -g '*ReplayChatTest*.xml'` → 세 메서드 각 1건, 실패·오류·건너뜀 0건.
8. `Get-Content -Encoding UTF8`으로 ReplayChatTest.java 175–228행과 chat.md 162–181행 확인 → 로그인 쿠키, 수신 큐, C6 상한 확인.
9. `rg -n`으로 백엔드 회원 조회·세션·전송·정리와 VideoMapper.xml의 processing_base_at 검색 → CHECK_FAILED, 이메일 조회, 만료 조건 확인. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md -Tail 4` → 기존 기록 끝 확인.
10. `Get-Content -Encoding UTF8`으로 VideoCleanup.java 67–86행, ChatLogRound.java 47–92행, ChatService.java 207–229행, ReplayChatTest.java 718–753행 확인 → 삭제 순서, 유실 경고, 조회 조건, 저장 장애 중 로그인과 수신 확인.
11. `rg -n`으로 회원 컨트롤러의 login·saveContext, VideoCleanup.java와 StudioVideoService.java의 cutoff·ofHours(24), ChatService.java의 MAXLEN·PUBLISH, issue-198.md의 세 시나리오 검색 → 로그인 순서, 24시간 기준, 10,000개 제한, 시나리오 163–165행 확인. `git diff --name-only HEAD` → 변경 없음.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

### 결함 처리

- 🔴 1 고침. 비녹화 방송의 101개 중 최신 100개를 보존한다.
- 🔴 2 고침. 녹화 파일 없는 실패 영상의 채팅을 만료 회차에서 삭제한다.

### 범위 판단

신규 `hide` 테스트의 제한 요청은 기존 컨트롤러의 200 응답 및 회원 번호를 검증한다. 201을 기대한 최초 준비 오류를 바로잡은 범위 내 수정으로 유지한다. 기존 API와 기존 테스트의 기대값은 그대로다.

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 녹화별 채팅·채널별 가리기 기준 및 기존 제한 이관 — V41__replay_chat.sql
- ✅ 채팅 저장·조회 SQL과 자료형 — ChatReplayMapper.java, ChatReplayMapper.xml, StoredChat.java, ReplayChatItem.java, ReplayChatPage.java
- ✅ 채팅 스트림 10,000개 상한 및 4,000바이트 초과 거절 — ChatService.java, ChatWebSocketHandler.java
- ✅ 기존 방송 첫 회차 등록, 열기·닫기, 채팅 저장 잠금·용량·유실 집계 — BroadcastReconciler.java, BroadcastService.java, ChatLogRound.java, VideoScheduler.java, application.yml
- ✅ 제한과 함께 가리기 기준 저장 — ChatRestrictionService.java, ChatRestrictionMapper.java, ChatRestrictionMapper.xml
- ✅ 영상별 저장·삭제, 1분 미만 및 만료 정리 — ChatArchive.java, ReplayProcessor.java, VideoCleanup.java
- ✅ GET /api/videos/{id}/chat 및 비로그인 조회 경로 — ReplayChatController.java, ReplayChatService.java, SecurityConfig.java
- ✅ 채팅 조회·재생 시점 연동·화면 배치 — replayChat.ts, ReplayChat.tsx, VideoPage.tsx, VideoPage.module.css
- ✅ 활동 제한 안내 — RestrictMemberModal.tsx, StudioRestrictionsPage.tsx
- ✅ 승인된 스트림 보존 시점 및 상한 변경, 기존 방송 첫 대조 — BroadcastIntegrationTest.java, ChatWebSocketIntegrationTest.java
- ✅ 기존 단언 유지 및 본문 경계·제한 안내·재생 테스트 추가 — ChatWebSocketHandlerTest.java, RestrictMemberModal.test.tsx, StudioRestrictionsPage.test.tsx, VideoPage.test.tsx
- ✅ 생성자에 채팅 작업 목 추가, 기존 단언 유지 — VideoUploadServiceTest.java
- ✅ 기존 단언 유지, 삭제 전 준비와 별도 채팅 단언 추가 — VideoIntegrationTest.java, StudioVideoServiceTest.java
- ✅ 이번 이슈에서 새로 만든 저장·조회·가리기 테스트 — ReplayChatTest.java
- ❌ 기존 테스트 기대값: ReplayChatTest.java:490

위 ❌는 main 대비 신규 파일에 대한 요청별 추가 대조다. 최초 테스트 커밋 3f384ad와 HEAD를 비교하면 `hide`의 제한 요청 단언이 201에서 200과 회원 번호 확인으로 바뀌었다. StudioChatRestrictionController.java:42–45의 실제 응답은 200이다. 준비 코드만 수정하는 예외에는 들지 않으므로 이 변경을 별도로 승인할 항목으로 표시했다. 같은 테스트의 다른 채널 준비는 새 회원에서 글쓴이 본인의 채널로 바뀌었다. 나머지 기존 단언은 유지됐다.

### 🔴 1 — 녹화하지 않는 진행 중 방송에서 최근 100개 정리가 건너뛰어진다

- 위치: `backend/src/main/resources/mapper/video/ChatReplayMapper.xml:5`, `backend/src/main/java/com/livestream/video/ChatLogRound.java:118`
- 상황: 녹화하지 않는 방송을 열고 101개를 보낸 뒤 방송 중에 저장 회차를 실행한다 → DB에는 글이 없지만 Redis에는 101개가 남고 이후 회차도 그대로 둔다. C6의 최근 100개 정리가 방송을 끝낼 때까지 빠진다.
- 근거: 해당 방송에 녹화 행이 없으면 `video_id`, `ended_at`, `stopped_at`이 모두 NULL이다. MyBatis 3.5.19의 생성자 자동 매핑은 모든 값이 NULL이면 기본 설정에서 객체를 만들지 않는다. `Optional<Target>`이 비어 119행에서 반환하고 121행의 정리를 건너뛴다. 방송 ID처럼 항상 값이 있는 열을 결과에 포함해 진행 중인 비녹화 방송도 구분한다.
- 제안 시나리오: - [ ] [경계] `move` — should keep only the newest hundred entries without archiving when a live broadcast has no video row and receives 101 chats before the round

### 🔴 2 — 녹화 파일이 없는 방송에서 이미 저장한 채팅이 정리되지 않는다

- 위치: `backend/src/main/java/com/livestream/video/ReplayProcessor.java:59`, `backend/src/main/resources/mapper/video/VideoMapper.xml:241`, `backend/src/main/java/com/livestream/video/VideoCleanup.java:83`
- 상황: 녹화 자리를 잡은 방송에서 채팅이 먼저 DB에 들어간 뒤 미디어 장애로 파일이 하나도 생성되지 않는다 → 방송 종료 후 `NO_RECORDING`으로 실패하고 24시간 뒤 정리 회차가 돌아도 채팅이 남는다.
- 근거: VD2에 따라 이 실패는 재시도할 수 없다. C7은 이런 다시보기의 채팅을 정리하도록 정했다. `expiredFiles`는 `STORE_FAILED`만 선택하고 `VideoCleanup.sweep`은 그 결과에만 채팅 삭제를 호출한다. 재시도 불가 상태로 확정된 녹화도 정리 대상으로 포함한다.
- 제안 시나리오: - [ ] [예외] `sweep` — should remove archived chat when a recording has no source files, the worker marks it NO_RECORDING and the cleanup round runs after 24 hours

### 🟡 1 — 채팅 저장 SQL이 서비스에 들어갔다

- 위치: `backend/src/main/java/com/livestream/video/ChatArchive.java:21` / `docs/conventions.md` 백엔드 컨벤션의 패키지 절 / 500개 일괄 삽입과 트랜잭션 경계를 유지하면서 SQL을 매퍼로 옮긴다. 현재 삽입은 서비스의 JdbcTemplate에 있고 같은 테이블의 조회·삭제는 ChatReplayMapper.xml에 있다.

**요약** — 🔴 2 / 🟡 1 / ⚪ 0 · 범위 ❌ 1

**판단하지 않은 것**

- AC 판정·변이·테스트 실행은 앞 단계에서 완료한 검증 범위다. 이 리뷰는 코드와 변경 이력으로 판단했다.
- 비밀값, 의존성 취약점 및 로그의 개인정보는 보안 점검 범위다.
- 영상 길이·재생 권한의 기존 결정, 후원 저장 방식은 이번 변경이 사용하는 조건만 확인했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 리뷰 범위, 분류 및 기록 형식 확인.
2. `git diff main...HEAD --stat` → 변경 범위 40개 파일 확인.
3. `rg -n '^## ' docs/result/scenarios/issue-198.md` · `rg -n '^## |^### .*C[679]|채팅 다시보기 조회' docs/result/prd/chat.md` · `rg -n '^## ' docs/conventions.md` · `rg -n '준비 코드만 고칠 때' C:/tdd-harness/skills/tdd-green/SKILL.md` → 시나리오·PRD·계층·준비 코드 절 위치 확인.
4. `git status --short --branch` · `Get-Date -Format yyyy-MM-dd` → 브랜치 feat/chat/issue-198, 시나리오 문서 수정 중, 날짜 2026-12-29 확인.
5. `(Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md)[80..115]` · `(Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md)[179..217]` · `(Get-Content -Encoding UTF8 docs/result/prd/chat.md)[161..299]` · `(Get-Content -Encoding UTF8 docs/result/prd/chat.md)[227..245]` · `(Get-Content -Encoding UTF8 docs/conventions.md)[4..97]` · `(Get-Content -Encoding UTF8 C:/tdd-harness/skills/tdd-green/SKILL.md)[113..127]` → 시그니처, 승인 범위, 위험, C6·C7·C9·조회, 계층 및 준비 코드 기준 확인. 잘린 C9 구간을 추가로 읽음.
6. `git diff --diff-filter=M main...HEAD -- backend/src/test frontend/src/*.test.tsx 'frontend/src/**/*.test.tsx'` · `git log --oneline main..HEAD -- ReplayChatTest.java` · `rg issue-198.md` · `git diff 3f384ad..HEAD -U0 -- ReplayChatTest.java` → 기존 파일의 단언을 대조하고 새 ReplayChatTest의 최초 커밋 이후 삭제·추가 단언 확인.
7. `git diff main...HEAD -- broadcast chat common video/ReplayProcessor.java video/VideoCleanup.java video/VideoScheduler.java application.yml` → 방송·채팅·보안·영상·스케줄 변경 확인.
8. `Get-Content -Encoding UTF8 ChatLogRound.java` · `Get-Content -Encoding UTF8 ChatArchive.java` · `Get-Content -Encoding UTF8 ReplayChatService.java` · `Get-Content -Encoding UTF8 ReplayChatController.java` · `Get-Content -Encoding UTF8 ChatReplayMapper.java` · `Get-Content -Encoding UTF8 StoredChat.java` · `Get-Content -Encoding UTF8 ReplayChatPage.java` · `Get-Content -Encoding UTF8 ReplayChatItem.java` · `Get-Content -Encoding UTF8 ChatReplayMapper.xml` · `Get-Content -Encoding UTF8 ChatRestrictionMapper.xml` · `Get-Content -Encoding UTF8 V41__replay_chat.sql` → 저장 회차·조회·매퍼·응답 자료형과 마이그레이션 확인.
9. `rg VideoMapper.xml` · `rg BroadcastService.java` → 기존 영상의 실패·삭제 조건과 방송 키 등록 경로 확인.
10. `Get-Content -Encoding UTF8 src/api/replayChat.ts` · `Get-Content -Encoding UTF8 ReplayChat.tsx` · `Get-Content -Encoding UTF8 VideoPage.tsx` · `Get-Content -Encoding UTF8 src/pages/VideoPage.module.css` · `git diff main...HEAD -- frontend/src/components/RestrictMemberModal.tsx frontend/src/pages/StudioRestrictionsPage.tsx` → 조회 API·화면 상태·스타일·제한 경고 변경 확인.
11. `rg -n startRecording RecordingService.java VideoMapper.java` · `Get-Content -Encoding UTF8 RecordingService.java` · `Get-Content -Encoding UTF8 VideoScheduler.java` · `rg -n 4096 backend/src/main/java/com/livestream/chat` · `rg src/main/resources/db/migration -g '*donation*' -g '*video*'` · `rg src -g '*Chat*.tsx' -g '*chat*.ts' -g '!*.test.*'` · `rg video.md` → 녹화 시작·중지 및 저장 시점, 수신 용량과 영상 PRD 위치 확인.
12. `rg -n created_at mapper/donation -g '*.xml'` · `rg -n UTC compose.yml application.yml common` · `rg VideoMapper.xml` · `rg -n setTextMessageSizeLimit frontend/src backend/src/main` · `rg ChatService.java` → 후원 시각 및 시간대, 영상 상태 조건, 채팅 전송과 Redis 기록 확인.
13. `rg VideoMapper.xml` · `rg VideoCleanup.java` · `rg ReplayChatService.java` · `rg ChatLogRound.java` · `rg ReplayChat.tsx` · `rg BroadcastService.java` → 녹화 대상·삭제 시점·페이지 경계·회차·탐색·방송 대조의 줄 번호 확인.
14. `(Get-Content -Encoding UTF8 docs/result/prd/video.md)[62..115]` · `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCleanup.java` · `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ReplayProcessor.java` · `rg backend/src/main/java/com/livestream/video/VideoWorker.java` · `rg docs/result/scenarios/issue-198.md '*.md'` → VD2·VD3, 만료 정리, 녹화 파일 부재 처리 및 시나리오의 실패 기록 확인.
15. `rg -n NO_RECORDING VideoMapper.xml V36__create_video.sql StudioVideoService.java` · `rg {ReplayProcessor,VideoCleanup}.java` · `rg chat.md` · `rg BroadcastService.java` → NO_RECORDING과 STORE_FAILED 조건 및 방송 등록 확인. 중괄호 경로 검색은 PowerShell 구문 오류로 아래에서 재검색.
16. `rg -n archive ReplayProcessor.java VideoCleanup.java` · `rg ChatReplayMapper.xml` · `rg issue-198.md` · `rg ChatWebSocketHandler.java` · `rg BroadcastReconciler.java` · `rg chat.md` → 채팅 정리 호출 위치, 조회 경계, 시나리오 등록 조건, 크기 제한 및 C7 확인.
17. `rg -n UTC backend/src/main compose.yml backend/Dockerfile` · `rg ChatReplayMapper.xml` · `rg ReplayChatService.java` · `rg VideoMapper.xml` · `rg -n 4KB docs/result/spec-fixed.md docs/result/prd/chat.md` → 시각 비교, 조회 권한, 영상 상태, 메시지 크기 규칙 확인.
18. `git diff 3f384ad..HEAD -U4 -- ReplayChatTest.java` · `rg ChatRestrictionController.java` · `rg ReplayChatTest.java` · `rg issue-198.md` · `rg ReplayChatController.java` → 최초 테스트 커밋 이후 준비 코드와 상태 단언 대조. ChatRestrictionController.java 경로 검색 실패 후 실제 컨트롤러 검색.
19. `rg src/main/java` · `rg VideoPage.tsx` · `rg ChatReplayMapper.xml` · `rg ReplayChatTest.java` · `rg conventions.md | Select-Object -First 10` → StudioChatRestrictionController 경로, 영상 재생, 조회 SQL과 다른 채널 준비 및 계층 확인.
20. `rg StudioChatRestrictionController.java` · `rg -n archive ReplayChatController.java ChatArchive.java` · `rg ChatLogRound.java` · `rg chat.md` · `rg issue-198.md` → 제한 요청의 200 응답, 저장·조회·경계 조건, 시나리오 기록 확인.
21. `rg src/main/java | Select-Object -First 28` · `rg V36__create_video.sql` · `rg ReplayChat.tsx` · `rg VideoWorker.java` · `rg VideoWorker.java` → 운영 코드의 JdbcTemplate 사용, 영상 키, 재생 이벤트와 작업 실패 전환 확인.
22. `rg -n mybatis application.yml` · `rg -n returnInstanceForEmptyRow backend/src/main` · `rg ChatReplayMapper.xml` · `rg issue-198.md` · `rg gradle.lockfile` · `rg --files --hidden --no-ignore C:/Users/USER/.gradle/caches/modules-2/files-2.1/org.mybatis/mybatis -g 'mybatis-*.jar'` · `rg ChatReplayMapper.java` · `rg issue-198.md` → 빈 행 매핑 설정, 비녹화 시나리오, MyBatis 3.5.19 고정 버전 및 로컬 JAR 확인.
23. `javap -c -p DefaultResultSetHandler` · `javap -c -p Configuration` · `javap -c -p DefaultResultSetHandler` · `rg -n '(^  (test|mybatis)|return-instance|returnInstance|return-instance-for-empty-row)' backend/src/main/resources/application.yml backend/src/test/resources/config/application.yml` · `rg -n '^(#|\s|$)' docs/result/scenarios/issue-198.md` · `javap -c -p DefaultResultSetHandler` · `rg -n 'return-instance|returnInstance|mybatis' backend/src/test/resources/config/application.yml backend/src/main/resources/application.yml` · `rg -n '^[^ ]|^$' docs/result/scenarios/issue-198.md` → 생성자 매핑에서 열이 모두 NULL인 경우와 설정 기본값, 운영·테스트 설정 및 문서 끝 확인.

---

## 코드 리뷰 (재리뷰 2026-12-29)

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 비녹화 방송의 최근 100개 정리 — ChatReplayMapper.java, ChatReplayMapper.xml
- ✅ 녹화 파일이 없는 다시보기의 24시간 만료 정리 — VideoMapper.xml

### 수정 확인

- 🔴 1 해소. `ChatReplayMapper.xml:5`의 첫 열은 방송 기본 키이고 `ChatReplayMapper.java:10`의 첫 생성자 인자와 일치한다. 진행 중인 비녹화 방송에서도 조회 결과에 방송 번호가 있어 `ChatLogRound.java:118~122`에서 저장만 건너뛰고 정리를 실행한다. 101개 중 최신 100개의 가장 오래된 번호를 기준으로 그 앞의 한 건만 지운다. 회차가 읽은 마지막 번호 뒤에 추가된 글은 다음 회차에서 처리한다.
- 🔴 2 해소. `ReplayProcessor.java:59`에서 녹화 파일이 없어 실패하면 `VideoMapper.xml:204~208`은 선점 정보를 비우고 원본 정리 여부는 유지한다. 새 녹화의 기본값은 0이다. `VideoMapper.xml:239~247`은 종료 시각으로부터 24시간이 지난 `NO_RECORDING`을 조회와 정리 완료 양쪽에 포함한다. `VideoCleanup.java:80~86`은 채팅 삭제가 끝난 뒤 완료를 기록한다. 삭제 도중 실패하면 다음 회차에서도 대상에 남는다. `ChatReplayMapper.xml:15~17`의 행 잠금은 실패 상태로 전환된 뒤의 추가 저장을 막는다.

**요약** — 🔴 0 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- 첫 리뷰의 다른 항목과 전체 이슈의 범위는 재리뷰 요청에 따라 제외했다.
- 지정한 기존 테스트 네 파일을 포함해 이번 수정 구간에 테스트 변경이 없다. 테스트 실행은 앞 단계의 검증 기록을 따랐다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 판정과 기록 형식 확인.
2. `git diff daab222...HEAD --stat` · `git status -sb` · `git log -5 --oneline` → feat/chat/issue-198의 1ec7a25에서 운영 파일 세 개와 문서 한 개 변경 확인.
3. `rg -n "^## "`로 issue-198.md, chat.md, conventions.md의 절 위치 확인.
4. `git diff daab222...HEAD -- backend/src/main` · `git diff --diff-filter=M daab222...HEAD --`로 지정된 네 테스트 파일 대조 → 방송 번호 추가와 만료 조건 두 곳 변경, 테스트 차이 없음.
5. `rg -n`으로 chat.md에서 C6·C7과 최근 100개 기준, backend/src/main에서 NO_RECORDING과 ChatReplayMapper 사용처 확인.
6. `Get-Content -Encoding UTF8`과 `Select-Object`로 `docs/result/scenarios/issue-198.md 89~118` · `docs/result/scenarios/issue-198.md 193~206` · `docs/result/scenarios/issue-198.md 224~231` · `docs/result/prd/chat.md 162~211` · `docs/conventions.md 5~77` 확인 → 시그니처, 기존 테스트 예외, 위험, 저장 기준과 계층 규칙 대조.
7. `rg -n`으로 VideoMapper.xml의 만료 조건, video 패키지의 expiredFiles·releaseExpired·archive.delete 호출, video.md의 24시간 기준, issue-198.md의 두 결함 확인. 첫 검색은 따옴표 처리 오류로 매퍼 전체가 출력되어 아래에서 조건을 다시 검색했다.
8. `Get-Content -Encoding UTF8`과 `Select-Object`로 `backend/src/main/java/com/livestream/video/ChatLogRound.java 90~173` · `backend/src/main/java/com/livestream/video/ChatLogRound.java 35~66` · `backend/src/main/java/com/livestream/video/VideoCleanup.java 60~122` · `backend/src/main/resources/mapper/video/VideoMapper.xml 113~133` · `backend/src/main/resources/mapper/video/VideoMapper.xml 204~209` · `backend/src/main/java/com/livestream/video/ChatArchive.java` · `backend/src/main/resources/mapper/video/ChatReplayMapper.xml 1~20` · `backend/src/main/java/com/livestream/video/ReplayProcessor.java 39~76` 확인 → 최근 글 정리 범위, 실패 상태 전환, 채팅 삭제와 저장 잠금 확인.
9. `rg -n`으로 마이그레이션의 source_released, StudioVideoService.java의 cutoff, backend/src의 Target 생성처, V36__create_video.sql의 방송별 유일성 확인. `git diff --diff-filter=M daab222...HEAD --name-only -- backend/src/test frontend/src` → 기존 테스트 변경 없음.
10. `Get-Content -Encoding UTF8`과 `Select-Object`로 `backend/src/main/java/com/livestream/video/StudioVideoService.java 36~39` · `backend/src/main/resources/db/migration/V5__create_broadcast.sql 1~9` 확인. `rg -n`으로 StudioVideoService.java의 RETRY_WINDOW, V37__video_quota.sql의 초기값, issue-198.md의 리뷰 제목, 방송 키 확인.
11. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-198.md -Tail 3` · `rg -n`으로 ChatReplayMapper.java의 target과 VideoMapper.xml의 recording_started_at·source_released·failure_reason 재확인 → 기존 리뷰 끝과 조회·정리 조건 확인.

## 리팩터

- 기준선은 영상 패키지 테스트 173개 통과다. 변경 파일에서 중복, 이름, 책임, 복잡도와 저장소 관례를 확인했다.
- ChatArchive.java:21의 적재 SQL을 매퍼로 옮기는 안은 보류했다. 현재 JDBC 일괄 쓰기는 500개까지 같은 문장을 재사용한다. 기존 매퍼에 단건 삽입을 반복하면 DB 호출이 늘고, 다중 행 SQL로 바꾸면 매번 행 수에 따라 SQL이 달라진다. 이미 검증한 일괄 처리를 유지한다.
- 운영 코드 변경이 없어 영향 테스트를 반복하지 않았다.

## 보안 점검

- 🔴 즉시 수정 0건. Java 컴파일과 TypeScript 타입 검사 통과. npm audit 및 Trivy의 gradle.lockfile 검사에서 예외 적용 후 취약점 0건.
- 🟡 권장 수정 0건. SecurityConfig.java:67은 조회만 공개하고 ReplayChatController.java:20–25가 세션 회원 번호를 전달한다. ChatReplayMapper.xml:21–24에서 공개 범위를 확인한다. 응답은 캐시하지 않는다. ChatLogRound.java:85–88의 경고는 방송 번호, 유실 개수, 예외 클래스만 남긴다. application.yml:46–48의 HttpOnly·SameSite=Lax 설정을 확인했다.
- ⚪ 기존 대장 14건은 backend/.trivyignore.yaml의 2027-03-10 재검토 기한 내다. 테스트 전용 의존성 및 사용하지 않는 렌더링·인증·전송 경로의 예외다. perf/donation-common.js:12의 비밀번호는 실행 환경에서 읽는다. 변경 파일에 환경 파일, 비밀값, 클라이언트용 비밀 변수, 콘솔 로그가 없다.

- 백엔드 테스트 1,872개, 프런트 테스트 823개 통과. 빌드와 린트 통과, perf lint 위반 0건.

전체 검증: {verify} 통과, 코드 지문 951ccdcd6b915f8ecc01cc26f52bb88057474787

## 🟡 처리

- 코드 리뷰 🟡 1: 버림 — 500개 일괄 삽입에서 준비한 문장 하나를 재사용한다.
