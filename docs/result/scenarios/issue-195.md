# 이슈 #195 — 동영상을 여러 목록에서 찾고, 조회수와 보던 곳이 남는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/195
> PRD: `docs/result/prd/video.md` · 사양 12절
> 담당: 미지정 · 선행: #194
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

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

## 기존 구현으로 이미 동작하는 시나리오

없음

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
