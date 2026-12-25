# 이슈 #178 — 방송 카드에 직접 올린 미리보기 이미지를 보인다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/178
> PRD: `docs/result/prd/channel.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- C6(올린 이미지는 배포 전에는 서버 디스크에 둔다): `preview_image` 열, `preview` 종류, 응답 필드, 횟수 제한, 정리 작업
- C7(브라우저가 줄이고 서버가 확인해 다시 저장한다): 1280×720 자르기, 고르기 부품, 카드의 그림 순서(미리보기 이미지 → 썸네일 → 기본 그림), 저장한 뒤의 캐시(받아 둔 응답) 갱신
- 확정 사양 3절 "채널 이미지"가 화면 동작의 기준이다

새 라이브러리와 새 오류 코드는 없다.

### 저장 구조

- `V33__add_channel_preview_image.sql`: `ALTER TABLE channel ADD (preview_image VARCHAR2(22))`. NULL을 허용하고 기존 행은 NULL(올린 것 없음)이다

### 타입 — 백엔드

```java
enum ChannelImageKind { PROFILE(320, 320), PREVIEW(1280, 720), BANNER(1200, 300); }   // of("preview") → PREVIEW
record ChannelImages(String profile, String preview, String banner) {}
// Channel에 previewImage

// ChannelMapper
void updatePreviewImage(long id, String name);   // name이 null이면 비운다
List<String> findImageNames();                    // 세 열에 있는 이름 전부

// 끝에(profileImage 바로 뒤) String previewImage를 더한다. 올린 것이 없으면 null
BroadcastListRow, BroadcastListItem, FollowingChannel
```

SELECT 열도 `profile_image` 바로 뒤에 `preview_image`를 둔다. 레코드는 열 순서로 채워져, 자리가 다르면 두 이미지가 오류 없이 뒤바뀐다.

### 타입 — 화면

```ts
type ChannelImageKind = 'profile' | 'preview' | 'banner'
// BroadcastItem · FollowingChannel 에 previewImage: string | null
// prepareChannelImage: preview는 1280×720, 최소 320×180
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| `kind`가 `profile`·`preview`·`banner`가 아님 | `INVALID_INPUT` | 400 |
| 크기나 비율이 1280×720의 조건과 다름 | `IMAGE_INVALID` | 400 |
| 세 종류를 합쳐 직전 1분에 5번을 이미 올림 | `IMAGE_RATE_LIMITED` | 429 |

나머지는 #177과 같다.

### 컴포넌트 Props

- `LiveCardData`에 `previewImage?: string | null`. 미리보기 이미지 → 썸네일 → 기본 그림 순서로 보인다. 읽지 못한 주소는 기억해 다시 부르지 않는다
- `ChannelImagePicker`의 `kind`에 `preview`. 칸 이름은 "미리보기 이미지", 버튼은 저장된 것이 없으면 "이미지 추가", 있으면 "이미지 수정"·"삭제"다. 올린 것이 없거나 읽지 못하면 16:9 칸에 방송 기본 그림을 보인다
- `StudioBroadcastPage`의 `BroadcastInfo`는 채널 전체를 받는다

### 판단이 갈렸던 지점

- 버튼 이름을 "이미지 추가"로 한다. 같은 화면의 태그 "추가" 버튼과 구분된다
- 저장·삭제 뒤 `['broadcast-search']`를 다음에 열 때 다시 읽도록 표시한다. 메인과 전체 방송은 받아 둔 응답 없이 화면을 열 때마다 읽으므로 표시할 것이 없다
- 동작 없는 "업로드" 칸의 스타일은 쓰는 곳이 없어져 지운다

### 이 이슈에서 만들지 않는 것

- 썸네일을 만드는 쪽(`ThumbnailFiles`·`ThumbnailRound`)은 고치지 않는다
- 이미 열어 둔 화면을 저절로 바꾸지 않는다(확정 사양 3절)

---

## 범위 확인

| 이슈의 "건드리는 것" | 이 시그니처 |
| --- | --- |
| `channel.preview_image` 열 하나 | 같다 |
| `preview` 종류, 응답 필드 `images.preview`·`previewImage` | 같다 |
| 고칠 기존 파일 | 같다. 새 파일은 마이그레이션 하나다 |
| 목록 밖 | `docs/design.md` 5절 공통 부품 표의 "이미지 고르기" 쓰는 곳에 방송하기를 더한다. 코드가 아닌 문서다 |

멈춤 조건: 목록 경로의 왕복 수는 그대로다(이미 읽는 `channel` 행의 열 하나). `nginx.conf`·`ThumbnailFiles.java`·`ThumbnailRound.java`는 고치지 않는다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChannelImageKind.of` — should return PREVIEW when the path value is preview
- [x] [정상] `ChannelImageService.upload` — should store a 1280x720 file and change only the preview of the caller's channel when a streamer uploads a preview
- [x] [정상] `ChannelImageService.upload` — should answer with a new preview name and keep the profile and the banner when a preview is replaced
- [x] [정상] `ChannelImageService.delete` — should clear only the preview and answer the same when it is already empty
- [x] [정상] `ChannelImagePurger.purge` — should keep the preview in use and delete the replaced and the deleted previews when the files are 61 minutes old
- [x] [정상] `BroadcastMapper` — should read the preview image next to the profile image without swapping them in the main, fallback, explore and search rows
- [x] [정상] `BroadcastMapper` — should show the same preview image on the next broadcast and none after it is deleted
- [x] [정상] `BroadcastMapper` — should still list the broadcast for the thumbnail round when the channel has a preview image
- [x] [정상] `BroadcastListItem.of` — should carry the preview image of the row next to the profile image
- [x] [정상] `FollowService.following` — should keep the preview image when the default title is filled in
- [x] [정상] `FollowService.following` — should read the preview image of the followed channel without swapping it with the profile image
- [x] [정상] `cropArea` — should take the center in 16:9 when the kind is preview
- [x] [정상] `prepareChannelImage` — should make a 1280x720 JPEG from a 1920x1080 file when the kind is preview
- [x] [정상] `LiveCard` — should show the preview image instead of the thumbnail when the channel has one
- [x] [정상] `LiveCard` — should show the thumbnail when the channel has no preview image
- [x] [정상] `HomePage` — should pass the preview image to the popular live card
- [x] [정상] `LivesPage` — should pass the preview image to the card in the full list
- [x] [정상] `SearchPage` — should pass the preview image to the card in the broadcast results
- [x] [정상] `FollowingPage` — should pass the preview image to the card of a live channel
- [x] [정상] `StudioBroadcastPage` — should show the cropped preview without uploading and return to the saved one when 취소 is clicked
- [x] [정상] `StudioBroadcastPage` — should show the saved preview with 이미지 수정 and 삭제 when the picked file is saved
- [x] [정상] `StudioBroadcastPage` — should show the default picture with only 이미지 추가 when the preview is deleted
- [x] [정상] `ChannelImagePicker` — should search broadcasts again when the search results are reopened after a preview is saved

### 경계

- [x] [경계] `ChannelImageKind.accepts` — should accept 320x180 and 1280x720 but reject 319x180, 320x179, 1281x720 and 1280x721 when the kind is preview
- [x] [경계] `prepareChannelImage` — should accept a 320x180 file but reject 319x180 with the minimum size in the message when the kind is preview
- [x] [경계] `ChannelImageService.upload` — should count the three kinds together and reject every kind when five uploads were made in a minute
- [x] [경계] `StudioBroadcastPage` — should keep the new preview when a channel lookup sent before saving answers with the old one afterwards
- [x] [경계] `LiveCard` — should try the new preview image when the name changes after a failure

### 예외

- [x] [예외] `ChannelImageKind.of` — should reject with INVALID_INPUT when the path value is none of profile, preview and banner
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 400 INVALID_INPUT when the kind is thumbnail
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 429 IMAGE_RATE_LIMITED for a preview when five profiles were uploaded within a minute
- [x] [예외] `LiveCard` — should show the thumbnail and not request the preview again when the preview image fails to load
- [x] [예외] `LiveCard` — should show the default picture when both the preview image and the thumbnail fail to load
- [x] [예외] `StudioBroadcastPage` — should show why the picked preview was refused and keep the saved one
- [x] [예외] `ChannelImagePicker` — should show the default picture when the saved preview cannot be loaded

### 리뷰 후 추가

- [x] [예외] `StudioBroadcastPage` — should keep the picked preview with 저장 and 취소 when the 5-second channel lookup and its three retries all fail after the file is picked
- [x] [경계] `ChannelImagePicker` — should show the new preview in the reopened search results when a search held open before saving answers with the old preview after the save response

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `LiveCard` — should show the thumbnail when the channel has no preview image | `frontend/src/components/LiveCard.tsx:41` | 썸네일 이슈(`feat: generate and serve live broadcast thumbnails`) |
| [예외] `ChannelImageKind.of` — should reject with INVALID_INPUT when the path value is none of profile, preview and banner | `backend/src/main/java/com/livestream/channel/ChannelImageKind.java:28` | #177 |
| [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 400 INVALID_INPUT when the kind is thumbnail | `backend/src/main/java/com/livestream/channel/ChannelImageKind.java:28` | #177 |

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `channel/ChannelImageKindTest.java:28` `rejectsOthers` | 예시 `preview` → `INVALID_INPUT` | 예시 `thumbnail` → `INVALID_INPUT`, 이름도 바꾼다 | 이슈가 정한 예외. `preview`가 있는 종류가 된다 |
| `channel/ChannelImageIntegrationTest.java` `unknownKind` | 예시 `preview` → 400 | 예시 `thumbnail` → 400, 이름도 바꾼다 | 같다 |
| `follow/FollowControllerTest.java:119` | 항목이 `profileImage`까지(STRICT) | `previewImage: null`을 더한다 | 응답에 새 필드를 더하는 예외. 필드는 타입 stub에 들어가 Red에서도 통과한다 |

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `BroadcastExploreServiceTest`·`BroadcastListServiceTest`·`BroadcastSearchServiceTest`·`BroadcastSearchIntegrationTest` | `BroadcastListRow`·`BroadcastListItem` 생성자 끝에 `null` |
| `ChannelControllerTest`·`ChannelImageControllerTest`·`ChannelImageIntegrationTest`·`ChannelOperatorControllerTest`·`ChannelServiceTest` | `ChannelImages` 생성자 가운데에 `null` |
| `FollowControllerTest`·`FollowServiceTest` | `FollowingChannel` 생성자 끝에 `null` |
| `StreamerApplicationReviewIntegrationTest` | `ChannelMapper` 구현에 `updatePreviewImage`를 넘기는 메서드 |
| 화면 테스트의 채널·방송·팔로잉 예시 값 | `images.preview: null`, `previewImage: null` |
| `StudioBroadcastPage.test.tsx` | `api/channels.ts` 가짜에 `uploadChannelImage`·`deleteChannelImage`, `prepareChannelImage` 가짜 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 1920×1080을 고르고 저장하면 1280×720으로 저장되어 보이고 새로고침해도 남는다. 5초 재조회 중에도 옛 이미지로 돌아가지 않는다. 고르기·취소·거르는 이유는 프로필과 같고 319×180은 거절된다 | 테스트 + 수동 확인 | 크기: `[정상] prepareChannelImage — should make a 1280x720 JPEG from a 1920x1080 file when the kind is preview`, `[정상] ChannelImageService.upload — should store a 1280x720 file…`(저장한 파일의 크기와 다시 읽은 채널)<br>칸에 보임: `[정상] StudioBroadcastPage — should show the saved preview…`<br>재조회: `[경계] StudioBroadcastPage — should keep the new preview…`<br>고르기·취소: `[정상] StudioBroadcastPage — should show the cropped preview…`<br>거르는 이유: `[예외] StudioBroadcastPage — should show why…`<br>319×180: `[경계] prepareChannelImage — …`, `[경계] ChannelImageKind.accepts — …`<br>수동 확인: 캔버스가 만든 그림은 jsdom이 그리지 못한다. 창 없는 Chrome으로 보고 `## 화면 확인` 절에 남긴다. 1920×1080은 예시값 |
| 2. 메인·전체 방송·검색·팔로잉 카드에 그 이미지가 보이고, 없는 채널은 썸네일이 보인다 | 테스트 | 네 화면의 `should pass the preview image…`, `LiveCard — should show the preview image instead of the thumbnail…`, `LiveCard — should show the thumbnail when the channel has no preview image`, `BroadcastMapper — should read the preview image…`, `BroadcastListItem.of — …`, `FollowService.following — …` 두 개, `ChannelImagePicker — should search broadcasts again…` |
| 3. 불러오지 못하면 썸네일, 썸네일도 없으면 기본 그림 | 테스트 | `[예외] LiveCard` 두 개 |
| 4. 끝내고 다시 시작해도 같은 이미지. 지우면 새로 열 때 썸네일. 그동안에도 썸네일은 5분마다 만들어진다 | 테스트 | `BroadcastMapper — should show the same preview image on the next broadcast…`, `ChannelImageService.delete — …`, `LiveCard — should show the thumbnail when…`, `BroadcastMapper — should still list the broadcast for the thumbnail round…`. 뺀 경계: 5분은 이 이슈가 바꾸지 않고 `ThumbnailRoundTest`의 4분 59초·5분 테스트가 지킨다 |
| 5. 1시간이 지난 것 중 쓰이는 것은 남고 바꾸거나 지운 것은 없어진다 | 테스트 | `ChannelImagePurger.purge — should keep the preview in use…`. 뺀 경계: 59분·61분은 종류를 보지 않는 기존 테스트 `deletesOldUnused`가 지킨다 |
| 6. 프로필 5번 뒤 1분 안에 미리보기를 올리면 429. 세 종류가 한도를 함께 쓴다 | 테스트 | `PUT, DELETE… — should answer 429…`, `[경계] ChannelImageService.upload — should count the three kinds together…`. 5번째까지는 성공하고 6번째가 거절되는 양쪽을 본다 |

**커버리지:** AC 6개 / 시나리오 35개 / 미커버 0개 / 테스트 아닌 확인 1개(AC 1의 캔버스 그림)

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 정리 작업이 쓰이는 미리보기 파일을 지운다 | 시나리오 | [정상] `ChannelImagePurger.purge` — should keep the preview in use and delete the replaced and the deleted previews when the files are 61 minutes old |
| 프로필과 미리보기 이미지가 오류 없이 뒤바뀐다 | 시나리오 | [정상] `BroadcastMapper` — should read the preview image next to the profile image without swapping them in the main, fallback, explore and search rows |
| 미리보기를 저장하면 프로필·배너를 덮는다 | 시나리오 | [정상] `ChannelImageService.upload` — should answer with a new preview name and keep the profile and the banner when a preview is replaced |
| 읽지 못한 미리보기를 끝없이 다시 부른다 | 시나리오 | [예외] `LiveCard` — should show the thumbnail and not request the preview again when the preview image fails to load |
| 남의 채널이나 권한 없는 회원이 올린다 | 이미 막힘 | 경로 규칙과 약관 검사는 종류를 가리지 않고, 채널은 로그인한 회원으로 찾는다(`ChannelImageService.java:47`) |

---

## Red 기록

- 백엔드: `./gradlew test`로 바꾼 테스트 파일 5개, 종료 코드 1. 104개 중 14개 실패(모두 이번 시나리오)
- 화면: `npx vitest run`으로 바꾼 테스트 파일 8개. 164개 중 18개 실패(모두 이번 시나리오)
- 실패 이유는 단언, `not implemented`, 아직 SQL이 없는 `updatePreviewImage`의 `BindingException`, stub 크기(0×0)의 `IMAGE_INVALID`다
- `FollowControllerTest`는 새 필드를 기대하게 고쳤고, 필드가 타입 stub에 있어 통과한다(미리 적은 대로다)

### 기존 구현으로 통과
- `should show the thumbnail when the channel has no preview image` — `frontend/src/components/LiveCard.tsx:41`
- `should reject with INVALID_INPUT when the path value is none of profile, preview and banner` — `backend/src/main/java/com/livestream/channel/ChannelImageKind.java:29`
- `should answer 400 INVALID_INPUT when the kind is thumbnail` — `backend/src/main/java/com/livestream/channel/ChannelImageKind.java:29`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

---

## Green 기록

- 백엔드 `channel`·`broadcast`·`follow` 패키지 테스트 전부 통과(종료 코드 0, 2분 23초). 화면 테스트 707개 전부 통과
- 커버리지는 설정이 비어 있어 재지 않았다

### 장치에 기대는 테스트
- `should count the three kinds together and reject every kind when five uploads were made in a minute` — 종류를 가리지 않고 채널로 세는 `rateLimiter.check(channelId)`(`backend/src/main/java/com/livestream/channel/ChannelImageService.java:32`)

### 준비 코드 수정
없음(Red에서 함께 고친 것은 `## 준비 코드만 바뀌는 기존 테스트`에 있다)

---

## 화면 확인

창 없는 Chrome(임시 프로필)으로 실제 `StudioBroadcastPage`·`HomePage`와 스타일을 모의 응답으로 그려 봤다. 폭은 `iframe`으로 만들었다. 확인용 페이지와 프로필은 지웠다. 그림은 위 빨강, 아래 파랑, 왼쪽 노랑, 오른쪽 초록, 가운데 흰 원이다.

| 고른 파일 | 본 것 |
| --- | --- |
| 1920×1080 PNG | 저장 전 모습과 서버가 받은 파일이 1280×720이고 네 변의 색과 가운데 원이 제자리다. 받은 JPEG의 머리(SOF0)도 1280×720이다. 저장하고 6초(재조회 한 번) 뒤에도 새 이미지다 |
| 2000×2000 PNG | 1280×720으로 가운데가 잘렸다. 위아래 띠가 빠지고 좌우 띠와 가운데 원이 남는다 |
| 319×180 PNG | "이미지가 너무 작습니다. 320×180 이상의 이미지를 골라 주세요" |

| 화면 | 1280 | 360 |
| --- | --- | --- |
| 방송하기의 미리보기 칸(올린 것이 없을 때·고른 뒤·저장한 뒤 모두) | 256×144 | 256×144, 칸 안에서 넘치는 것 없음 |
| 메인 방송 카드 | 308×173.3 | 345×194.1, 가로 넘침 없음 |

- 메인 카드 네 장: 미리보기가 있으면 그 이미지, 미리보기를 못 읽으면 썸네일, 없으면 썸네일, 둘 다 못 읽으면 기본 그림이 보인다
- 방송하기를 360에서 열면 문서 폭이 374다. 미리보기 칸을 숨겨도 같아 이 칸 때문이 아니다

### 확인 안 함
- Docker로 띄운 실제 서버에서의 저장과 이미지 내려받기(서버 쪽은 실제 DB·Redis·파일을 쓰는 통합 테스트로만 확인)
- 전체 방송·검색·팔로잉 화면의 카드 모양(같은 부품이고 값 전달은 테스트로 확인)

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

경로 줄임: `channel/`·`broadcast/`·`follow/`는 `backend/src/{main,test}/java/com/livestream/` 아래, `components/`·`pages/`는 `frontend/src/` 아래다.

### AC 1 — Given 방송하기 화면, When 1920×1080 이미지를 고르고 저장하면, Then 1280×720으로 저장되어 칸에 보이고 새로고침해도 남는다. 5초 재조회 중에도 옛 이미지로 돌아가지 않는다. 고르기·취소·거르는 이유는 프로필과 같고 319×180은 거절된다

✅ 충족 (테스트 ✅ / 수동 확인 ✅)
- 크기: `should make a 1280x720 JPEG from a 1920x1080 file…`(`components/prepareChannelImage.test.ts:81`)이 그린 영역과 캔버스 크기를 단언한다. `should store a 1280x720 file…`(`channel/ChannelImageIntegrationTest.java:197`)이 저장된 파일을 다시 읽어 1280×720을 확인한다
- 새로고침해도 남음: 같은 통합 테스트가 실제 DB에서 채널을 다시 읽어 `images.preview`가 새 이름인 것을 단언한다. 구현은 `channel/ChannelImageService.java`의 `updateImage`와 `ChannelMapper.xml`의 `updatePreviewImage`
- 칸에 보임: `pages/StudioBroadcastPage.test.tsx:467`
- 재조회: `pages/StudioBroadcastPage.test.tsx:504`. 5초 재조회가 떠난 것을 호출 횟수로 확인한 뒤 저장하고, 옛 응답이 늦게 와도 새 이미지인 것을 단언한다. 구현은 `components/myChannelCache.ts`의 `cancelQueries`
- 고르기·취소·이유: `pages/StudioBroadcastPage.test.tsx:449`, `:528`. 형식·용량·화소 검사는 종류를 가리지 않는 같은 코드다(`components/prepareChannelImage.ts`)
- 경계: 화면 320×180 받음 / 319×180 거절과 문구(`components/prepareChannelImage.test.ts:91`), 서버 320×180·1280×720 받음 / 319×180·320×179·1281×720·1280×721 거절(`channel/ChannelImageKindTest.java:68`). 1920×1080은 예시값
- 수동 확인: `## 화면 확인` 절에 절차(창 없는 Chrome, 실제 화면 부품, 모의 응답)와 결과(받은 JPEG의 SOF0 1280×720, 네 변의 색과 가운데 원의 위치, 저장 6초 뒤에도 새 이미지, 319×180 문구)가 있다. 기록으로 판정했고 화면을 다시 열어 보지는 않았다

### AC 2 — Given 방송 중이고 미리보기 이미지가 있는 채널, When 메인·전체 방송·검색·팔로잉 화면을 새로 열면, Then 썸네일 대신 그 이미지가 보인다. 없는 채널은 썸네일이 보인다

✅ 충족
- 카드: `components/LiveCard.test.tsx:23`(미리보기만 부르고 보인다), `:34`(없으면 썸네일이 보인다). 구현 `components/LiveCard.tsx`의 `photoUrl`
- 네 화면 전달: `pages/HomePage.test.tsx:106`, `pages/LivesPage.test.tsx:51`, `pages/SearchPage.test.tsx:105`, `pages/FollowingPage.test.tsx:69`. 프로필에 다른 이름을 넣어 두 값이 바뀌면 실패한다
- 서버 값: `broadcast/BroadcastSearchIntegrationTest.java:137`이 실제 DB로 네 조회(메인·집계가 멈춘 때·전체 방송·검색)를 각각 단언한다. `:189`가 응답 항목, `channel/ChannelImageIntegrationTest.java:606`과 `follow/FollowServiceTest.java:267`이 팔로잉을 본다. 구현 `BroadcastMapper.xml:73`, `:97`
- 새로 열 때: 검색은 `staleTime: Infinity`라 다시 읽기 표시가 필요하고 `components/ChannelImagePicker.test.tsx:99`가 요청 2번과 새 이미지를 단언한다

### AC 3 — Given 미리보기 이미지를 불러오지 못함, When 카드를 그리면, Then 썸네일이 보이고, 썸네일도 없으면 기본 그림이 보인다

✅ 충족
- 테스트: `components/LiveCard.test.tsx:45`(실패 → 썸네일, 다시 그려도 실패한 주소를 부르지 않음), `:59`(둘 다 실패 → 이미지 요청 없음, 기본 그림)
- 구현: `components/LiveCard.tsx`의 `failed` 목록
- 근거: 단계마다 부르는 주소 목록 전체를 `toEqual`로 단언해 순서가 어긋나면 실패한다

### AC 4 — Given 미리보기 이미지가 있는 채널, When 방송을 끝내고 다시 시작하면, Then 같은 이미지가 보인다. 지우면 새로 열 때 바로 썸네일이 보인다(그동안에도 썸네일은 5분마다 만들어진다)

✅ 충족
- 다시 시작: `broadcast/BroadcastSearchIntegrationTest.java:159`가 실제 DB에서 방송을 끝내고 새로 만든 뒤(id가 다름을 확인) 같은 이름을, 지운 뒤 null을 단언한다
- 지우기: `channel/ChannelImageIntegrationTest.java:325`(미리보기만 비움), `pages/StudioBroadcastPage.test.tsx:486`, `components/LiveCard.test.tsx:34`(null이면 썸네일). 저장과 삭제는 같은 `onSuccess`로 다시 읽기를 표시한다(`components/ChannelImagePicker.tsx`)
- 썸네일 계속 생성: `broadcast/BroadcastSearchIntegrationTest.java:180`. `ThumbnailRound.run()`이 대상을 고르는 `findLiveBroadcasts`에 채널 이미지 조건이 없다
- 뺀 경계(5분): 성립한다. `ThumbnailRound.java`는 바뀌지 않았고 `broadcast/ThumbnailRoundTest.java:95`(4분 59초), `:105`(정확히 5분)가 있다

### AC 5 — Given 만든 지 1시간이 지난 미리보기 이미지, When 정리 작업이 돌면, Then 쓰이는 것은 남고 바꾸거나 지운 것은 없어진다

✅ 충족
- 테스트: `channel/ChannelImageIntegrationTest.java:474`. 실제 DB와 파일로 바꾼 것·쓰는 것·지운 것을 61분 전으로 만들고, 2개가 지워지고 쓰는 것만 남는 것을 단언한다
- 구현: `ChannelMapper.xml`의 `findImageNames`에 `preview_image`가 있다. 빠지면 쓰는 파일도 지워져 이 테스트가 실패한다
- 뺀 경계(59분·61분): 성립한다. 나이 판정은 종류를 보지 않고(`channel/ChannelImagePurger.java`), `:455` 테스트가 59분은 남고 61분은 지워지는 것을 본다

### AC 6 — Given 프로필을 5번 올린 채널, When 1분 안에 미리보기 이미지를 올리면, Then 429다. 세 종류가 한도를 함께 쓴다

✅ 충족
- 테스트: `channel/ChannelImageIntegrationTest.java:576`(프로필 5번 성공 뒤 미리보기 429 `IMAGE_RATE_LIMITED`), `:229`(세 종류를 섞어 5번째까지 성공, 6번째는 세 종류 모두 거절)
- 구현: `channel/ChannelImageService.java:32` `rateLimiter.check(channelId)`
- 1분이 지나면 풀리는 것은 이 이슈가 바꾸지 않은 #177의 제한기이고, 같은 파일의 `minutePasses`가 55초·65초로 본다
- 변이 검사: 아래 절. 장치를 망가뜨리면 두 테스트가 모두 실패한다

### 요약

AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0

### 변이 검사

`rateLimiter.check(channelId)`를 종류마다 따로 세게(`channelId * 1000 + kind.ordinal()`) 바꾸고 `ChannelImageIntegrationTest`를 돌렸다. 29개 중 3개 실패.

| 실패한 테스트 | 예상 | 실패 이유 |
| --- | --- | --- |
| `should count the three kinds together and reject every kind when five uploads were made in a minute` | 예상함 | 6번째가 거절되지 않음(`:238`) |
| `should answer 429 IMAGE_RATE_LIMITED for a preview when five profiles were uploaded within a minute` | 예상함 | 429가 아니라 400 |
| `should reject a valid image after five invalid ones but still allow deleting` | 예상하지 못함 | 프로필 5번 뒤 배너를 올리는 #177 테스트라 같은 장치를 본다. 변이가 하나뿐이라 원인은 섞이지 않는다 |

되돌린 뒤 `git status --short`가 비었고, 같은 테스트를 다시 돌려 통과했다.

### "기존 구현으로 통과" 테스트 3개

셋 다 실제로 검사한다. 가짜가 아니다.

| 테스트 | 판단 |
| --- | --- |
| `LiveCard — should show the thumbnail when the channel has no preview image` (`components/LiveCard.test.tsx:34`) | AC 2·4를 맡는다. 부른 주소가 썸네일 하나뿐이고, 읽은 뒤 숨김이 풀리고 기본 그림이 없는 것까지 단언한다 |
| `ChannelImageKind.of — should reject with INVALID_INPUT…` (`channel/ChannelImageKindTest.java:33`) | 예외 종류와 코드 `INVALID_INPUT`을 단언한다. AC를 직접 맡지 않고 에러 케이스 표의 400을 지킨다 |
| `should answer 400 INVALID_INPUT when the kind is thumbnail` (`channel/ChannelImageIntegrationTest.java:566`) | 약관에 동의한 스트리머로 PUT과 DELETE 둘 다 상태 400과 코드를 단언한다. 역시 에러 케이스 표를 지킨다 |

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음

### 실행한 명령 목록

```
1. git status --short; cat docs/result/scenarios/issue-178.md; git diff main...HEAD --stat → 작업 트리 깨끗함, 파일 59개 변경
2. git diff main...HEAD (구현 / 테스트 나눠서)          → 구현과 테스트 본문 확인
3. cat ChannelImage{Service,Kind,Purger,RateLimiter,Jpeg}.java, ThumbnailRound.java, ChannelImagePicker.tsx, LiveCard.tsx, prepareChannelImage.ts(.test.ts), myChannelCache.ts → 구현 확인
4. grep -n DisplayName / it('should …                   → 위 테스트들의 위치 확인
5. (변이) ./gradlew test --tests "ChannelImageIntegrationTest*" → 종료 코드 1, 29개 중 3개 실패
6. git restore ChannelImageService.java; git status --short → 변경 없음, 32줄이 원래대로
7. ./gradlew test --tests ChannelImageIntegrationTest* ChannelImageKindTest* BroadcastSearchIntegrationTest* FollowServiceTest* ThumbnailRoundTest* → 종료 코드 0, 112개 통과
8. npx vitest run LiveCard ChannelImagePicker prepareChannelImage HomePage LivesPage SearchPage FollowingPage StudioBroadcastPage → 파일 8개, 164개 통과
```

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 저장 구조 `channel.preview_image`(NULL 허용, 기존 행 그대로) — `backend/src/main/resources/db/migration/V33__add_channel_preview_image.sql`
- ✅ API `PUT·DELETE /api/studio/images/{kind}`의 `preview` — `ChannelImageKind.java`, `ChannelImageService.java`
- ✅ 채널 응답 `images.preview` — `ChannelImages.java`, `Channel.java`, `ChannelService.java`, `ChannelMapper.java`, `ChannelMapper.xml`
- ✅ 목록 항목 `previewImage` — `BroadcastListItem.java`, `BroadcastListRow.java`, `BroadcastMapper.xml`, `FollowingChannel.java`, `FollowService.java`, `FollowMapper.xml`
- ✅ 정리 작업이 새 열을 본다 — `ChannelMapper.xml`(`findImageNames`)
- ✅ 화면 타입·부품·네 화면·방송하기 — `api/{broadcasts,channels,follows}.ts`, `ChannelImagePicker.tsx`·`.module.css`, `prepareChannelImage.ts`, `LiveCard.tsx`, `HomePage.tsx`, `LivesPage.tsx`, `SearchPage.tsx`, `FollowingPage.tsx`, `StudioBroadcastPage.tsx`·`.module.css`
- ✅ 멈춤 조건에 걸린 것 없음(목록 경로는 이미 읽는 행의 열 하나, `nginx.conf`·`ThumbnailFiles.java`·`ThumbnailRound.java` 변경 없음) — `git diff main...HEAD --stat`
- ✅ 기존 테스트: 없는 종류의 예시 값과 이름만 `thumbnail`로 교체(이슈가 정한 예외) — `ChannelImageKindTest.java`, `ChannelImageIntegrationTest.java`
- ✅ 기존 테스트: 응답에 새 필드 추가(이슈가 정한 예외) — `FollowControllerTest.java`
- ✅ 기존 테스트의 준비 코드(생성자 인자, 예시 값, 가짜 API, 매퍼 위임)만 바뀜. 지우거나 느슨해진 단언 없음 — 나머지 수정된 테스트 파일
목록에 있으나 바뀌지 않음:
- `ChannelResponse.java`(안에 든 `ChannelImages`만 바뀌면 되어 고칠 것이 없다)
- 정리 작업 클래스 `ChannelImagePurger.java`(`findImageNames`가 세 열을 읽어 고칠 것이 없다)

### 🔴 1 — 방송하기에서 이미지를 고른 뒤 서버가 7초쯤 응답하지 못하면 화면 전체가 오류 문구로 바뀌고 고른 파일이 사라진다
- 위치: `frontend/src/pages/StudioBroadcastPage.tsx:60`(이번에 고르기 부품을 넣은 곳은 `:313` 부근)
- 상황: 미리보기 이미지를 고르고 아직 저장하지 않았거나, 저장을 눌렀는데 서버 장애로 실패해 이유와 고른 파일이 보이는 상태다. 5초마다 하는 내 채널 조회가 처음과 재시도 3번(1·2·4초 간격) 모두 실패한다 → 방송하기 화면 전체가 "잠시 후 다시 시도해 주세요" 한 줄로 바뀐다. 조회가 되살아나면 화면이 새로 만들어져 고른 파일과 실패 이유가 없다
- 근거: `useQuery`는 받아 둔 값이 있어도 다시 읽기가 실패하면 `isError`가 된다. 60행이 그때 `BroadcastInfo`를 통째로 없애므로 `ChannelImagePicker`의 `picked` 상태도 사라진다. 설치된 query-core 5.106.1로 확인했다: 값이 있는 조회가 5초에 처음 실패하고 12초에 `isError=true data=channel`이 됐다
- 어긋난 기준: 확정 사양 3절 "올리지 못하면 앞의 이미지가 그대로 보이고, 이유와 함께 고른 파일이 남아 다시 누를 수 있다", AC 1 "고르기는 프로필과 같고". 프로필을 고르는 `ChannelManagePage.tsx`는 #177에서 같은 이유로 `!channel.data`일 때만 오류 문구를 보이게 고쳤다
- 등급: 60행은 이 이슈 전부터 있었고 저장된 데이터는 틀어지지 않는다. 그래도 🔴로 본 것은 고른 파일을 이 화면에 처음 둔 것이 이번 변경이고, 5초 재조회 때문에 7초 넘는 장애면 반드시 일어나며, 사양이 정한 실패 동작이 깨지기 때문이다. #177 리뷰는 채널 관리의 비슷한 경로(저장에 성공한 직후 조회만 실패)를 ⚪로 봤다
- 고칠 방향: 채널 관리처럼 값이 없을 때만 오류 문구를 보인다. 고친 코드는 돌려 보지 않았다
- 제안 시나리오:
- [ ] [예외] `StudioBroadcastPage` — should keep the picked preview with 저장 and 취소 when the 5-second channel lookup and its three retries all fail after the file is picked

### 🔴 2 — 저장하는 동안 떠 있던 방송 검색이 저장 뒤에 옛 값으로 끝나면, 검색 결과를 다시 열어도 옛 카드가 계속 보인다
- 위치: `frontend/src/components/ChannelImagePicker.tsx:73`
- 상황: 방송 중인 스트리머가 검색 결과에서 방송하기로 와 5분 넘게 있다가(받아 둔 검색 결과가 지워진다) 미리보기 이미지를 저장하고 바로 뒤로 간다. 검색 요청은 저장이 반영되기 전 값을 읽었고, 그 답은 저장 응답보다 늦게 온다 → 그 뒤 카드를 눌러 채널에 갔다가 뒤로 와서 같은 결과를 다시 열어도 요청이 나가지 않고 옛 이미지(지웠으면 지운 이미지)가 보인다. 새로고침하거나 새로 검색해야 바뀐다
- 근거: `invalidateQueries(..., refetchType: 'none')`는 표시만 하고 떠 있는 요청을 끊지 않는다. 요청이 성공하면 라이브러리가 그 표시를 지운다(query-core `query.js`의 `successState`, `isInvalidated: false`). `SearchPage.tsx:20`은 `staleTime: Infinity`라 표시가 없으면 다시 읽지 않는다. 같은 순서를 만들어 돌렸더니 다시 연 결과가 `old`, 요청 횟수는 1번이었다. `['channel', id]`와 `['following']`은 `staleTime`이 0이라 표시가 지워져도 다음에 열 때 읽는다
- 어긋난 기준: 이슈 "저장·삭제 뒤 방송 목록 조회도 다음에 열 때 다시 읽도록 표시한다", PRD C7 "저장한 뒤", AC 2·4
- 등급: 요청 둘이 겹쳐야 해서 드물고 저장된 값은 맞다. 늦게 온 응답 때문에 보이는 상태가 실제와 달라지는 경우라 드물다는 이유로 내리지 않았다
- 고칠 방향: 저장 응답이 왔을 때 아직 떠 있는 검색 요청만 끊고 다시 보낸다. 값이 없는 조회를 끊기만 하고 `refetchType: 'none'`으로 두면 열려 있는 검색 화면이 빈 채로 멈추므로 다시 보내는 것까지 함께 해야 한다. `/api/search/`는 nginx가 담아 두지 않아 바로 다시 읽어도 새 값이다. 이미 다 받은 화면은 저절로 바꾸지 않는다(사양 3절). 고친 코드는 돌려 보지 않았다
- 제안 시나리오:
- [ ] [경계] `ChannelImagePicker` — should show the new preview in the reopened search results when a search held open before saving answers with the old preview after the save response

### 🟡 1 — 읽지 못하면 기본 그림으로 바꾸는 코드가 부품 안에 한 벌 더 생겼다
- 위치: `frontend/src/components/ChannelImagePicker.tsx:38`(`PreviewImage`), 같은 코드는 `frontend/src/components/ProfileImage.tsx:12`
- 어긋난 규칙: PRD C7 "이미지를 보이는 부품 하나가 못 불러오면 기본 그림으로 바꾼다"
- 내용: `failed` 상태, `!image || image === failed` 판정, `onError`가 `ProfileImage`와 같다. 다른 것은 기본 그림과 `alt`뿐이다. 동작은 맞다
- 바꿀 방향: 기본 그림과 `alt`를 받는 부품 하나로 합치거나, 고르기 칸에서만 쓰는 부품이라 따로 둔다고 정한다

### 요약
🔴 2 / 🟡 1 / ⚪ 0 · 범위 ❌ 0

### 문제없다고 본 것
- 프로필과 미리보기 이름의 자리: 레코드의 자리와 SELECT의 열 순서가 네 방송 목록 조회와 팔로잉 조회 모두 같다. `FollowService.withDefaultTitle`도 옮긴다
- 정리 작업: `findImageNames`가 세 열을 읽고, 파일 목록을 먼저 읽는 순서는 그대로다
- 자르기 계산: 너비 320~2999, 높이 180~1699에서 최소 크기를 잘못 거절하는 경우 0건, 화면이 만드는 320~1280 너비의 크기를 서버가 비율로 거절하는 경우 0건
- 카드의 그림 순서: 실패한 주소를 모두 기억해 미리보기 → 썸네일 → 기본 그림으로 한 번씩만 부른다. 이름이 바뀌면 새 주소를 부른다
- 권한과 횟수 제한: 새 종류도 같은 경로와 같은 `rateLimiter.check(channelId)`를 지난다. nginx의 1MB 제한은 접두 경로라 `preview`에도 걸린다
- 태그·카테고리 저장과 겹침: 바꾼 값만 캐시에 옮기고 옮기기 전에 진행 중인 조회를 끊어 서로 덮지 않는다

### 판단하지 않은 것
- 프로필 이미지를 저장해도 채널 검색 결과(`['channel-search']`, `staleTime: Infinity`)에는 다시 읽기 표시가 없다. #177의 범위이고 이번 diff가 바꾸지 않았다. 뒤로 가서 연 채널 검색에 옛 프로필이 보일 수 있으니 따로 다룰지 정한다
- 방송 제목·태그·카테고리를 저장해도 방송 검색에 표시하지 않는다. 이 이슈가 요구하지 않는다
- 방송하기의 쓰던 제목도 🔴 1과 같은 장애에서 사라진다. 이 이슈 전부터 있던 경로라 따로 세지 않았다. 60행을 고치면 함께 막힌다
- `docs/design.md`의 표 한 줄은 코드가 아니라 범위 대조에 넣지 않았다. 시나리오 문서의 `## 범위 확인`에 적혀 있다
- AC 충족 여부는 `harness:ac-verifier`, 비밀값·의존성·로그는 `/harness:security-review`의 몫이다

### 실행한 명령 목록
테스트와 빌드는 돌리지 않았다. 임시 스크립트는 저장소 밖에 두었다.
```
1. git status --short; git log main..HEAD; git diff main...HEAD --stat; git diff main...HEAD -- backend/src/main, frontend/src → 변경 범위와 운영 코드 확인
2. grep·sed docs/result/prd/channel.md(C6·C7), docs/conventions.md, docs/result/spec-fixed.md(3절 채널 이미지) → 기준 확인
3. cat ChannelImage{Service,Kind,Purger,Jpeg}.java, ChannelImagePicker.tsx, myChannelCache.ts, LiveCard.tsx, prepareChannelImage.ts, ProfileImage.tsx → 구현 확인
4. grep profile_image·profileImage·BroadcastListRow·FollowingChannel·ChannelImages → 새 값을 옮겨야 할 곳에 빠진 것 없음
5. grep queryKey·staleTime(frontend/src) → 방송 검색과 채널 검색이 staleTime: Infinity
6. grep location·proxy_cache infra/nginx/nginx.conf → /api/search/는 담아 두지 않음, /api/studio/images/는 접두 경로
7. git diff --diff-filter=M -U0의 지운 줄, 바뀐 기존 테스트의 diff → 지우거나 느슨해진 단언 없음
8. node -e(자르기 계산) → 잘못된 거절 0건
9. grep isInvalidated·cancelRefetch query-core/build/modern/query.js → 성공하면 표시가 지워짐
10. node q.mjs(검색 조회 중 무효화) → 다시 연 결과 old, 요청 1번. 같은 스크립트의 재조회 실패 부분은 서버 환경으로 돌아 재조회가 나가지 않아 결과로 쓰지 않음
11. node q2.mjs(window를 두고 5초 재조회 실패) → 12초에 isError=true, 값은 남음
12. git blame StudioBroadcastPage.tsx:59-61; grep issue-177.md → 60행은 이 이슈 전 코드, 채널 관리는 #177에서 고침
```

### 결함 처리
- 🔴 1 — 고침: 받아 둔 채널이 있으면 재조회가 실패해도 화면을 그대로 둔다. 재현 테스트가 고치기 전에 실패하고 고친 뒤 통과했다
- 🔴 2 — 고침: 저장 응답이 왔을 때 아직 답이 없는 방송 검색은 끊고 다시 보낸다. 이미 다 받은 검색은 표시만 한다. 재현 테스트가 고치기 전에 실패하고 고친 뒤 통과했다
- 화면 테스트 709개 전부 통과(고친 뒤 전체 실행)

---

## 리팩터

- 고친 것: 없음
- 점검: 리뷰의 🟡 1 하나. 같은 실패 처리가 `PreviewImage`·`ProfileImage`·`ChannelBanner` 세 곳에 있다
- 손대지 않은 것: 하나로 합치려면 이번 이슈가 바꾸지 않은 `ProfileImage.tsx`·`ChannelBanner.tsx`를 고쳐야 한다. 리팩터 대상 파일 밖이라 장부에 남겼다
- 테스트: 코드를 바꾸지 않아 다시 돌리지 않았다. 기준선은 결함을 고친 뒤의 화면 테스트 709개 통과다

---

## 보안 점검

스캔 생략 — security-scope: 해당 파일 없음

- 백엔드 테스트 1547개 실패 0·건너뜀 0, 화면 테스트 709개 통과. 빌드·린트·부하 측정 검사 통과(종료 코드 0)

전체 검증: {verify} 통과, 코드 지문 58526c64202f89e5f7f8acfbabc6c97688f923bb

---

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
