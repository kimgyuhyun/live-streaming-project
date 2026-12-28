# 이슈 #195 — 동영상을 여러 목록에서 찾고, 조회수와 보던 곳이 남는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/195
> PRD: `docs/result/prd/video.md` · 사양 12절
> 담당: 미지정 · 선행: #194
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

저장 요청은 재생별로 순서대로 보내고, 회원별 시청 기록 요청에 화면에서 확인한 회원 번호를 X-Member-Id 헤더로 함께 보낸다. 서버는 기존 스튜디오의 회원 확인 방식처럼 인증 정보와 다를 때 403을 반환한다. 헤더가 없으면 기존 요청을 그대로 처리한다. 화면의 저장 호출 단언은 기존 위치와 횟수에 회원 번호를 추가하고 앞선 요청이 끝날 때까지 기다린다.

VD7은 조회수 쓰기를 1분 단위로 모으고 회원별 시청 위치는 바로 저장한다. 조회수는 정상 동작 시 최대 1분 늦고, 꺼낸 직후 앱이 죽으면 해당 묶음이 유실될 수 있다. 커밋은 조회수 → 목록 → 이어 보기 순으로 구분한다.

- `VideoViewService.record(long videoId,Long memberId,String browserId): void`. POST views 204. 재생 시작에만 `{browserId:string}` 전송. `watchUrl.ts`의 `viewerNumber():string`을 내보내 공유한다. URL 안전 영숫자·밑줄·하이픈 22자. 회원은 m+회원 번호, 익명은 b+브라우저 번호에 영상 번호를 구분해 붙이고 SHA-256 해시(원래 번호를 감춘 값)만 사용한다. Lua 한 번에 24시간 중복 방지 키와 영상별 증가분을 갱신한다. `flush(): void`는 잠금으로 한 대가 1분마다 누적분을 꺼내며 비우고 DB에 더한다.
- `VideoQueryService.all(VideoFilter filter): VideoPage`, `channel(long channelId,VideoSort sort,int offset): VideoPage`, `following(long memberId,int offset): VideoPage`. `VideoFilter(Long categoryId,VideoSort sort,int offset)`. GET 200, #193 응답 유지. latest 기본, popular는 조회수 내림차순 뒤 최초 공개일·id 내림차순, 팔로잉은 최신순. offset 기본 0 이상. 공개 READY만 20개씩. 인기순 인덱스는 실행 계획 확인 후 적용한다.
- nginx는 공개 두 목록 첫 묶음만 1초 저장한다. 허용된 경로·정렬·카테고리로 구분하고 알 수 없는 값·중복 인자·다음 페이지는 우회한다. 서명 주소·회원 데이터는 제외한다. 공개 목록은 삭제 직후 최대 1초 이전 카드가 보일 수 있어도 상세 권한은 매번 확인한다.
- `WatchHistoryService.save(long memberId,long videoId,int positionSeconds): void`, `list(long memberId,int offset): HistoryPage`, `remove(long memberId,long videoId): void`, `clear(long memberId): void`. GET 200 `{items:HistoryItem[],hasMore:boolean}`. #193 항목에 `positionSeconds:number, watchedAt:string` 추가. PUT `{positionSeconds:정수}`와 DELETE는 204. `watch_history(member_id,video_id,position_seconds,watched_at)` 앞 두 열이 기본 키다. 회원·본 때 인덱스를 확인한다. 회원별 MERGE(있으면 수정, 없으면 추가) 후 비공개 포함 최근 100개만 유지한다. 삭제 작업은 영상보다 기록을 먼저 지운다.
- `detail(long videoId,Long memberId): VideoDetail`에 `resumeSeconds:number` 추가. 익명·기록 없음·남은 시간 10초 이하는 0, 진행 막대는 원래 저장값을 쓴다. 회원별 캐시 키로 분리한다.

### 에러 케이스

입력 오류 400 INVALID_INPUT. 회원 전용 경로 401 UNAUTHENTICATED. 상세·조회 알림·위치 저장 시 볼 수 없으면 404 VIDEO_NOT_FOUND. 주인은 비공개 포함 조회수 제외, 시청 기록은 유지한다. Redis 장애는 조회수만 포기하고 204다.

### 컴포넌트 Props

`VideoPage()`, `FollowingPage()`, `LivesPage()`, `MyChannelPage()`, `WatchHistoryPage()`. `ChannelVideos({channelId:number})`, `VideoCard({video:VideoItem,channelName?:string,positionSeconds?:number})`. `fetchVideos(filter:VideoFilter):Promise<VideoPage>`, `fetchChannelVideos(channelId:number,offset:number,sort:VideoSort):Promise<VideoPage>`, `fetchFollowingVideos(offset:number):Promise<VideoPage>`, `recordView(id:number,browserId:string):Promise<void>`, `fetchHistory(offset:number):Promise<HistoryPage>`, `savePosition(id:number,seconds:number):Promise<void>`, `removeHistory(id:number):Promise<void>`, `clearHistory():Promise<void>`. 시작·재생 중 30초마다·정지·탐색·이탈 때 위치를 저장한다.

### 제외 범위

검색·태그 필터·추천·라이브 기록과 조회수 부풀리기 추가 방어는 제외한다. 예시 데이터만 제거하고 날짜·길이·수 표시와 테스트는 옮긴다.

## 범위 확인

- 저장 구조: 테이블 `watch_history` 추가, `video`의 인기순 인덱스. Redis 키 `video:view:{동영상ID}:{사람의 해시}`(만료 24시간), 모아 둔 조회수, 1분 회차의 잠금
- API: `POST /api/videos/{id}/views`, `GET /api/videos?categoryId=&sort=&offset=`, `GET /api/me/following/videos?offset=`, `GET /api/me/watch-history?offset=`, `PUT /api/me/watch-history/{videoId}`, `DELETE /api/me/watch-history/{videoId}`, `DELETE /api/me/watch-history` 추가. `GET /api/channels/{id}/videos`에 `sort`, `GET /api/videos/{id}` 응답에 이어 볼 곳 추가
- 고칠 기존 파일: #193에서 만든 조회 서비스와 동영상 화면, #194의 삭제 작업(시청 기록을 먼저 지운다), `SecurityConfig.java`, `infra/nginx/nginx.conf`(첫 묶음 1초 캐시), `ChannelVideos.tsx`, `VideoCard.tsx`, `FollowingPage.tsx`, `LivesPage.tsx`, `MyChannelPage.tsx`, `WatchHistoryPage.tsx`, `CLAUDE.md`(전제 표의 "아직 구현 전"을 뺀다), 관련 테스트. `sampleVideos.ts`·`sampleAccount.ts`·`sampleAccount.test.ts`는 지우고, 날짜·길이·숫자 표시 함수와 그 테스트는 옮긴다
- 기대값을 바꿔도 되는 기존 테스트: `FollowingPage.test.tsx`에서 예시 동영상이 보이기를 기대하는 것

브라우저 번호 공유는 이슈의 “이 이슈에서 정한 것”에 따라 `frontend/src/pages/watchUrl.ts:11`의 기존 함수만 내보낸다. 신규 도메인 코드는 `com.livestream.video`, SQL은 `mapper/video`에 둔다. 마이그레이션 번호는 착수 시 main 기준으로 정한다.

## 테스트 시나리오

### 정상

테스트 1–15

- [x] [정상] `record` — should add exactly three views within one minute when one member starts three times across devices and two guests each start once
- [x] [정상] `record` — should return 204 without counting when the owner plays a public or private video
- [x] [정상] `ChannelVideos` — should show four then eight then nine in place sorted by views with newest first on ties when popular is selected for nine public videos
- [x] [정상] `LivesPage` — should reset pagination and show only matching videos in popularity order when category and sort change
- [x] [정상] `FollowingPage` — should show the newest five on 전체 and all six on 최근 동영상 excluding unfollowed channels when six followed videos exist
- [x] [정상] `MyChannelPage` — should show only my public videos in pages of twenty when my channel has twenty one public and one private video
- [x] [정상] `ChannelVideos` — should show 아직 동영상이 없습니다 in each video section when channel following lives and my channel have no public videos
- [x] [정상] `all` — should separate results by channel category and sort when the cache is warm
- [x] [정상] `WatchHistoryPage` — should show thirty percent and resume at 180 seconds on a second device when a member watched three minutes of a ten minute video
- [x] [정상] `save` — should move the existing video to the front without duplicates when two devices save the same video in sequence
- [x] [정상] `list` — should hide a private video then restore its position when visibility toggles off and on
- [x] [정상] `delete` — should erase all related history before removing the video when deletion finishes
- [x] [정상] `remove` — should erase only the callers one position then all remaining positions and restart playback when two members share the same videos
- [x] [정상] `VideoPage` — should send one view and save on start at thirty seconds but not twenty nine on pause seek and exit when a member plays a video
- [x] [정상] `save` — should keep owner playback in history without counting a view when the channel owner watches

### 경계

테스트 16–26

- [x] [경계] `flush` — should apply the accumulated delta only once when both apps drain the same minute concurrently
- [x] [경계] `record` — should retain only video specific digests through second 86399 then expire and count again at 86400 when a member or guest replays
- [x] [경계] `record` — should accept a valid twenty two character browser number when a guest starts playback
- [x] [경계] `all` — should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp
- [x] [경계] `all` — should hit the app once before one second and again on expiry when identical first pages are requested through nginx on both public routes
- [x] [경계] `detail` — should resume at 589 seconds but restart at 590 and keep the actual progress bar when a 600 second video has eleven or ten seconds left
- [x] [경계] `save` — should keep all one hundred then evict only the oldest including hidden records when item one hundred and one arrives
- [x] [경계] `clear` — should return 204 for both deletes when the record or entire history is already absent
- [x] [경계] `save` — should accept zero and 600 and clamp 601 and 700 to 600 when duration is 600 seconds
- [x] [경계] `save` — should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit
- [x] [경계] `list` — should return only visible items in pages of twenty when twenty one visible records surround a private record

### 예외

테스트 27–36

- [x] [예외] `record` — should return 404 VIDEO_NOT_FOUND when the caller cannot watch the video
- [x] [예외] `record` — should return 400 when the browser number is missing or has 21 or 23 characters or illegal symbols
- [x] [예외] `record` — should return 204 without stopping playback when Redis is unavailable
- [x] [예외] `VideoPage` — should keep playback running when a history save fails
- [x] [예외] `following` — should return 401 when a guest requests followed videos
- [x] [예외] `LivesPage` — should isolate the error and reload only the failed section when each of the four video lists fails in turn
- [x] [예외] `all` — should bypass the cache when invalid unknown duplicate or later page parameters are sent
- [x] [예외] `VideoPage` — should send no guest history and return 401 on direct list save or delete requests when playback is anonymous
- [x] [예외] `save` — should reject minus one with 400 and inaccessible videos with 404 when a member submits a position
- [x] [예외] `WatchHistoryPage` — should hide the previous account history and resume position when the active member changes

### 검증 후 추가

- [ ] [경계] `flush` — should drain the next minute when the previous lock was acquired late and both apps enter the next minute on time
- [ ] [경계] `flush` — should leave the next batch pending when a second drain runs in the same minute and apply each batch exactly once
- [ ] [정상] `channel` — should return the most viewed first then the most recently published on ties when publication dates run opposite to ids
- [ ] [경계] `LivesPage` — should retain all twenty titles and append only the twenty first when the next page arrives
- [ ] [경계] `save` — should block a second save for a distinct video until the first transaction releases the member row at the history limit
- [ ] [예외] `save` — should reject a duplicate member and video pair on direct insert with pk_watch_history
- [ ] [예외] `delete` — should reject direct video deletion with fk_watch_history_video while either members history remains

### 리뷰 후 추가

- [ ] [예외] `VideoPage` — should keep the final seek position when the pause save is held until after the seek and exit saves can finish
- [ ] [예외] `save` — should preserve the second members position when the session switches in another tab before the first players timer fires with its original member still cached
- [ ] [예외] `WatchHistoryPage` — should hide all previous titles and progress when both member and history refetches return 401 after the initial history has loaded
- [ ] [예외] `MyChannelPage` — should retry the channel lookup and show its videos when the first channel request fails with 503 before a video list can load

### 재리뷰 후 추가

- [ ] [예외] `WatchHistoryPage` — should keep the video deleted when the pause save commits but its response is held through a seek and navigation to history and released after the delete request starts

## 기존 구현으로 이미 동작하는 시나리오

최초 36개는 없음. 검증 후 추가 중 38~43번은 기존 구현의 동작을 검증한다. 37번은 이전 분 잠금이 살아 있어도 새 회차를 실행해야 하는 결함 재현이다.

## 기대값이 바뀌는 기존 테스트

- `frontend/src/pages/VideoPage.test.tsx`의 기존 채널 목록 테스트 두 개는 다음 조회의 인자에 기본 정렬 `latest`를 추가한다. 21개 재생 목록 테스트는 정렬 버튼 부재 대신 최신순·인기순 표시를 확인한다(AC 4). 4→8→20→21개와 링크 검증은 유지한다.

frontend/src/pages/FollowingPage.test.tsx:94–104는 영역 순서만 검사한다. 예시 제목을 직접 단언하지 않으므로 순서는 유지한다. sampleAccount.test.ts:5의 날짜 단언도 표시 함수와 함께 옮긴다.

## 준비 코드만 바뀌는 기존 테스트

frontend/src/pages/FollowingPage.test.tsx:94에 팔로잉 영상 응답을 준비한다. #193 채널 목록 조회 테스트에는 기본 정렬 latest, 상세 응답에는 resumeSeconds를 추가한다. 선행 코드의 줄 번호는 Red 전에 확인한다.

## AC 대조

AC는 GitHub 순서다. 테스트 번호는 위 체크박스의 문서 순서(1부터)다. AC의 예시값은 그대로 재현한다. 시간은 제어 가능한 시계로, 경합은 두 실행이 같은 지점에 도달했는지 확인한 뒤 검증한다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. Given 공개 동영상, When 같은 회원이 24시간 안에 세 번, 비로그인 브라우저 두 개가 한 번씩 재생한다, Then 조회수는 1분 안에 3 는다. 앱 두 대가 1분 회차를 함께 돌아도 두 번 더하지 않는다. 채널 주인이 본 것은 204이고 세지 않으며, 볼 수 없는 동영상이면 404다 | 테스트 | 1, 2, 16, 27 |
| 2. Given 조회를 센 뒤, When Redis 키를 본다, Then 회원 번호와 브라우저 번호가 그대로 남아 있지 않고 24시간 안에 사라진다. 번호의 모양이 틀리면 400이다 | 테스트 | 17, 18, 28 |
| 3. Given Redis가 멈췄거나 시청 기록 저장이 실패한다, When 동영상을 본다, Then 조회 알림은 204이고 재생은 끊기지 않는다 | 테스트 | 29, 30 |
| 4. Given 동영상이 9개인 채널, When 채널 페이지를 연다, Then 4개가 보이고 "더보기"에 8개, "전체보기"에 9개가 보인다. 인기순은 조회수가 많은 순이고 같으면 최신순이다 | 테스트 | 3 |
| 5. Given 공개 동영상 21개, When 전체 방송 > 동영상 탭을 열고 더 본다, Then 20개와 1개로 나뉘어 겹치지 않게 보이고, 카테고리로 거르고 인기순으로 볼 수 있다 | 테스트 | 4, 19 |
| 6. Given 팔로우한 채널의 동영상 6개, When 팔로잉 화면을 연다, Then 전체 탭에 최신 5개, 최근 동영상 탭에 6개가 보인다. 팔로우하지 않은 채널의 것은 보이지 않고 비로그인이면 401이다 | 테스트 | 5, 31 |
| 7. Given 내 채널, When 동영상 탭을 연다, Then 내 채널의 공개 동영상이 20개씩 보인다. 동영상이 없으면 네 화면 모두 "아직 동영상이 없습니다"가 보이고, 조회에 실패하면 그 칸만 실패를 알리고 다시 시도할 수 있다 | 테스트 | 6, 7, 32 |
| 8. Given 같은 목록 주소, When 1초 안에 여러 번 부른다, Then 앱은 한 번만 불리고, 정렬이나 카테고리가 다르면 응답이 섞이지 않는다. 정해지지 않은 값이 든 주소는 담지 않는다 | 테스트 | 8, 20, 33 |
| 9. Given 회원이 10분 영상을 3분까지 봤다, When 다른 기기에서 최근 시청 영상을 열고 누른다, Then 카드에 30% 막대가 보이고 3분 근처부터 재생된다. 끝까지 10초 남기고 본 동영상은 처음부터, 11초 남기고 본 것은 보던 곳부터 재생된다 | 테스트 | 9, 21 |
| 10. Given 시청 기록이 100개인 회원, When 새 동영상을 본다, Then 가장 오래전에 본 것이 지워지고 100개가 남는다. 이미 본 동영상을 다시 보면 맨 앞으로 오고 한 번만 나온다 | 테스트 | 10, 22 |
| 11. Given 시청 기록에 있는 동영상, When 비공개로 바뀐다, Then 목록에서 빠지고 다시 공개되면 보던 곳과 함께 돌아온다. 동영상이 지워지면 기록도 지워진다 | 테스트 | 11, 12 |
| 12. Given 두 회원의 시청 기록, When 한 회원이 하나를 지우거나 모두 지운다, Then 그 회원의 목록에서만 사라지고 그 동영상은 처음부터 재생된다. 없는 것을 지워도 204이고, 비로그인이면 401이며 재생 중 기록을 보내지 않는다 | 테스트 | 13, 23, 34 |
| 13. Given 길이가 600초인 동영상, When 보던 곳을 -1, 700으로 보낸다, Then 앞은 400, 뒤는 600으로 저장된다. 볼 수 없는 동영상이면 404다 | 테스트 | 24, 35 |

**커버리지:** AC 13개 / 시나리오 36개 / 미커버 0개 / 테스트 아닌 확인 0개 (설계 기준, 실행 전)

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 계정 전환 시 기록 노출 | 시나리오 | [예외] `WatchHistoryPage` — should hide the previous account history and resume position when the active member changes |
| 동시 저장으로 100건 초과 | 시나리오 | [경계] `save` — should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit |
| 저장 시점 누락 | 시나리오 | [정상] `VideoPage` — should send one view and save on start at thirty seconds but not twenty nine on pause seek and exit when a member plays a video |
| 주인 기록 누락 | 시나리오 | [정상] `save` — should keep owner playback in history without counting a view when the channel owner watches |
| 비공개 항목 때문에 페이지 누락 | 시나리오 | [경계] `list` — should return only visible items in pages of twenty when twenty one visible records surround a private record |

위 위험은 AC에 보강할 항목이다. 근거는 PRD와 사양 12절이다.

## Red 기록

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

### Gradle 종료 코드 1 (38개 중 24개 실패)
- 1. should add exactly three views within one minute when one member starts three times across devices and two guests each start once — 응답 상태 단언 실패
- 2. should return 204 without counting when the owner plays a public or private video — 응답 상태 단언 실패
- 15. should keep owner playback in history without counting a view when the channel owner watches — 응답 상태 단언 실패
- 18. should accept a valid twenty two character browser number when a guest starts playback — 응답 상태 단언 실패
- 23. should return 204 for both deletes when the record or entire history is already absent — 응답 상태 단언 실패
- 27. should return 404 VIDEO_NOT_FOUND when the caller cannot watch the video — 응답 상태 단언 실패
- 28. should return 400 when the browser number is missing or has 21 or 23 characters or illegal symbols — 응답 상태 단언 실패
- 29. should return 204 without stopping playback when Redis is unavailable — 응답 상태 단언 실패
- 35. should reject minus one with 400 and inaccessible videos with 404 when a member submits a position — 응답 상태 단언 실패
- 19. should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp — 목록 응답 단언 실패
- 31. should return 401 when a guest requests followed videos — 목록 응답 단언 실패
- 8. should separate results by channel category and sort when the cache is warm — nginx 캐시 응답 단언 실패
- 20. should hit the app once before one second and again on expiry when identical first pages are requested through nginx on both public routes — nginx 캐시 응답 단언 실패
- 33. should bypass the cache when invalid unknown duplicate or later page parameters are sent — nginx 캐시 응답 단언 실패
- 10. should move the existing video to the front without duplicates when two devices save the same video in sequence — 미구현 예외
- 11. should hide a private video then restore its position when visibility toggles off and on — 미구현 예외
- 12. should erase all related history before removing the video when deletion finishes — 미구현 예외
- 13. should erase only the callers one position then all remaining positions and restart playback when two members share the same videos — 미구현 예외
- 16. should apply the accumulated delta only once when both apps drain the same minute concurrently — 미구현 예외
- 17. should retain only video specific digests through second 86399 then expire and count again at 86400 when a member or guest replays — 미구현 예외
- 22. should keep all one hundred then evict only the oldest including hidden records when item one hundred and one arrives — 미구현 예외
- 24. should accept zero and 600 and clamp 601 and 700 to 600 when duration is 600 seconds — 미구현 예외
- 25. should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit — 미구현 예외
- 26. should return only visible items in pages of twenty when twenty one visible records surround a private record — 미구현 예외

### Vitest 종료 코드 1 (37개 중 14개 실패)
- 3. should show four then eight then nine in place sorted by views with newest first on ties when popular is selected for nine public videos — 화면 요소 단언 실패
- 4. should reset pagination and show only matching videos in popularity order when category and sort change — 화면 요소 단언 실패
- 5. should show the newest five on 전체 and all six on 최근 동영상 excluding unfollowed channels when six followed videos exist — 화면 요소 단언 실패
- 6. should show only my public videos in pages of twenty when my channel has twenty one public and one private video — 화면 요소 단언 실패
- 7. should show 아직 동영상이 없습니다 in each video section when channel following lives and my channel have no public videos — 화면 요소 단언 실패
- 9. should show thirty percent and resume at 180 seconds on a second device when a member watched three minutes of a ten minute video — 화면 요소 단언 실패
- 21. should resume at 589 seconds but restart at 590 and keep the actual progress bar when a 600 second video has eleven or ten seconds left — 화면 요소 단언 실패
- 32. should isolate the error and reload only the failed section when each of the four video lists fails in turn — 화면 요소 단언 실패
- 36. should hide the previous account history and resume position when the active member changes — 화면 요소 단언 실패
- 14. should send one view and save on start at thirty seconds but not twenty nine on pause seek and exit when a member plays a video — 재생 알림·기록 호출 단언 실패
- 30. should keep playback running when a history save fails — 재생 알림·기록 호출 단언 실패
- 34. should send no guest history and return 401 on direct list save or delete requests when playback is anonymous — 재생 알림·기록 호출 단언 실패
- 기존 채널 테스트 2개는 최신순 인자와 정렬 버튼이 없어 실패했다.

`check-scenarios.mjs 195 main`에서 시나리오 36개, 추가 테스트 36개, 불일치 0개를 확인했다.

## Green 기록

- 동영상·nginx·보안 설정 Gradle 115개, 화면 Vitest 136개 통과. 실패·건너뜀 0개. 시나리오 36개, 수집 36개, 불일치 0개. Green 테스트 변경 검사 종료 0. 커버리지 명령은 설정이 비어 있어 실행하지 않았다.
- API 두 대와 nginx를 다시 빌드했다. 앱 시작 전 502였고 기동 후 공개 목록 두 경로는 200 MISS → HIT, 다음 페이지 200 BYPASS, 잘못된 정렬 400 BYPASS, 비로그인 팔로잉·시청 기록 401, 없는 영상 상세와 조회수 알림 404였다. Flyway V38·V39 적용을 확인했다.
- Oracle Free 23.26.4 격리 스키마에서 영상 50,000행(공개 37,500행), 회원별 기록 100행씩 총 100,000행을 넣고 통계를 갱신했다. 첫 21개 ID를 읽는 쿼리로 한 번 예열하고 SQL*Plus 5회 중앙값을 비교했다. 시간 해상도는 10ms다. 원본은 `backend/build/video195-plan.log`에 있다.

| 쿼리 | 이전 계획 | 이후 계획 | 이전 시간 | 이후 시간 | 실제 행 수 |
| --- | --- | --- | --- | --- | --- |
| 공개 인기순 | TABLE ACCESS FULL | INDEX RANGE SCAN DESCENDING IX_VIDEO_POPULAR | 10ms | 10ms 미만 | 37,500 → 21 |
| 회원 42의 공개 기록 | PK_WATCH_HISTORY 범위 조회와 IX_VIDEO_POPULAR 전체 조회 | INDEX RANGE SCAN DESCENDING IX_WATCH_HISTORY_RECENT | 10ms 미만 | 10ms 미만 | 기록 100 → 28 |

### 준비 코드 수정

- `VideoDiscoveryTest.java:68` 시청 기록을 영상보다 먼저 정리해 외래 키 오류를 해결했다. 240줄의 ID 준비는 JSONPath와 같은 정수 타입을 쓴다. 실제 ID가 모두 일치해도 목록 타입 변환으로 null이 나와 기존 저장소의 `contains`로 순서와 개수를 그대로 비교한다.
- `VideoPage.test.tsx:41` 조회 알림의 모의 응답을 추가했다. `WatchHistoryPage.test.tsx:12,38` 팔로우 상태 응답을 넣고 계정 전환 뒤 재생기를 기다린다. `VideoDiscovery.test.tsx:92,121`에 화면별 React 키를 지정했다.
- `sampleAccount.test.ts`의 날짜 검증을 `videoFormat.test.ts`로 옮겼다.

### 장치에 기대는 테스트

- should add exactly three views within one minute when one member starts three times across devices and two guests each start once — `VideoViewService.java:22`의 NX.
- should retain only video specific digests through second 86399 then expire and count again at 86400 when a member or guest replays — `VideoViewService.java:22`의 86400초 만료.
- should apply the accumulated delta only once when both apps drain the same minute concurrently — `VideoViewService.java:28–30`의 회차 잠금과 원자적 읽기·삭제.
- should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit — `WatchHistoryService.java:21`의 회원 행 잠금과 `V39__watch_history.sql`의 기본 키.
- should erase all related history before removing the video when deletion finishes — `VideoCleanup.java`의 기록 삭제와 `V39__watch_history.sql`의 영상 외래 키.
- should hit the app once before one second and again on expiry when identical first pages are requested through nginx on both public routes — `infra/nginx/nginx.conf`의 공개 목록 캐시.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 공개 동영상, When 같은 회원이 24시간 안에 세 번, 비로그인 브라우저 두 개가 한 번씩 재생한다, Then 조회수는 1분 안에 3 는다. 앱 두 대가 1분 회차를 함께 돌아도 두 번 더하지 않는다. 채널 주인이 본 것은 204이고 세지 않으며, 볼 수 없는 동영상이면 404다

⚠️ 부분 충족
- 테스트: `should add exactly three views within one minute when one member starts three times across devices and two guests each start once` (VideoDiscoveryTest.java:137), `should return 204 without counting when the owner plays a public or private video` (VideoDiscoveryTest.java:148), `should apply the accumulated delta only once when both apps drain the same minute concurrently` (VideoDiscoveryTest.java:228), `should return 404 VIDEO_NOT_FOUND when the caller cannot watch the video` (VideoDiscoveryTest.java:196)
- 구현: VideoController.java:31–35, VideoViewService.java:21–32,42–49,65–71, VideoScheduler.java:41–43, VideoMapper.xml:280–286
- 근거: 회원 재생 세 번과 비회원 두 명을 합쳐 3회, 주인은 공개·비공개 모두 204 및 0회, 비공개 접근은 404를 확인했다. NX 제거 시 5회, 주인 제외 제거 시 1회, 접근 제한 제거 시 204였다. 두 작업이 함께 실행되면 2회이고 잠금과 삭제를 함께 빼면 4회였다. 각각 하나만 제거하면 통과했다. 60초짜리 공통 잠금이 분 경계보다 늦게 잡히면 다음 분의 두 호출 모두 건너뛸 수 있다. 테스트는 직접 flush를 호출해 이 시점과 연속 회차를 확인하지 않는다.

### AC 2 — Given 조회를 센 뒤, When Redis 키를 본다, Then 회원 번호와 브라우저 번호가 그대로 남아 있지 않고 24시간 안에 사라진다. 번호의 모양이 틀리면 400이다

✅ 충족
- 테스트: `should retain only video specific digests through second 86399 then expire and count again at 86400 when a member or guest replays` (VideoDiscoveryTest.java:159), `should accept a valid twenty two character browser number when a guest starts playback` (VideoDiscoveryTest.java:188), `should return 400 when the browser number is missing or has 21 or 23 characters or illegal symbols` (VideoDiscoveryTest.java:206)
- 구현: VideoViewService.java:22,46–49,56–59, VideoController.java:29
- 근거: Redis에서 영상마다 서로 다른 64자리 해시 두 개와 남은 수명 86,399,000~86,400,000ms를 확인했다. 만료를 1초 앞으로 당긴 뒤 재생해 만료 직전 중복을 거르고 만료 후 4회가 됨을 확인했다. 21·23자, 누락, 금지 문자는 400이고 22자는 204였다. 만료를 86,399초로 줄이거나 영상 번호를 해시 입력에서 빼거나 21~23자로 넓히면 실패했다.

### AC 3 — Given Redis가 멈췄거나 시청 기록 저장이 실패한다, When 동영상을 본다, Then 조회 알림은 204이고 재생은 끊기지 않는다

✅ 충족
- 테스트: `should return 204 without stopping playback when Redis is unavailable` (VideoDiscoveryTest.java:216), `should keep playback running when a history save fails` (WatchHistoryPage.test.tsx:131)
- 구현: VideoViewService.java:48–53, VideoController.java:31–35, VideoPage.tsx:36–40,86–99
- 근거: Redis 연결 오류를 주입한 요청은 204였다. 저장 실패 후에도 같은 영상 요소가 남고 경고가 없으며 일시정지 때 195초를 다시 전송했다. 재생 화면은 두 요청의 실패를 별도로 처리한다.

### AC 4 — Given 동영상이 9개인 채널, When 채널 페이지를 연다, Then 4개가 보이고 "더보기"에 8개, "전체보기"에 9개가 보인다. 인기순은 조회수가 많은 순이고 같으면 최신순이다

⚠️ 부분 충족
- 테스트: `should show four then eight then nine in place sorted by views with newest first on ties when popular is selected for nine public videos` (VideoDiscovery.test.tsx:75)
- 구현: ChannelVideos.tsx:31–55,68–71,81–95, videos.ts:53–54, VideoController.java:50–53, VideoMapper.xml:288–300
- 근거: 인기순 요청과 4→8→9개 제목을 확인했다. 응답이 미리 정렬돼 있고 공개일이 전부 같다. 실제 쿼리는 조회수·공개일·번호 내림차순이지만, 채널의 인기순 요청에서 조회수 우선과 동률일 때 공개일 우선을 검증할 데이터가 없다. 전체 목록의 인기순 테스트는 첫 영상만 검사한다.

### AC 5 — Given 공개 동영상 21개, When 전체 방송 > 동영상 탭을 열고 더 본다, Then 20개와 1개로 나뉘어 겹치지 않게 보이고, 카테고리로 거르고 인기순으로 볼 수 있다

⚠️ 부분 충족
- 테스트: `should reset pagination and show only matching videos in popularity order when category and sort change` (VideoDiscovery.test.tsx:102), `should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp` (VideoDiscoveryTest.java:240)
- 구현: LivesPage.tsx:194–213, ChannelVideos.tsx:33–45, VideoQueryService.java:20–23,41, VideoMapper.xml:288–296
- 근거: 실제 API에서 20개와 1개 번호를 순서대로 대조해 중복, 비공개 및 다른 카테고리 제외를 확인했다. 화면은 필터와 정렬을 바꾸면 첫 페이지로 돌아간다. 더보기 직후 영상1이 나타나는지만 확인해 앞의 20개가 사라지거나 중복돼도 통과할 수 있다.

### AC 6 — Given 팔로우한 채널의 동영상 6개, When 팔로잉 화면을 연다, Then 전체 탭에 최신 5개, 최근 동영상 탭에 6개가 보인다. 팔로우하지 않은 채널의 것은 보이지 않고 비로그인이면 401이다

✅ 충족
- 테스트: `should show the newest five on 전체 and all six on 최근 동영상 excluding unfollowed channels when six followed videos exist` (VideoDiscovery.test.tsx:141), `should return 401 when a guest requests followed videos` (VideoDiscoveryTest.java:263), `should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp` (VideoDiscoveryTest.java:240)
- 구현: FollowingPage.tsx:27,132–137, SecurityConfig.java:75, VideoMapper.xml:301–304
- 근거: 전체 탭의 최신 5개와 최근 동영상의 6개 제목을 대조했다. 실제 API에서 팔로우하지 않은 채널의 인기 영상과 비공개 영상을 제외한 번호 목록, 비로그인 401을 확인했다.

### AC 7 — Given 내 채널, When 동영상 탭을 연다, Then 내 채널의 공개 동영상이 20개씩 보인다. 동영상이 없으면 네 화면 모두 "아직 동영상이 없습니다"가 보이고, 조회에 실패하면 그 칸만 실패를 알리고 다시 시도할 수 있다

✅ 충족
- 테스트: `should show only my public videos in pages of twenty when my channel has twenty one public and one private video` (VideoDiscovery.test.tsx:154), `should show 아직 동영상이 없습니다 in each video section when channel following lives and my channel have no public videos` (VideoDiscovery.test.tsx:91), `should isolate the error and reload only the failed section when each of the four video lists fails in turn` (VideoDiscovery.test.tsx:119)
- 구현: MyChannelPage.tsx:106–112, ChannelVideos.tsx:33–71, VideoMapper.xml:297–300, FollowingPage.tsx:164–165
- 근거: 내 채널 7의 시작 위치 0과 20, 화면의 20개와 21개를 확인했다. 공개 조건은 기존 채널 조회 테스트 StudioVideoServiceTest.java:364–367에서도 확인했다. 네 화면에서 빈 문구와 오류 후 재시도를 확인했고 팔로잉의 라이브 영역과 내 채널 이름이 유지됐다.

### AC 8 — Given 같은 목록 주소, When 1초 안에 여러 번 부른다, Then 앱은 한 번만 불리고, 정렬이나 카테고리가 다르면 응답이 섞이지 않는다. 정해지지 않은 값이 든 주소는 담지 않는다

✅ 충족
- 테스트: `should separate results by channel category and sort when the cache is warm` (NginxChannelCacheTest.java:214), `should hit the app once before one second and again on expiry when identical first pages are requested through nginx on both public routes` (NginxChannelCacheTest.java:228), `should bypass the cache when invalid unknown duplicate or later page parameters are sent` (NginxChannelCacheTest.java:242)
- 구현: infra/nginx/nginx.conf:53–64,219–231
- 근거: 실제 nginx에서 두 공개 주소의 연속 호출은 각각 앱에 한 번 도달했다. nginx의 초 단위 시계로 저장 시각의 초 +2에 다시 요청하면 두 번째 호출이 발생했다. 정렬·카테고리·채널을 바꾼 응답을 각각 구분했고 미등록·중복·잘못된 값과 다음 페이지는 매번 호출했다. 공개 목록 캐시를 끄면 두 응답이 달라져 실패했다.

### AC 9 — Given 회원이 10분 영상을 3분까지 봤다, When 다른 기기에서 최근 시청 영상을 열고 누른다, Then 카드에 30% 막대가 보이고 3분 근처부터 재생된다. 끝까지 10초 남기고 본 동영상은 처음부터, 11초 남기고 본 것은 보던 곳부터 재생된다

✅ 충족
- 테스트: `should show thirty percent and resume at 180 seconds on a second device when a member watched three minutes of a ten minute video` (WatchHistoryPage.test.tsx:65), `should resume at 589 seconds but restart at 590 and keep the actual progress bar when a 600 second video has eleven or ten seconds left` (WatchHistoryPage.test.tsx:73), `should accept zero and 600 and clamp 601 and 700 to 600 when duration is 600 seconds` (VideoDiscoveryTest.java:335)
- 구현: VideoMapper.xml:306–311, VideoQueryService.java:44–51, VideoCard.tsx:51–53, VideoPage.tsx:83
- 근거: 목록에서 카드를 눌러 30%와 180초를 확인했다. 실제 DB에 589초와 590초를 저장해 상세 응답 589초와 0초를 확인했고 590초는 기록에 남았다. 화면에서도 두 지점의 막대와 재생 위치를 확인했다.

### AC 10 — Given 시청 기록이 100개인 회원, When 새 동영상을 본다, Then 가장 오래전에 본 것이 지워지고 100개가 남는다. 이미 본 동영상을 다시 보면 맨 앞으로 오고 한 번만 나온다

⚠️ 부분 충족
- 테스트: `should move the existing video to the front without duplicates when two devices save the same video in sequence` (VideoDiscoveryTest.java:297), `should keep all one hundred then evict only the oldest including hidden records when item one hundred and one arrives` (VideoDiscoveryTest.java:321), `should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit` (VideoDiscoveryTest.java:354)
- 구현: WatchHistoryService.java:17–25, VideoMapper.xml:241–261, V39__watch_history.sql:6
- 근거: 100개일 때 모두 유지하고 101번째에 가장 오래된 비공개 기록만 지웠다. 다시 본 영상은 한 번만 맨 앞에 나왔다. 101개 유지와 시각 갱신 생략을 각각 잡았다. 회원 잠금과 기본 키를 각각 제거해도 동시 저장 테스트는 통과했다. 같은 영상은 영상 행 잠금으로 직렬화되고 서로 다른 영상은 두 작업의 정리 시점이 겹치는지 확인하지 않는다.

### AC 11 — Given 시청 기록에 있는 동영상, When 비공개로 바뀐다, Then 목록에서 빠지고 다시 공개되면 보던 곳과 함께 돌아온다. 동영상이 지워지면 기록도 지워진다

⚠️ 부분 충족
- 테스트: `should hide a private video then restore its position when visibility toggles off and on` (VideoDiscoveryTest.java:380), `should erase all related history before removing the video when deletion finishes` (VideoDiscoveryTest.java:413)
- 구현: VideoMapper.xml:263–278, VideoCleanup.java:35–43, V39__watch_history.sql:8
- 근거: 비공개 전환 시 목록에서 사라지고 재공개하면 180초가 복구됐다. 삭제 완료 후 영상과 두 회원의 기록이 모두 0건이었다. 공개 조건이나 기록 삭제를 빼면 실패했다. 영상 외래 키를 빼도 정상 삭제는 통과했다. 순서를 뒤집었을 때 DB가 삭제를 막는지는 확인하지 않는다.

### AC 12 — Given 두 회원의 시청 기록, When 한 회원이 하나를 지우거나 모두 지운다, Then 그 회원의 목록에서만 사라지고 그 동영상은 처음부터 재생된다. 없는 것을 지워도 204이고, 비로그인이면 401이며 재생 중 기록을 보내지 않는다

✅ 충족
- 테스트: `should erase only the callers one position then all remaining positions and restart playback when two members share the same videos` (VideoDiscoveryTest.java:429), `should return 204 for both deletes when the record or entire history is already absent` (VideoDiscoveryTest.java:449), `should send no guest history and return 401 on direct list save or delete requests when playback is anonymous` (WatchHistoryPage.test.tsx:144), `should return 401 when a guest requests followed videos` (VideoDiscoveryTest.java:263)
- 구현: WatchHistoryController.java:20–43, VideoMapper.xml:270–275, VideoPage.tsx:36–40, WatchHistoryPage.tsx:26–28,37,50, SecurityConfig.java:75
- 근거: 한 회원의 한 건 삭제 후 재생 위치 0, 다른 회원의 123초 유지, 전체 삭제 후 다른 회원의 두 건 유지를 확인했다. 없는 기록도 각각 204이고 비로그인 요청은 401이다. 비회원 재생 시 조회 알림만 보냈다. 단건 또는 전체 삭제에서 회원 조건을 빼면 실패했다.

### AC 13 — Given 길이가 600초인 동영상, When 보던 곳을 -1, 700으로 보낸다, Then 앞은 400, 뒤는 600으로 저장된다. 볼 수 없는 동영상이면 404다

✅ 충족
- 테스트: `should accept zero and 600 and clamp 601 and 700 to 600 when duration is 600 seconds` (VideoDiscoveryTest.java:335), `should reject minus one with 400 and inaccessible videos with 404 when a member submits a position` (VideoDiscoveryTest.java:366)
- 구현: WatchHistoryController.java:20,27–31, WatchHistoryService.java:17–25, VideoMapper.xml:244–255
- 근거: -1은 400, 0과 600은 그대로, 601과 700은 600으로 저장됐다. 비공개 영상은 404이고 기록이 비었다. 요청 검증과 서비스 검증을 함께 약화하면 DB 제약 예외가 발생했다. 상한을 빼면 601이 저장되고 접근 제한을 빼면 204였다.

### 요약

AC 13개 중 — ✅ 8 / ⚠️ 5 / ❌ 0

### 추가 시나리오 제안

- [ ] [경계] `flush` — should drain the next minute when the previous lock was acquired late and both apps enter the next minute on time
- [ ] [경계] `flush` — should leave the next batch pending when a second drain runs in the same minute and apply each batch exactly once
- [ ] [정상] `channel` — should return the most viewed first then the most recently published on ties when publication dates run opposite to ids
- [ ] [경계] `LivesPage` — should retain all twenty titles and append only the twenty first when the next page arrives
- [ ] [경계] `save` — should block a second save for a distinct video until the first transaction releases the member row at the history limit
- [ ] [예외] `save` — should reject a duplicate member and video pair on direct insert with pk_watch_history
- [ ] [예외] `delete` — should reject direct video deletion with fk_watch_history_video while either members history remains

### 가짜 테스트 목록

가짜 테스트는 발견하지 않았다. 지정한 장치를 뺀 뒤에도 통과한 경우와 화면에서 빠진 단언은 위 부분 충족 항목에 기록했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 판정·기록 방법 확인. 이슈 본문과 설정은 전달받은 값 사용.
2. `rg -n "^## |②" C:\tdd-harness\skills\test-scenarios\SKILL.md`, `rg -n "^## |^\| [0-9]" docs/result/scenarios/issue-195.md`, `git status -sb`, `git diff --name-only main...HEAD`, `Get-Date -Format yyyy-MM-dd` → 양쪽 경계, AC 13개, 이슈 브랜치, 변경 파일, 날짜 확인.
3. `Get-Content -Encoding UTF8`과 줄 번호 출력 → 시나리오 42–94행, VideoDiscoveryTest.java, VideoViewService.java, WatchHistoryService.java, V39__watch_history.sql, VideoCleanup.java에서 36개 시나리오와 조회·저장·삭제 경로 확인.
4. `rg -n`으로 TestcontainersConfiguration.java, nginx.conf, NginxChannelCacheTest.java, build.gradle.kts 검색, `Get-ChildItem -Name backend`, `docker ps --format "{{.Image}} {{.Names}}"` → 테스트용 Oracle의 실행별 스키마와 nginx 설정 위치 확인. 샌드박스 내 Docker 조회는 접근 거부되어 Gradle 실행만 샌드박스 밖에서 진행했다.
5. `Get-Content -Encoding UTF8`으로 VideoMapper.xml, `rg -n`으로 Gradle 경로, VideoScheduler.java, VideoController.java, 시나리오 문서 실행 기록 확인. `Get-Command tar.exe` → 매분 실행, SQL 잠금 및 임시 복사 방법 확인.
6. `[System.IO.Directory]::CreateTempSubdirectory('ac195-')`, `New-Item -Type Directory`, `git archive --format=tar --output=<복사본>/src.tar HEAD backend infra/nginx/nginx.conf`, `tar.exe -xf <복사본>/src.tar -C <복사본>` → 샌드박스 밖에서도 접근할 수 있도록 backend/build 아래에 복사본 생성.
7. 복사본에만 변이를 적용하고 각 실행 후 원래 바이트를 복원했다. 공통 명령은 `$env:JAVA_HOME="$HOME/.jdks/liberica-21.0.7"`, `./gradlew.bat test --offline --console=plain --tests '*.메서드명'`이다. 여러 메서드는 `--tests`를 반복했다. `Get-ChildItem build/test-results/test -Filter TEST-*.xml`과 `Get-Content -Raw -Encoding UTF8`으로 실패를 대조했다. 아래는 실행 순서이며 괄호는 변이와 예상 실패 메서드다.
   - NX 제거 countsPeople, 기록 삭제 생략 removesHistory, 전체 삭제 회원 조건 생략 onlyMine, 서비스 음수 조건 완화 rejects, 캐시 비활성화 videoExpiry → 5개 중 4개 실패. rejects만 통과. `Get-Content -Encoding UTF8`으로 WatchHistoryController.java:20 확인.
   - 같은 순서로 각각 단독 실행 → 실패·실패·실패·통과·실패. 요청의 PositiveOrZero도 제거해 서비스 조건 완화와 함께 실행 → rejects 실패.
   - 만료 86,399초 expires, 한도 101개 evictsHidden, 단건 삭제 회원 조건 제거 onlyMine, 번호 21~23자 허용 invalidBrowser → 4개 모두 실패.
   - 주인 제외 생략 ownerExcluded, 회차 잠금 제거 onlyOnce, 상한 제거 clamps, 목록 공개 조건 제거 restores → 4개 중 3개 실패. onlyOnce 통과.
   - 해시에서 영상 번호 제거 expires, 집계 삭제 생략 onlyOnce, 시각 갱신 생략 movesToFront, 저장 접근 제한 제거 rejects → 4개 중 3개 실패. onlyOnce 통과.
   - 기본 키 제거 concurrent, 영상 외래 키 제거 removesHistory → 둘 다 통과.
   - 회원 잠금 제거 concurrent와 조회 접근 제한 제거 cannotWatch → SQL 치환 대상이 두 곳이라 실행 전 중단. 대상 범위를 좁혔다.
   - 위 세 묶음의 변이를 각각 단독 재실행 → ownerExcluded 실패, onlyOnce 통과, clamps 실패, restores 실패, expires 실패, onlyOnce 통과, movesToFront 실패, rejects 실패, concurrent 통과, removesHistory 통과.
   - 회원 잠금과 조회 접근 제한 제거 → 4개 중 cannotWatch만 실패. 잠금과 집계 삭제를 함께 제거 → onlyOnce 실패. 회원 잠금과 조회 접근 제한을 각각 단독 실행 → concurrent 통과, cannotWatch 실패.
8. `git diff --name-only main...HEAD -- backend infra/nginx/nginx.conf` 및 `Get-FileHash` → 복사본과 작업 트리의 20개 파일 일치. `git diff --stat` → 변경 없음. `rg -n`으로 화면 테스트의 요청과 단언 확인.
9. 원본에서 `./gradlew.bat test --offline --console=plain --tests com.livestream.video.VideoDiscoveryTest --tests '*.videoExpiry' --tests '*.videoBypass' --tests '*.separateVideoLists'` → 23개 통과. `npx --no-install vitest run VideoDiscovery.test.tsx WatchHistoryPage.test.tsx --reporter=dot` → 12개 통과.
10. `Get-Content -Encoding UTF8`으로 VideoDiscovery.test.tsx, `rg -n`으로 영상 통합 테스트, 재생·기록 화면, API, 보안 설정과 목록 코드 확인. 화면 경로의 중괄호를 PowerShell이 해석해 검색이 실패해 파일명을 각각 지정해 다시 확인했다.
11. `Get-Content -Encoding UTF8`으로 video.md:179–199, NginxChannelCacheTest.java:181–257, StudioVideoServiceTest.java:355–383, WatchHistoryPage.tsx 확인. `rg -n`으로 캐시, 스케줄러, 페이지 크기, 기록·재생 단언 확인. `git status -sb`, `git diff --check`, `git rev-parse --short HEAD` → 744e1c3, 변이 잔여 없음.
12. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-195.md | Select-Object -Last 6` → 지정 장치 대조. `Resolve-Path`로 임시 복사본 경로 확인 후 `Remove-Item -LiteralPath $dir -Recurse -Force` → 해당 복사본만 정리. 시나리오 48–93행과 AC 115–127행을 추출해 이름·번호 대조.

### 검증 후 추가 Red

- 37번. 00:00:59에 첫 집계 후 00:01:00에 앱 두 개가 같이 실행했다. 기대 조회수 2, 실제 1, 누락 1회. Gradle 27개 중 이 테스트만 실패했다.
- 38~43번은 기존 동작으로 통과했다. 화면 7개 통과. 시나리오 43개와 테스트 43개 일치.
- 준비 코드에서 누락된 assertDoesNotThrow import를 추가했다. Oracle Free의 회원 행 잠금 대기 초과는 예상한 ORA-30006 대신 ORA-00054로 돌아와 실제 오류 코드와 CannotAcquireLockException을 함께 확인한다.

### 검증 후 추가 Green

- 집계 잠금을 UTC 분별 키로 구분했다. 1초 간격으로 분 경계를 넘긴 두 회차에서 조회수 2회, 누락 0회. 같은 분의 재호출은 다음 증가분을 남겼다. Gradle 27개 통과. 화면 7개 통과.
- 장치에 기대는 추가 테스트는 같은 분 중복 집계 방지, 회원 행 잠금, 시청 기록 기본 키·영상 외래 키다.

---

## AC 검증 (재검증 2026-12-28)

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 공개 동영상, When 같은 회원이 24시간 안에 세 번, 비로그인 브라우저 두 개가 한 번씩 재생한다, Then 조회수는 1분 안에 3 는다. 앱 두 대가 1분 회차를 함께 돌아도 두 번 더하지 않는다. 채널 주인이 본 것은 204이고 세지 않으며, 볼 수 없는 동영상이면 404다

✅ 충족
- 테스트: `should add exactly three views within one minute when one member starts three times across devices and two guests each start once`, `should return 204 without counting when the owner plays a public or private video`, `should return 404 VIDEO_NOT_FOUND when the caller cannot watch the video` (VideoDiscoveryTest.java:146, 157, 205).
- 테스트: `should drain the next minute when the previous lock was acquired late and both apps enter the next minute on time`, `should leave the next batch pending when a second drain runs in the same minute and apply each batch exactly once`, `should apply the accumulated delta only once when both apps drain the same minute concurrently` (VideoDiscoveryTest.java:237, 250, 266).
- 구현: VideoController.java:31–35, VideoViewService.java:22–32, 45–52, 68–75, VideoScheduler.java:41–43, VideoMapper.xml:280–286.
- 근거: 회원의 서로 다른 브라우저를 포함한 세 요청과 비회원 두 요청 모두 204이며 집계 후 3이다. 주인은 공개·비공개 모두 204에 0회, 접근 불가 요청은 404에 0회다. 매분 0초에 UTC 분별 키로 잠그고 Redis에서 합계를 읽고 지운다. 59초에 집계해도 다음 분 0초에 두 실행이 합쳐 한 번만 반영한다. 같은 분 0초와 59초의 재호출은 다음 증가분을 남긴다. 회차 잠금을 빼면 59초에 기대값 1이 2가 되어 실패했다. 테스트는 시계를 제어하고 같은 서비스의 두 스레드를 동시에 시작한다.

### AC 4 — Given 동영상이 9개인 채널, When 채널 페이지를 연다, Then 4개가 보이고 "더보기"에 8개, "전체보기"에 9개가 보인다. 인기순은 조회수가 많은 순이고 같으면 최신순이다

✅ 충족
- 테스트: `should show four then eight then nine in place sorted by views with newest first on ties when popular is selected for nine public videos` (VideoDiscovery.test.tsx:75), `should return the most viewed first then the most recently published on ties when publication dates run opposite to ids` (VideoDiscoveryTest.java:278).
- 구현: ChannelPage.tsx:143, ChannelVideos.tsx:31–45, 52, 68–71, 80–95, videos.ts:53–54, VideoController.java:50–53, VideoQueryService.java:26–28, VideoMapper.xml:288–299.
- 근거: 인기순 요청과 클릭마다 제목 전체를 순서대로 대조했다. 실제 채널 API는 6회 영상 뒤에 5회 영상 두 개를 배치하고 ID가 작은 최신 영상을 먼저 반환했다. 공개된 준비 완료 영상을 조회수, 공개일, ID 내림차순으로 조회한다.

### AC 5 — Given 공개 동영상 21개, When 전체 방송 > 동영상 탭을 열고 더 본다, Then 20개와 1개로 나뉘어 겹치지 않게 보이고, 카테고리로 거르고 인기순으로 볼 수 있다

✅ 충족
- 테스트: `should retain all twenty titles and append only the twenty first when the next page arrives`, `should reset pagination and show only matching videos in popularity order when category and sort change` (VideoDiscovery.test.tsx:102, 113), `should return twenty then one unique public videos with stable ties when twenty one videos share the same timestamp` (VideoDiscoveryTest.java:293).
- 구현: LivesPage.tsx:100–113, 194–214, ChannelVideos.tsx:33–45, videos.ts:47–49, VideoController.java:38–42, VideoQueryService.java:20–23, 40–41, VideoMapper.xml:199–202, 288–295.
- 근거: 첫 20개와 마지막 1개를 붙인 21개 제목을 각각 대조했다. 카테고리와 정렬 변경 시 첫 페이지 요청과 화면 순서를 확인했다. 실제 API는 같은 시각의 공개 영상 21개를 ID 순으로 나눠 비공개와 다른 카테고리를 제외했다. 21행을 조회해 20개만 반환하고 남은 항목이 있으면 다음 위치를 20씩 늘린다.

### AC 10 — Given 시청 기록이 100개인 회원, When 새 동영상을 본다, Then 가장 오래전에 본 것이 지워지고 100개가 남는다. 이미 본 동영상을 다시 보면 맨 앞으로 오고 한 번만 나온다

✅ 충족
- 테스트: `should keep all one hundred then evict only the oldest including hidden records when item one hundred and one arrives`, `should move the existing video to the front without duplicates when two devices save the same video in sequence`, `should preserve at most one hundred records and one row per video when concurrent saves meet at the history limit` (VideoDiscoveryTest.java:402, 378, 435).
- 테스트: `should block a second save for a distinct video until the first transaction releases the member row at the history limit`, `should reject a duplicate member and video pair on direct insert with pk_watch_history` (VideoDiscoveryTest.java:350, 368).
- 구현: WatchHistoryService.java:17–25, VideoMapper.xml:241–268, V39__watch_history.sql:6.
- 근거: 100개를 유지하고 101번째 저장 시 비공개인 가장 오래된 기록만 지운다. 재시청하면 한 행만 맨 앞으로 오고 위치가 180초로 바뀐다. 회원 행을 잠근 뒤 같은 트랜잭션에서 저장과 정리를 수행한다. 서로 다른 영상의 두 번째 저장은 첫 거래가 끝나기 전 ORA-00054로 실패하고 이후 재시도하면 성공한다. 회원 잠금 제거 시 이 예외가 사라졌고, 기본 키 제거 시 동일 회원·영상의 직접 삽입이 성공해 각각 실패했다.

### AC 11 — Given 시청 기록에 있는 동영상, When 비공개로 바뀐다, Then 목록에서 빠지고 다시 공개되면 보던 곳과 함께 돌아온다. 동영상이 지워지면 기록도 지워진다

✅ 충족
- 테스트: `should hide a private video then restore its position when visibility toggles off and on`, `should erase all related history before removing the video when deletion finishes`, `should reject direct video deletion with fk_watch_history_video while either members history remains` (VideoDiscoveryTest.java:461, 507, 494).
- 구현: WatchHistoryService.java:28–34, VideoMapper.xml:263–268, 276–278, VideoCleanup.java:35–43, V39__watch_history.sql:8.
- 근거: 공개 조건은 목록에서만 적용해 다시 공개하면 같은 영상의 180초가 돌아온다. 삭제 작업은 한 트랜잭션에서 모든 회원의 기록을 먼저 지운다. 영상과 두 회원의 기록이 모두 0행이다. 두 명 중 한 명의 기록만 남아도 직접 삭제는 영상 외래 키 위반으로 거절된다. 외래 키 제거 시 직접 삭제가 성공해 테스트가 실패했다.

### 요약

AC 5개 중 — ✅ 5 / ⚠️ 0 / ❌ 0

### 추가 시나리오 제안

없음.

### 가짜 테스트 목록

발견하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
2. `rg -n`으로 issue-195.md와 test-scenarios/SKILL.md의 절, `git status --short --branch`, `git diff --stat 744e1c3..HEAD`, `rg --files` → 이슈 브랜치, 추가 테스트 및 분별 잠금 변경 확인.
3. `Get-Content -Encoding UTF8`으로 issue-195.md:92–140, SKILL.md:191–193 확인. `rg -n`으로 VideoDiscoveryTest.java, VideoDiscovery.test.tsx, API 파일 검색 → 시나리오와 메서드 대조.
4. `Get-Content -Encoding UTF8`으로 VideoDiscoveryTest.java:230–315, 335–414, 435–522, VideoViewService.java, WatchHistoryService.java, V39__watch_history.sql 확인 → 네 장치와 단언 확인.
5. `Get-Content -Encoding UTF8`으로 VideoDiscoveryTest.java:1–167, 205–214, TestcontainersConfiguration.java 확인. `Get-ChildItem`으로 Gradle과 JDK 위치, `rg -n`으로 테스트 설정, dev-setup.md와 이전 검증 기록 확인. `docker ps --format '{{.Image}} {{.Names}}'` → 샌드박스 안에서 접근 거부. Gradle은 샌드박스 밖에서 실행했다.
6. `Get-Content -Encoding UTF8`으로 issue-195.md:354–355, `rg -n`으로 VideoScheduler.java, VideoMapper.xml, VideoController.java, VideoCleanup.java 확인 → 실행 주기와 쿼리 대조.
7. `New-Item -ItemType Directory`, `git archive --format=tar --output=<복사본>/src.tar HEAD backend infra/nginx/nginx.conf`, `tar.exe -xf <복사본>/src.tar -C <복사본>` → backend/build 아래 검증용 복사본 생성.
8. 복사본에서 `Get-Content -Raw -Encoding UTF8`과 문자열 치환으로 회차 잠금, 회원 잠금, 기본 키, 영상 외래 키를 함께 제거했다. `$env:JAVA_HOME="$HOME/.jdks/liberica-21.0.7"`, `.\gradlew.bat test --offline --console=plain --tests '*VideoDiscoveryTest*.메서드명'`으로 sameMinute, locksMember, duplicatePair, protectedByHistory를 지정했다. `Get-ChildItem build/test-results/test -Filter TEST-*.xml`과 `Get-Content -Raw -Encoding UTF8`으로 예상한 네 실패를 확인했다. 종료 코드 1. 원래 바이트를 복원했다.
9. `git diff --check`, `git status -sb`, `git rev-parse --short HEAD`, `Get-FileHash` → e396123, 변이 잔여 없음, 세 파일 해시 일치. `Get-Content -Encoding UTF8`으로 VideoDiscovery.test.tsx:1–129, ChannelVideos.tsx, LivesPage.tsx 확인.
10. 복원 후 8번과 같은 Gradle 명령에 nextMinute, onlyOnce, countsPeople, ownerExcluded, cannotWatch, popular, stableOrder, movesToFront, evictsHidden, concurrent, restores, removesHistory를 추가했다. XML 대조 결과 16개 통과, 종료 코드 0.
11. `Get-Content -Encoding UTF8`으로 VideoMapper.xml:241–300, VideoQueryService.java:1–75, VideoCleanup.java:35–50 확인. `rg -n`으로 videos.ts, ChannelVideos 호출부, 최초 검증 기록 대조.
12. frontend에서 `npx vitest run VideoDiscovery.test.tsx -t 'should show four|should retain all twenty|should reset pagination'` → 3개 통과, 4개 선택 제외, 종료 코드 0.
13. `Get-Content -Encoding UTF8`으로 issue-195.md:333–349, 371–385, VideoController.java:29–37, VideoMapper.xml:194–204 확인. `Resolve-Path`로 검증용 복사본 경로를 확인하고 `Remove-Item -LiteralPath $dir -Recurse -Force`로 해당 복사본만 정리했다.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 인기순 인덱스와 시청 기록 테이블·기본 키·외래 키·인덱스 — V38__video_popular.sql, V39__watch_history.sql
- ✅ 영상별 24시간 중복 방지·조회수 누적·분별 잠금과 집계 — VideoViewService.java, VideoScheduler.java, VideoMapper.java, VideoMapper.xml
- ✅ POST /api/videos/{id}/views, GET /api/videos, GET /api/me/following/videos — VideoController.java, SecurityConfig.java, VideoQueryService.java, VideoFilter.java, VideoSort.java, VideoMapper.java, VideoMapper.xml
- ✅ GET /api/channels/{id}/videos 정렬과 GET /api/videos/{id} 이어 볼 곳 — VideoController.java, VideoDetail.java, VideoQueryService.java, VideoMapper.java, VideoMapper.xml
- ✅ GET·DELETE /api/me/watch-history, PUT·DELETE /api/me/watch-history/{videoId} — WatchHistoryController.java, WatchHistoryService.java, HistoryItem.java, HistoryPage.java, VideoMapper.java, VideoMapper.xml
- ✅ 동영상보다 먼저 기록 삭제 — VideoCleanup.java, VideoMapper.java, VideoMapper.xml
- ✅ 공개 목록 첫 묶음 캐시 — infra/nginx/nginx.conf
- ✅ 전제 표에서 #195 구현 전 표시 삭제 — CLAUDE.md
- ✅ 목록·정렬·진행률·재생·기록 삭제와 API 호출 — frontend/src/api/videos.ts, ChannelVideos.tsx, ChannelVideos.module.css, VideoCard.tsx, VideoCard.module.css, VideoPage.tsx, FollowingPage.tsx, LivesPage.tsx, MyChannelPage.tsx, WatchHistoryPage.tsx, AccountPages.module.css
- ✅ 기존 브라우저 번호 함수 공유 — watchUrl.ts
- ✅ 예시 삭제·날짜와 길이 및 숫자 표시 함수 이동·사용처 import 변경 — sampleVideos.ts, sampleAccount.ts, videoFormat.ts, StudioVideosPage.tsx
- ✅ 기존 단언·입력·테스트 이름 유지, 목록 캐시 사례만 추가 — NginxChannelCacheTest.java
- ✅ 팔로잉 영상 모의 응답만 추가, 영역 순서 단언 유지 — FollowingPage.test.tsx
- ✅ 승인된 latest 인자 두 곳과 정렬 버튼 단언 변경, 조회 알림 모의 응답과 이어 볼 곳 준비 — VideoPage.test.tsx
- ✅ 날짜 단언 유지, import만 변경 — sampleAccount.test.ts → videoFormat.test.ts
- ✅ 최초 Red 이후 정리 순서와 정수 ID 타입 변경, contains로 동일한 ID 순서·개수 검사, 37~39·41~43 추가 — VideoDiscoveryTest.java
- ✅ 화면별 키 지정과 40번 추가, 기존 단언 유지 — VideoDiscovery.test.tsx
- ✅ 팔로우 모의 응답과 재생기 대기만 추가, 기존 단언 유지 — WatchHistoryPage.test.tsx

### 🔴 1 — 한 기기에서 늦은 저장이 마지막 탐색 위치를 덮는다

- 위치: `frontend/src/pages/VideoPage.tsx:36`, `frontend/src/api/videos.ts:75`, `backend/src/main/resources/mapper/video/VideoMapper.xml:249`
- 상황: 180초에서 정지한 뒤 300초로 옮기고 화면을 떠난다. 정지 요청이 지연돼 300초 저장을 마친 뒤 180초 요청이 도착하면 다음 재생은 180초에서 시작한다.
- 근거: 정지·탐색·이탈이 각각 독립된 PUT을 보낸다. 회원 행 잠금은 도착한 트랜잭션만 직렬화하고 MERGE는 도착 순서대로 위치와 시각을 덮는다. 사양 12절에서 나중에 저장한 기기를 우선하는 규칙은 두 기기에서 함께 보는 경우다. 같은 재생에서 보낸 위치는 순서를 보장하고 뒤로 탐색하는 경우도 허용한다.
- 제안 시나리오: - [ ] [예외] `VideoPage` — should keep the final seek position when the pause save is held until after the seek and exit saves can finish

### 🔴 2 — 다른 탭에서 계정을 바꾸면 이전 재생이 새 회원의 기록을 덮는다

- 위치: `frontend/src/pages/VideoPage.tsx:36`, `frontend/src/api/videos.ts:75`, `backend/src/main/java/com/livestream/video/WatchHistoryController.java:29`
- 상황: A가 공개 영상을 재생하는 탭을 둔 채 다른 탭에서 로그아웃하고 B로 로그인한다. 첫 탭의 회원 조회가 갱신되기 전 30초 저장이 실행되면 A의 210초가 B의 기존 60초를 덮는다.
- 근거: 첫 탭은 재생 당시의 회원과 그 탭에 남은 캐시만 비교한다. 로그인 시 초기화는 해당 탭의 QueryClient에만 적용된다. 요청에는 위치만 있고 브라우저는 현재 쿠키를 보내므로 서버는 B의 행을 수정한다. 재생을 연 회원과 현재 인증 주체가 일치하는지 쓰기 전에 확인한다.
- 제안 시나리오: - [ ] [예외] `save` — should preserve the second members position when the session switches in another tab before the first players timer fires with its original member still cached

### 🔴 3 — 회원 조회가 401로 바뀌어도 이전 회원의 시청 목록이 보인다

- 위치: `frontend/src/pages/WatchHistoryPage.tsx:10`, `frontend/src/pages/WatchHistoryPage.tsx:45`
- 상황: A의 시청 목록을 열고 다른 탭에서 로그아웃한 뒤 첫 탭으로 돌아온다. 회원과 기록 재조회가 모두 401로 끝나도 A가 본 제목과 진행률이 남는다.
- 근거: 기존 데이터가 있는 재조회 실패는 오류와 이전 데이터를 함께 남긴다. 회원 조회는 데이터 존재 여부만 검사하고 목록은 오류 표시와 별개로 기존 카드를 그린다. 401이면 이전 회원의 기록을 숨기고 로그인 화면을 안내한다.
- 제안 시나리오: - [ ] [예외] `WatchHistoryPage` — should hide all previous titles and progress when both member and history refetches return 401 after the initial history has loaded

### 🔴 4 — 내 채널 정보를 읽지 못하면 동영상이 없다고 표시한다

- 위치: `frontend/src/pages/MyChannelPage.tsx:28`, `frontend/src/pages/MyChannelPage.tsx:106`
- 상황: 공개 영상이 있는 스트리머가 내 채널의 동영상 탭을 연다. 첫 /api/studio/channel 요청이 503이면 영상 목록을 호출하지 못한 채 “아직 동영상이 없습니다”가 뜨고 다시 시도할 수 없다.
- 근거: 채널 데이터가 없고 로딩이 끝나면 실패도 빈 목록 분기로 들어간다. 약관 미동의와 일반 조회 실패를 구분하고 일반 실패에는 채널 조회를 다시 시도하는 버튼을 둔다.
- 제안 시나리오: - [ ] [예외] `MyChannelPage` — should retry the channel lookup and show its videos when the first channel request fails with 503 before a video list can load

### 🟡 1 — 같은 영상을 보는 모든 회원의 기록 저장이 영상 한 행을 기다린다

- 위치: `backend/src/main/resources/mapper/video/VideoMapper.xml:245`, `backend/src/main/java/com/livestream/video/WatchHistoryService.java:21`
- 어긋난 규칙: PRD video 작은 결정 「이어 볼 곳 저장」은 회원마다 다른 기록 행에 써서 대기하지 않는 구조다. 현재는 회원별 잠금 뒤 영상의 상태 행까지 잠그고 기록 정리가 끝나야 풀린다. 같은 영상의 조회수 반영도 그 행을 쓴다.
- 바꿀 방향: 회원별 100건 제한과 삭제 경합 방지는 유지하면서 영상 행의 배타 잠금을 줄이는 방법을 검토한다. 같은 영상에 여러 회원이 저장할 때의 대기 시간과 5초 초과 건수를 측정한다. 이번 리뷰에서는 실제 시간 초과를 확인하지 않았다.

**요약** — 🔴 4 / 🟡 1 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- AC 충족·테스트 재실행은 AC 검증과 마지막 전체 검증에서 맡는다. 위 재현 순서는 코드 검토로 도출했다.
- Redis 전체 중단 시 세션 조회가 실패하는 경로는 공통 인증 계층에 있어 이번 변경의 집계 실패 처리와 별개다.
- 보안 점검과 의존성 감사는 별도 단계에서 맡는다.

**실행한 명령 목록**

- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 절차와 결과 형식 확인
- `git diff main...HEAD --stat` — 43개 변경 파일 확인
- `rg -n "^##+ " docs/result/scenarios/issue-195.md` — 시나리오 절 확인
- `rg -n "^##+ " docs/result/prd/video.md` — VD7·API·작은 결정 위치 확인
- `rg -n "^##+ " docs/conventions.md` — 경로·계층 절 확인
- `rg -n "준비 코드만" C:\tdd-harness\skills\tdd-green\SKILL.md` — 준비 코드 판정 절 확인
- `Get-Date -Format yyyy-MM-dd` — 기록일 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-195.md | Select-Object -Skip 0 -First 152` — 시그니처·승인 범위·위험 확인
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 178 -First 65` — 집계·캐시·저장 규칙 확인
- `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 94` — 계층 및 회원별 캐시 규칙 확인
- `Get-Content -Encoding UTF8 C:\tdd-harness\skills\tdd-green\SKILL.md | Select-Object -Skip 113 -First 20` — 기존 단언 보호 기준 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-195.md | Select-Object -Skip 217 -First 6` — 준비 코드 목록 확인
- `git diff main...HEAD --diff-filter=MR -- "*Test.java" "*.test.ts" "*.test.tsx"` — 기존 테스트 단언·이름·입력 대조
- `git log --oneline main..HEAD -- "*Test.java" "*.test.tsx"` — 최초 Red 커밋 식별
- `git diff main...HEAD -- backend/src/main` — 백엔드·SQL·마이그레이션 대조, 출력 일부 잘림
- `git diff main...HEAD -- backend/src/main/java/com/livestream/video/VideoQueryService.java backend/src/main/java/com/livestream/video/VideoScheduler.java backend/src/main/java/com/livestream/video/VideoViewService.java backend/src/main/java/com/livestream/video/VideoSort.java` — 잘린 집계·조회 코드 확인
- `git diff main...HEAD -- infra/nginx/nginx.conf CLAUDE.md` — 캐시와 전제 표 대조
- `git diff 901882e..HEAD -- backend/src/test/java/com/livestream/video/VideoDiscoveryTest.java frontend/src/pages/WatchHistoryPage.test.tsx frontend/src/pages/VideoDiscovery.test.tsx` — 신규 테스트의 준비 변경과 추가 사례 대조
- `git diff main...HEAD -- frontend/src/api/videos.ts frontend/src/components frontend/src/pages/VideoPage.tsx frontend/src/pages/WatchHistoryPage.tsx frontend/src/pages/watchUrl.ts` — 재생·기록·카드·API 대조, 카드 일부 잘림
- `git diff main...HEAD -- frontend/src/pages/FollowingPage.tsx frontend/src/pages/LivesPage.tsx frontend/src/pages/MyChannelPage.tsx frontend/src/pages/StudioVideosPage.tsx frontend/src/pages/AccountPages.module.css frontend/src/pages/videoFormat.ts frontend/src/pages/sampleAccount.ts frontend/src/pages/sampleVideos.ts` — 목록과 표시 함수 이동 대조
- `rg -n "^" frontend/src/pages/VideoPage.tsx frontend/src/components/VideoCard.tsx frontend/src/pages/watchUrl.ts frontend/src/api/client.ts` — 카드 보충 및 재생 이벤트·쿠키 경로 확인
- `rg -n "duration_seconds|duration_ms|published_at" backend/src/main/resources/mapper/video/VideoMapper.xml backend/src/main/resources/db/migration -g "*video*"` — 길이·정렬 열 확인
- `rg -n "deleteShort|DELETE FROM video|durationSeconds" backend/src/main/java/com/livestream/video backend/src/main/resources/mapper/video` — 삭제 조건 확인
- `rg -n "queryKey: .me.|gcTime|staleTime|removeQueries|clear\(" frontend/src -g "*.tsx" -g "!*.test.tsx"` — 회원 키 검색, 출력 일부 잘림
- `rg -n "video|api_per_ip|proxy_pass|limit_req" infra/nginx/nginx.conf` — 캐시·요청 제한 확인
- `rg -n "positionSeconds|시청 기록|보던 곳|이어 보기" docs/result/spec-fixed.md` — 시청 기록 사양 위치 확인
- `rg -n "queryKey: \[.me.|gcTime|staleTime|removeQueries|clear\(" frontend/src -g "*.ts" -g "!*.test.ts"` — 로그인 시 캐시 초기화 확인
- `rg -n "me\b|fetchMe|useMe|queryClient|QueryClient" frontend/src -g "*.tsx" -g "!*.test.tsx" -g "!*Page.tsx"` — 회원 조회 위치 탐색, 출력 일부 잘림
- `rg -n "^" frontend/src/pages/MyChannelPage.tsx frontend/src/pages/FollowingPage.tsx` — 내 채널·팔로잉 분기 탐색, 출력 일부 잘림
- `Get-Content -Encoding UTF8 docs/result/spec-fixed.md | Select-Object -Skip 669 -First 56` — 같은 기기와 두 기기의 이어 보기 규칙 확인
- `rg -n -F "queryKey: ['me']" frontend/src/components/Header.tsx frontend/src/pages/FollowButton.tsx frontend/src/pages/MyChannelPage.tsx` — 헤더와 내 채널 회원 조회 확인
- `rg -n -F "queryKey: ['following']" frontend/src -g "!*.test.tsx"` — 팔로잉 키 사용처 확인
- `Get-Content -Encoding UTF8 frontend/src/pages/MyChannelPage.tsx | Select-Object -Skip 13 -First 37` — 내 채널 조회 조건 확인
- `Get-Content -Encoding UTF8 frontend/src/pages/FollowingPage.tsx | Select-Object -Skip 33 -First 59` — 팔로잉 조회 조건 확인
- `rg -n "cache|csrf|requestMatcher" backend/src/main/java/com/livestream/common/security/SecurityConfig.java` — 공개 경로 확인
- `rg -n "실행 계획|인덱스|offset" docs/result/scenarios/issue-195.md -m 10` — 인덱스·페이지 규칙 확인
- `rg -n "queryKey|fetchMe|invalidate" frontend/src/pages/FollowButton.tsx frontend/src/components/Header.tsx` — 회원·팔로우 조회 키 확인
- `rg -n "MyChannel|fetchMyChannel|/me/channel|/studio/channel|STUDIO_TERMS" frontend/src/api/channels.ts backend/src/main/java/com/livestream/channel backend/src/main/java/com/livestream/common/security` — 내 채널 선행 요청 확인
- `rg -n "스튜디오 약관|내 채널|내 채널 조회|/api/studio/channel" docs/result/prd/channel.md docs/result/spec-fixed.md` — 약관 차단 조건 확인
- `rg -n "false|true|for|query|await|savePosition|member|history" frontend/src/pages/WatchHistoryPage.test.tsx` — 계정 변경·저장 단언 확인
- `rg -n "position|Integer|Coercion|ACCEPT_FLOAT_AS_INT|FAIL_ON" backend/src/main/java/com/livestream/common backend/src/main/resources/application.yml` — 정수 입력 관련 설정 탐색
- `rg -n "실행 계획|인덱스|EXPLAIN|ix_video_popular" docs/result/scenarios/issue-195.md -g "*.md" -m 12` — 인덱스 기록 위치 탐색
- `rg -n "channel|api|Member|annotation" backend/src/main/java/com/livestream/channel/ChannelController.java` — 내 채널 컨트롤러 확인
- `rg -n "scheduler|scheduling|pool|redis|jackson|deserialization" backend/src/main/resources/application.yml backend/src/main/java/com/livestream -g "*Config*.java" -g "application.yml"` — 세션·스케줄러 설정 탐색
- `rg -n "duration_seconds|durationSeconds|Math\.|truncate|/ 1000" backend/src/main/java/com/livestream/video/ReplayProcessor.java backend/src/main/java/com/livestream/video/VideoWorker.java` — 영상 길이 변환 위치 탐색
- `rg -n "queryKey|video|tab|setSearchParams|setTab" frontend/src/pages/LivesPage.tsx frontend/src/components/ChannelVideos.tsx` — 탭과 페이지 키 확인
- `rg -n "channelId|MyInfoResponse" frontend/src/api/members.ts backend/src/main/java/com/livestream/member/MyInfoResponse.java` — 내 정보에 채널 ID 없음 확인
- `rg -n "api.+video|api.+channel|location.*api|proxy_cache" infra/nginx/nginx.conf` — nginx 경로·캐시 우선순위 확인
- `Get-Content -Encoding UTF8 backend/src/main/resources/application.yml | Select-Object -Skip 7 -First 24` — 소수 거절·Redis 세션·스케줄러 확인
- `Get-Content -Encoding UTF8 frontend/src/pages/LivesPage.tsx | Select-Object -Skip 23 -First 61` — 탭 전환 시 방송 요청 취소 확인
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/VideoMapper.xml | Select-Object -Skip 184 -First 17` — 카드 SQL 조인 확인
- `rg -n "watched|position|save|record|views" backend/src/main/java/com/livestream/video/WatchHistoryController.java backend/src/main/java/com/livestream/video/WatchHistoryService.java backend/src/main/java/com/livestream/video/VideoViewService.java` — 저장·조회수 처리 경로 확인
- `rg -n "cache|stale|api|setHeader" backend/src/main/java/com/livestream/video/VideoController.java frontend/src/pages/WatchHistoryPage.tsx frontend/src/api/videos.ts` — 상세 캐시와 기록 API 확인
- `rg -n "조회|갱신|재시도|실패|이어" docs/result/prd/video.md -m 10` — PRD 맥락 확인
- `rg -n "ix_video_popular|ix_watch_history_recent|WATCH_HISTORY.*PLAN|VIDEO_POPULAR|watch_history.*실행 계획" docs backend/src/test -g "*.md" -g "*.java"` — 인덱스 측정 기록 위치 확인
- `git log --oneline main..HEAD` — 변경 커밋 순서 확인
- `rg -n "duration|Ready\(" backend/src/main/java/com/livestream/video/ReplayProcessor.java backend/src/main/java/com/livestream/video/VideoWorker.java backend/src/main/java/com/livestream/video/VideoStore.java` — READY 길이 저장 확인
- `rg -n "^" backend/src/main/java/com/livestream/common/redis/SessionConfig.java` — 세션 만료 처리 확인
- `rg -n "item|watch|time|count|videoId" backend/src/main/java/com/livestream/video/VideoMapper.java -m 10` — 매퍼 인자 확인
- `rg -n "api/|queryKey|invalidateQueries|remove|clearHistory|onSuccess" frontend/src/pages/WatchHistoryPage.tsx frontend/src/pages/VideoPage.tsx frontend/src/pages/FollowButton.tsx` — 재생·기록 조회 키 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-195.md | Select-Object -Skip 206 -First 11` — 실행 계획 기록 확인
- `rg -n "SELECT|history|FOR UPDATE|ORDER BY" backend/src/main/resources/mapper/video/VideoMapper.xml -g "*.xml" -m 44` — 영상 행 잠금·기록 정리 순서 확인
- `rg -n "Channel|Video|api|member" frontend/src/pages/FollowButton.tsx -m 20` — 팔로우 처리 범위 확인
- `rg -n "member|delete|history|watch" backend/src/main/java/com/livestream/member -g "*Service.java" -m 5` — 회원 서비스 경로 확인
- `rg -n "시청 기록|분별|숨김|이슈|겹침|동시|지연" docs/result/scenarios/issue-195.md -m 12` — 시나리오 동시성 범위 확인
- `rg -n "queryKey|staleTime|refetch|useQuery|resetQueries|onSuccess|logout" frontend/src/components/Header.tsx frontend/src/api/enterAsMember.ts` — 탭별 회원 조회 및 캐시 초기화 확인
- `rg -n "me\b|watch|step|setQueryData" frontend/src/pages/WatchHistoryPage.test.tsx -m 19` — 계정 변경 테스트 입력 확인
- `rg -n "channel|video|member" backend/src/main/java/com/livestream/video/VideoController.java` — 상세·조회수 인증 주체 확인
- `rg -n "history|api/|record|private|views" frontend/src/pages/WatchHistoryPage.tsx` — 기록 화면 확인
- `rg -n "^## 코드 리뷰" docs/result/scenarios/issue-195.md` — 기존 리뷰 절 없음
- `git status --short --branch` — 작업 브랜치와 미추적 문서 확인
- `rg -n "me\.|isError|logout" frontend/src/components/Header.tsx -m 18` — 회원 조회 실패 시 표시 조건 확인
- `rg -n "myChannel|channel\.is|termsNotAgreed|동영상|canStream" frontend/src/pages/MyChannelPage.tsx` — 내 채널 오류 분기 확인
- `rg -n "history|member|position|me\.data|useQuery" frontend/src/pages/WatchHistoryPage.tsx` — 기록 조회 키 확인
- `rg -n "member|setQueryData|resetQueries|logout" frontend/src/api/enterAsMember.ts frontend/src/api/auth.ts` — 로그인·로그아웃 처리 확인
- `rg -n "device|시청 기록|세션|쿠키" docs/result/prd/member.md -m 6` — 세션 교체 규칙 확인

### 리뷰 후 추가 Red

- 44번. 탐색 후 300초가 남아야 하나 지연된 일시정지 요청으로 180초가 남았다.
- 45번. 회원이 바뀐 요청에 403을 기대했으나 204가 반환됐다. Gradle 28개 중 1개 실패.
- 46번. 재조회가 401인데 이전 제목이 노출됐다.
- 47번. 채널 요청 503 이후 다시 시도 버튼을 찾지 못했다. 화면 16개 중 3개 실패. 시나리오 47개와 테스트 47개 일치.

### 리뷰 후 추가 Green

- Gradle 28개, 화면 38개 통과. 회원 확인 헤더와 순차 저장에 맞춰 화면 테스트의 호출 인자에 회원 번호 1을 추가했다. 기존 영상 번호, 위치, 횟수 단언은 유지했다. 401 재조회 뒤 화면이 갱신될 때까지 기다리고 회원 조회와 기록 조회의 실패를 각각 검증했다.

### 결함 처리

- 🔴 1 고침. 정지·탐색·이탈 저장을 순차 전송해 최종 300초를 유지한다.
- 🔴 2 고침. 시청 기록 요청과 인증 회원이 다르면 403을 반환해 다른 회원의 60초를 보존한다.
- 🔴 3 고침. 회원이나 기록 재조회가 401이면 로그인 링크를 보이고 제목과 진행률을 숨긴다.
- 🔴 4 고침. 채널 조회가 503이면 동영상 칸에서 다시 시도해 영상을 표시한다.

---

## 코드 리뷰 (재리뷰 2026-12-28)

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 시청 기록 조회·저장·한 건 삭제·전체 삭제에 회원 확인 헤더를 추가하고 인증 회원과 다르면 403 반환 — WatchHistoryController.java, frontend/src/api/videos.ts
- ✅ 재생별 위치 저장 순서와 계정 확인 — VideoPage.tsx
- ✅ 회원 조회 401과 기록 조회 401·403에서 이전 제목과 진행률 숨김 — WatchHistoryPage.tsx
- ✅ 내 채널 정보 조회 실패 시 동영상 칸에서 다시 시도 — MyChannelPage.tsx
- ✅ 회원 교체 시 저장 거절 사례 추가. 정리 순서·정수 ID와 contains로 기존 목록의 순서·개수 확인 유지 — VideoDiscoveryTest.java
- ✅ 채널 조회 503 사례 추가. 모의 함수와 화면별 키만 바꾸고 기존 입력·단언 유지 — VideoDiscovery.test.tsx
- ✅ 회원 조회 모의 응답, 재생기와 순차 저장 대기, 회원 번호 1 추가. 영상 12의 180·210·215·300·317초, 실패 뒤 180·195초, 29초까지 저장 1회와 조회 알림 1회 단언 유지 — WatchHistoryPage.test.tsx
- ✅ 승인된 기본 정렬 인자 두 곳과 정렬 버튼 단언 변경. 4·8·20·21개와 링크 검증 유지 — VideoPage.test.tsx
- ✅ 팔로잉 동영상 모의 응답만 추가. 영역 순서 유지 — FollowingPage.test.tsx
- ✅ 날짜 단언 유지, import만 변경 — sampleAccount.test.ts → videoFormat.test.ts

목록에 있으나 바뀌지 않음:
- 재리뷰 기준점 이후에는 조회수 집계, 목록 API와 캐시, 저장 구조, 동영상 삭제, 예시 데이터 제거 등 선행 구현을 다시 수정하지 않았다.

### 이전 결함 확인

- 1. 같은 재생에서 저장할 초를 이벤트 시점에 복사하고 앞 요청이 끝난 뒤 전송한다. 이전 요청이 실패해도 다음 저장을 진행한다. 정지 180초가 탐색 300초를 뒤늦게 덮는 순서는 막혔다.
- 2. 재생을 연 회원 번호가 헤더에 실리고 서버는 인증된 회원 번호와 대조한 뒤 저장한다. 다른 탭에서 계정을 바꿔도 이전 회원의 위치가 새 회원의 기록을 덮지 않는다.
- 3. 회원이나 기록 조회가 401이면 카드보다 먼저 로그인 링크를 반환한다. 회원 번호 불일치로 기록 조회가 403일 때도 같다.
- 4. 채널 데이터가 없는 첫 조회에서 503이 오면 오류와 다시 시도 버튼이 보인다. 버튼은 채널을 다시 읽고 성공하면 그 채널의 영상 목록을 불러온다.

### 🔴 1 — 지운 시청 기록을 대기 중인 탐색 저장이 다시 만든다

- 위치: `frontend/src/pages/VideoPage.tsx:42`, `frontend/src/pages/WatchHistoryPage.tsx:27`, `backend/src/main/resources/mapper/video/VideoMapper.xml:249`
- 상황: 180초 정지 저장이 DB에 반영된 뒤 응답만 지연된다. 300초로 옮기고 최근 시청 영상으로 돌아가 해당 기록을 지운다. 삭제 완료 뒤 정지 응답이 도착하면 이미 떠난 영상의 300초 기록이 다시 생긴다. 다시 재생하면 처음 대신 300초부터 시작한다.
- 근거: 탐색과 이탈 저장은 앞 응답이 올 때까지 재생 컴포넌트의 Promise에 남는다. 화면을 떠난 뒤에도 실행된다. 기록 삭제는 이 대기를 건너뛰고 즉시 전송되며, 뒤늦게 전송된 PUT은 MERGE로 행을 다시 넣는다. 사양 12절의 삭제 결과를 보장하려면 같은 회원의 해당 영상에 대해 삭제보다 앞선 저장을 먼저 끝내거나 무효화해야 한다. 전체 삭제에도 같은 순서가 적용된다.
- 제안 시나리오: - [ ] [예외] `WatchHistoryPage` — should keep the video deleted when the pause save commits but its response is held through a seek and navigation to history and released after the delete request starts

**요약** — 🔴 1 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- 기준점 이전의 운영 코드와 기존 🟡 1은 이번 수정 범위 밖이다. 기존 테스트는 범위 확인에 필요한 변경만 비교했다.
- AC 충족, 보안 점검과 실제 실행은 별도 단계다. 이번 판정은 코드와 테스트 diff를 읽은 결과다.

**실행한 명령 목록**

- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 재리뷰와 기록 규칙 확인.
- `git diff 00ce435...HEAD --stat`, `git status --short --branch` — 변경 9개와 브랜치, 별도 미추적 문서 확인.
- `rg -n "^## |^### " docs/result/scenarios/issue-195.md`, `rg -n "^## |^### " docs/result/prd/video.md`, `rg -n "^## |^### " docs/conventions.md`, `rg -n "준비 코드만 고칠 때" C:\tdd-harness\skills\tdd-green\SKILL.md` — 필요한 절 위치 확인.
- `(Get-Content -Encoding UTF8 docs/result/scenarios/issue-195.md)[…]` — 9~43, 107~127, 150~161, 227~232, 467~525, 613~635줄을 각각 읽어 승인 범위, 위험, 이전 결함과 수정 기록 확인.
- `(Get-Content -Encoding UTF8 docs/result/prd/video.md)[178..242]` — VD7, API, 이어 보기 저장 규칙 확인.
- `(Get-Content -Encoding UTF8 docs/conventions.md)[4..37]`, `(Get-Content -Encoding UTF8 docs/conventions.md)[77..85]` — 트래픽 경로와 계층·회원별 조회 키 확인.
- `(Get-Content -Encoding UTF8 C:\tdd-harness\skills\tdd-green\SKILL.md)[113..132]` — 테스트 준비 코드 기준 확인.
- `git diff 00ce435...HEAD -- backend/src/main frontend/src/api/videos.ts frontend/src/pages/VideoPage.tsx frontend/src/pages/MyChannelPage.tsx frontend/src/pages/WatchHistoryPage.tsx` — 운영 코드 5개 확인.
- `git diff 00ce435...HEAD -- backend/src/test frontend/src/pages/*.test.tsx`, `git diff 00ce435...HEAD -- docs/result/scenarios/issue-195.md`, `git log --oneline -15` — 테스트와 시나리오 변경, 최초 Red 기준 확인.
- `git log --oneline -5 901882e^` — 선행 이슈 머지 기준 3822182 확인.
- `Get-Content -Encoding UTF8`로 `frontend/src/pages/VideoPage.tsx`, `frontend/src/api/client.ts`, `frontend/src/pages/WatchHistoryPage.tsx`, `frontend/src/pages/MyChannelPage.tsx`, `backend/src/main/java/com/livestream/member/LoginMember.java` 각각 확인. `rg -n "X-Member-Id|expectedMemberId" backend/src/main/java/com/livestream frontend/src` — 회원 번호 비교와 헤더 전달 경로 확인.
- `rg -n "시청 기록|보던 곳|기기|화면을 떠날 때" docs/result/spec-fixed.md` — 삭제·이어 보기 기준 확인.
- `git diff 3822182...HEAD -- frontend/src/pages/FollowingPage.test.tsx frontend/src/pages/VideoPage.test.tsx frontend/src/pages/sampleAccount.test.ts frontend/src/pages/videoFormat.test.ts` — 기존 단언과 승인된 변경 확인.
- `git diff 901882e...HEAD -- backend/src/test/java/com/livestream/video/VideoDiscoveryTest.java frontend/src/pages/VideoDiscovery.test.tsx frontend/src/pages/WatchHistoryPage.test.tsx` — 최초 Red와 기존 검증 비교.
- `rg -n "시청 기록|이어 볼|기기" docs/result/prd/member.md`, `rg -n "savePosition\(|fetchHistory\(|clearHistory\(|removeHistory\(" frontend/src` — 회원 규칙과 호출 인자 확인.
- `Get-Content -Encoding UTF8 frontend/src/pages/WatchHistoryPage.test.tsx` — 저장 초·횟수 검증 확인.
- `rg -n "queryKey: .(me|watchHistory)|queryClient|staleTime|refetchOnWindowFocus|defaultOptions" frontend/src/main.tsx frontend/src/RootLayout.tsx frontend/src/api/enterAsMember.ts frontend/src/api/auth.ts` — 조회 설정 확인. RootLayout 경로는 찾지 못했다.
- `rg -n "시청 기록|20초|초마다" docs/result/spec-fixed.md -C 3`, `rg -n "watchHistory|watch-history|VideoPage|WatchHistoryPage" frontend/src -g "!*.test.tsx"` — 기록 키와 화면 이동 경로 확인.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/WatchHistoryService.java` — 저장과 삭제 처리 확인.
- `rg -n "watchHistory|me/history|최근 시청" frontend/src -g "!*.test.tsx"`, `rg -n "watch_history|lockMember" backend/src/main/resources/mapper/video/VideoMapper.xml -C 3`, `rg -n "FORBIDDEN\(" backend/src/main/java/com/livestream/common/error/ErrorCode.java`, `git diff 00ce435...HEAD --name-only` — 메뉴 이동, 삭제 후 MERGE, 403, 변경 파일 확인.
- `(Get-Content -Encoding UTF8 docs/result/spec-fixed.md)[694..702]` — 지우면 보던 곳도 사라지는 규칙 확인.
- `git diff --check 00ce435...HEAD` — 공백 오류 없음.

### 재리뷰 후 추가 Red

- 48번. 정지 저장 응답을 지연시키고 300초로 옮긴 뒤 목록에서 삭제했다. 기록이 없어야 하는데 300초가 다시 저장됐다. 화면 17개 중 1개 실패.

### 결함 처리

- 🔴 1 고침. 같은 회원의 저장·단건 삭제·전체 삭제를 화면 이동 뒤에도 순서대로 실행한다. 지연된 저장 뒤에도 두 삭제 방식 모두 기록이 남지 않았다. 화면 39개와 타입 검사 통과. 시나리오 48개와 테스트 48개 일치.

## 리팩터

- 대상 없음. 이번에 바뀐 운영 파일에서 중복, 이름, 책임, 복잡도, 컨벤션을 검토했다. 시청 기록 저장·삭제는 같은 회원의 요청 순서를 유지한다.
- 손대지 않은 것. 영상 행 잠금은 저장과 삭제가 겹칠 때 외래 키 충돌을 막는다. 잠금을 줄이는 변경은 동시 저장·삭제 동작을 바꾸므로 리팩터에서 제외했다. 같은 영상에 회원이 몰릴 때 대기 시간과 5초 초과 건수를 확인할 항목으로 장부에 남겼다.
- 기준선은 영상 저장·조회 Gradle 28개와 화면 39개 통과다. 변경이 없어 추가 실행은 생략했다.

## 보안 점검

- 🔴 0 / 🟡 0 / ⚪ 1. Java 운영·테스트 컴파일과 TypeScript 검사, npm audit와 Trivy 0.70.0 모두 종료 0. 예외 적용 후 신규 취약점 0건.
- ⚪ 1 — backend/.trivyignore.yaml의 기존 예외 14건은 2027-03-10까지 유효하다. 예외가 3건을 넘으므로 그날 각 의존 경로와 운영 코드의 도달 여부를 다시 확인한다. 이번 변경은 기존 REST 경로를 사용한다.
- 비밀값 리터럴·알려진 접두사·브라우저 노출 접두사·.env 변경 없음. application.yml:47–48에 HttpOnly·Lax 설정을 확인했다. VideoViewService.java:55,78은 영상 번호와 예외 종류만 기록한다. console 출력은 기존 perf 실행기에 있다.
- SecurityConfig.java:66–75에서 공개 조회와 조회 알림을 허용하고 시청 기록과 팔로잉 조회는 인증을 요구한다. WatchHistoryController.java:22–59에서 입력과 인증 회원을 확인하고 회원 불일치는 403이다. VideoController.java:29–59는 브라우저 번호를 검증하고 상세 응답에 no-store를 지정한다. nginx.conf:54–64,219–231의 캐시는 허용된 공개 목록 첫 묶음만 담는다. 오류는 공통 처리기에서 JSON으로 반환한다.

- 전체 회귀는 한 번 실행했다. Gradle 빌드와 테스트 1,786개 통과, 실패·오류·건너뜀 0개. 프론트 린트와 빌드 통과, 73개 파일 800개 통과. MyPointsPage의 기존 경고 2건과 PostCSS·번들 크기 경고가 있다. perf lint 위반 0. 🟡 결정 검사 종료 0.

전체 검증: {verify} 통과, 코드 지문 de3858e3eb7ee912140c36fde7f5daf81d42eb2b

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
