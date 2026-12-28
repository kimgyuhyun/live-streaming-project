# 이슈 #198 — 다시보기에서 방송 때의 채팅이 영상에 맞춰 흐른다
## Red 기록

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

## 기존 구현으로 이미 동작하는 시나리오

없음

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

전체 스택에서 시계가 보이는 영상을 1분 이상 송출하고 채팅과 후원 시각을 기록한다. 종료 뒤 공개 다시보기를 비로그인으로 재생하며 두 항목이 작성 시각에서 3초를 뺀 화면과 3초 이내에 나오는지 확인한다. 일시정지와 앞뒤 이동도 확인한다. 실제 영상과 시계 비교는 미확인이다.

