# 이슈 #177 — 채널에 프로필 이미지와 배너를 올린다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/177
> PRD: `docs/result/prd/channel.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- C6(올린 이미지는 배포 전에는 서버 디스크에 둔다): 저장 구조, API, 오류 코드, 횟수 제한, 정리 작업, nginx가 내주는 주소
- C7(브라우저가 줄이고 서버가 확인해 다시 저장한다): 자르기와 줄이기, 서버의 크기 확인, 화면 부품, 저장한 뒤의 캐시(받아 둔 응답) 갱신
- 확정 사양 3절 "채널 이미지"가 화면 동작의 기준이다

새 라이브러리는 없다. 서버의 JPEG 처리는 자바 기본 기능(ImageIO), 화면의 자르기는 브라우저 캔버스로 한다.

### 저장 구조

- `V32__add_channel_images.sql`: `ALTER TABLE channel ADD (profile_image VARCHAR2(22), banner_image VARCHAR2(22))`. 둘 다 NULL을 허용하고 기존 행은 NULL(올린 것 없음)이다. 파일 이름 22자만 담는다. 확장자와 주소는 담지 않는다
- Docker 볼륨 `channel-images` → 컨테이너의 `/channel-images`. api-1·api-2는 읽기·쓰기, nginx는 읽기 전용. 폴더는 `backend/Dockerfile`이 `app` 사용자 소유로 만든다
- Redis 키: `channel:image:rate:{channelId}`(올린 시각을 담은 정렬 집합, 24시간 뒤 만료), `channel:image:purge:lock`(정리 작업 잠금, 50분, 풀지 않는다)

### 타입 — 백엔드 (`com.livestream.channel`)

```java
enum ChannelImageKind {
    PROFILE(320, 320), BANNER(1200, 300);
    static ChannelImageKind of(String pathValue);     // "profile"·"banner"가 아니면 INVALID_INPUT
    boolean accepts(int width, int height);           // 정한 크기의 1/4 이상, 정한 크기 이하, 비율은 세로 1픽셀 차이까지
}

record ChannelImages(String profile, String banner) {}   // 올린 것이 없으면 null
// ChannelResponse 끝에 ChannelImages images를 더한다

@RestController class ChannelImageController {
    @PutMapping("/api/studio/images/{kind}")
    ChannelResponse upload(LoginMember loginMember, String kind, String contentType, InputStream body);
    @DeleteMapping("/api/studio/images/{kind}")
    ChannelResponse delete(LoginMember loginMember, String kind);
}

@Service class ChannelImageService {
    // 내 채널 찾기 → 횟수 세기 → 본문을 1MB까지 읽기 → 확인하고 새 JPEG로 만들기 → 파일 공개 → 열 바꾸기 → 채널을 다시 읽어 응답
    ChannelResponse upload(long memberId, ChannelImageKind kind, String contentType, InputStream body);
    ChannelResponse delete(long memberId, ChannelImageKind kind);     // 열만 비운다. 이미 비어 있어도 같은 응답
}

final class ChannelImageJpeg {
    static byte[] reencode(byte[] received, ChannelImageKind kind);   // 가로·세로를 먼저 본다. 맞지 않으면 IMAGE_INVALID
}

@Component class ChannelImageFiles {                  // 저장·목록·삭제를 여기에만 둔다(R2로 바꿀 때 고칠 곳)
    String save(byte[] jpeg);                         // 새 이름 22자를 돌려준다. 쓰지 못하면 IMAGE_STORE_UNAVAILABLE
    List<String> findCreatedBefore(Instant cutoff);   // 파일 이름. 쓰다 만 임시 파일도 든다
    void delete(String fileName);
}

@Component class ChannelImageRateLimiter {
    void check(long channelId);                       // 1분 5번, 24시간 20번을 스크립트 하나로 판정하고 기록한다. 넘으면 IMAGE_RATE_LIMITED
}

@Component class ChannelImagePurger {
    OptionalInt purge();                              // 잠금을 못 잡으면 empty, 잡았으면 지운 파일 수
}
class ChannelImagePurgeScheduler                      // 1시간마다. 실패는 로그만 남기고 다음 회차를 기다린다
```

기존 타입에 더하는 것

- `ChannelMapper`: `updateProfileImage(long id, String name)`, `updateBannerImage(long id, String name)`(name이 null이면 비운다), `findImageNames(): List<String>`(두 열에 있는 이름 전부)
- `BroadcastListRow`·`BroadcastListItem`·`FollowingChannel`·`ChannelSearchItem` 끝에 `String profileImage`. 네 조회 모두 이미 `channel`을 읽어 왕복이 늘지 않는다
- `MyInfoResponse(long id, String email, String nickname, Role role, String profileImage)`, `MemberMapper.findMyInfo(long id): Optional<MyInfoResponse>`(회원에 `channel`을 LEFT JOIN), `MemberService.findMe(long memberId): MyInfoResponse`. 로그인·가입·닉네임 변경의 `MemberResponse`는 그대로다

### 타입 — 화면

```ts
// api/channels.ts
type ChannelImageKind = 'profile' | 'banner'
interface ChannelResponse { …; images: { profile: string | null; banner: string | null } }
uploadChannelImage(kind: ChannelImageKind, image: Blob): Promise<ChannelResponse>   // Content-Type: image/jpeg
deleteChannelImage(kind: ChannelImageKind): Promise<ChannelResponse>
// api/members.ts
interface MyInfoResponse extends MemberResponse { profileImage: string | null }
fetchMe(): Promise<MyInfoResponse>
// BroadcastItem · FollowingChannel · ChannelSearchItem 에 profileImage: string | null

// components/channelImageUrl.ts — 주소를 만드는 유일한 곳
channelImageUrl(name: string): string                                               // /images/{name}.jpg

// components/prepareChannelImage.ts
cropArea(width: number, height: number, kind: ChannelImageKind): { x; y; width; height }   // 가운데 기준
prepareChannelImage(file: File, kind: ChannelImageKind): Promise<Blob>              // 거르면 ImageRejectedError(message가 화면 문구)
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| `kind`가 `profile`·`banner`가 아님 | `INVALID_INPUT` | 400 |
| `Content-Type`이 `image/jpeg`가 아님, JPEG로 풀 수 없음, 크기나 비율이 맞지 않음 | `IMAGE_INVALID` | 400 |
| 본문이 1,048,576바이트를 넘음 | `IMAGE_TOO_LARGE`(nginx가 먼저 막으면 본문이 JSON이 아니다) | 413 |
| 직전 1분에 5번 또는 직전 24시간에 20번을 이미 올림 | `IMAGE_RATE_LIMITED` | 429 |
| 폴더가 없거나 쓸 수 없음 | `IMAGE_STORE_UNAVAILABLE` | 503 |
| 비로그인 / 일반 회원 / 약관에 동의하지 않은 스트리머 | `UNAUTHENTICATED` / `FORBIDDEN` / `STUDIO_TERMS_NOT_AGREED`(기존 장치) | 401 / 403 / 403 |

화면이 먼저 거르는 이유의 문구는 C7에 적힌 다섯 가지 그대로다. 413은 상태 코드로 "이미지가 너무 큽니다"를 보인다.

### 컴포넌트 Props

- `ProfileImage({ image, iconClassName, photoClassName }: { image: string | null | undefined; iconClassName: string; photoClassName: string })`: 이미지가 없거나 불러오지 못하면 기본 그림
- `ChannelBanner({ image }: { image: string | null | undefined })`: 없거나 불러오지 못하면 아무것도 그리지 않는다. 1200×300 비율
- `ChannelImagePicker({ kind, channel, notes }: { kind: ChannelImageKind; channel: ChannelResponse; notes: string[] })`: 채널 관리에서 프로필과 배너가 같이 쓴다. 저장된 이미지가 있으면 수정·삭제, 고른 파일이 있으면 저장·취소만 보인다
- `LiveCardData`에 `profileImage?: string | null`

### nginx

- `location ~ "^/images/([A-Za-z0-9_-]{22}\.jpg)$"`: `/channel-images`에서 내준다. `Cache-Control: public, max-age=31536000, immutable`, `X-Content-Type-Options: nosniff`. 그 밖의 `/images`·`/images/…`는 404
- `location /api/studio/images/`: `client_max_body_size 1m`. 요청 수 제한과 넘기는 헤더는 `/api/`와 같다. 기존 캐시 키와 시간은 그대로다

### 판단이 갈렸던 지점

- 저장 응답은 열을 바꾼 뒤 채널을 다시 읽어 만든다. 처음 읽은 값으로 만들면 프로필과 배너를 거의 같이 저장할 때 응답에 옛 배너가 실린다. 올리기 한 번에 조회가 하나 더 든다(사람이 많이 부르는 경로가 아니다)
- 화면은 응답에서 방금 바꾼 종류의 이미지만 캐시에 넣는다(소셜 링크와 같은 방식). 두 저장의 응답 순서가 바뀌어도 서로 덮지 않는다
- 받은 JPEG는 새 RGB 그림에 옮겨 그린 뒤 저장한다. 붙어 있던 색 정보까지 떨어진다
- 정리 작업은 폴더의 일반 파일을 모두 본다. 서버가 쓰다 꺼져 남은 임시 파일도 1시간 뒤 지워진다
- 내 채널 홈의 배너는 지금 "배너 설정하기" 상자가 있는 자리에 보인다
- "배너 설정하기"는 채널 조회가 `STUDIO_TERMS_NOT_AGREED`로 거절됐을 때도 보인다. 그 밖의 실패에서는 숨긴다

### 이 이슈에서 만들지 않는 것

- 미리보기 이미지(`preview` 종류, `preview_image` 열, `previewImage` 필드)는 #178이다. PRD의 표에서 그 부분만 뺐다
- R2 연결은 배포할 때 한다

---

## 범위 확인

| 이슈의 "건드리는 것" | 이 시그니처 |
| --- | --- |
| `channel` 열 2개, 볼륨, Redis 키 2개 | 같다 |
| API 2개 추가, 응답 필드 추가, 새 오류 코드 4개 | 같다 |
| 고칠 기존 파일 | 같다. 새 파일은 위 타입에 적은 것뿐이다 |
| 목록 밖 | `docs/design.md` 5절 공통 부품 표에 새 부품 세 줄(이미지 고르기, 프로필 이미지, 배너). 코드가 아닌 문서다 |

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChannelImageKind.of` — should return the kind when the path value is profile or banner
- [x] [정상] `ChannelImageJpeg.reencode` — should return a JPEG of the same size without the GPS position and the trailing data when the received JPEG has both
- [x] [정상] `ChannelImageFiles.save` — should publish each image under a new 22-character name and leave no temporary file when two images are saved
- [x] [정상] `ChannelImageService.upload` — should store the image and change only the profile of the caller's channel when a streamer uploads a profile
- [x] [정상] `ChannelImageService.upload` — should answer with a new name and keep the banner, the channel name and the description when a profile is replaced
- [x] [정상] `ChannelImageService.delete` — should clear only the given kind and answer the same when it is already empty
- [x] [정상] `ChannelImageRateLimiter.check` — should keep other channels open when one channel has used up its uploads
- [x] [정상] `ChannelImagePurger.purge` — should delete only the unused files made 61 minutes ago when a used file, old unused files and an unused file made 59 minutes ago exist
- [x] [정상] `PUT /api/studio/images/{kind}` — should answer 200 with the images of the channel when a streamer sends a JPEG
- [x] [정상] `ChannelService.find` — should include the image names or null for each kind when the channel is read
- [x] [정상] `ChannelService.find` — should read the database once when the channel is offline
- [x] [정상] `BroadcastListService.list` — should read the live rows once when a page of the main list is requested
- [x] [정상] `BroadcastMapper` — should read the profile image in the main, fallback, explore and search rows when a live channel has one
- [x] [정상] `BroadcastListItem.of` — should carry the profile image of the row
- [x] [정상] `FollowService.following` — should include the profile image of the followed channel
- [x] [정상] `ChannelMapper.searchChannels` — should include the profile image of the found channel
- [x] [정상] `MemberService.findMe` — should include the profile image of my channel or null when there is no channel or no image
- [x] [정상] `nginx /images` — should serve a stored image as JPEG with a one-year immutable cache header and nosniff
- [x] [정상] `uploadChannelImage` — should send the image as image/jpeg with PUT
- [x] [정상] `cropArea` — should take the center of the image in the ratio of the kind
- [x] [정상] `prepareChannelImage` — should draw the center of a 1600x900 file on white at 320x320 with quality 0.9
- [x] [정상] `prepareChannelImage` — should not enlarge the image when the cropped area is smaller than the target
- [x] [정상] `ProfileImage` — should show the uploaded image, or the default picture when there is none
- [x] [정상] `ChannelBanner` — should show the uploaded banner, or nothing when there is none
- [x] [정상] `ChannelManagePage` — should show the cropped image without uploading and offer only 저장 and 취소 when a file is picked
- [x] [정상] `ChannelManagePage` — should show the new image with 삭제 when the picked file is saved
- [x] [정상] `ChannelManagePage` — should return to the previous image when 취소 is clicked
- [x] [정상] `ChannelManagePage` — should show the default picture without asking when 삭제 is clicked
- [x] [정상] `ChannelManagePage` — should label the banner button 배너 추가 without a banner and 배너 수정 with one, and show the file guidance for both kinds
- [x] [정상] `ChannelManagePage` — should update both cached copies of my channel and read my info again when an image is saved
- [x] [정상] `Header` — should show my profile image on the menu button
- [x] [정상] `StudioHeader` — should show my profile image on the menu button
- [x] [정상] `MyChannelPage` — should show my profile image, and the banner only on the 홈 tab
- [x] [정상] `MyChannelPage` — should lead to the channel management page from 배너 설정하기 when a streamer or an operator has no banner
- [x] [정상] `MyChannelPage` — should show 배너 설정하기 and ask for the terms first when the streamer has not agreed
- [x] [정상] `ChannelPage` — should show the profile image, and the banner below the social links
- [x] [정상] `LiveCard` — should show the profile image of the channel
- [x] [정상] `HomePage` — should pass the profile image to the live card
- [x] [정상] `LivesPage` — should pass the profile image to the live card
- [x] [정상] `SearchPage` — should show the profile image in both the broadcast and the channel results
- [x] [정상] `FollowingPage` — should show the profile image on the live card and in the channel row
- [x] [정상] `Sidebar` — should show the profile image of a followed channel

### 경계

- [x] [경계] `ChannelImageKind.accepts` — should accept 80x80 and 320x320 but reject 79x79 and 321x321 when the kind is profile
- [x] [경계] `ChannelImageKind.accepts` — should accept 300x75 and 1200x300 but reject 299x75, 300x74, 1201x300 and 1200x301 when the kind is banner
- [x] [경계] `ChannelImageKind.accepts` — should accept a height one pixel off the ratio but reject two pixels off
- [x] [경계] `ChannelImageService.upload` — should accept a body of 1048576 bytes but reject 1048577 bytes with IMAGE_TOO_LARGE
- [x] [경계] `ChannelImageRateLimiter.check` — should allow five uploads in a minute and reject the sixth without recording it when two servers share the count
- [x] [경계] `ChannelImageRateLimiter.check` — should reject while five uploads are 55 seconds old and allow when they are 65 seconds old
- [x] [경계] `ChannelImageRateLimiter.check` — should reject the 21st upload in 24 hours and allow it when the oldest one has passed 24 hours
- [x] [경계] `ChannelImageRateLimiter.check` — should allow exactly five when ten uploads arrive at the same time
- [x] [경계] `ChannelImagePurger.purge` — should run on only one server when two servers start at the same time
- [x] [경계] `nginx /api/studio/images` — should pass a body of 1048576 bytes to Spring and reject 1048577 bytes with 413
- [x] [경계] `prepareChannelImage` — should accept a crop of 80x80 or 300x75 but reject 79x79 or 299x75 with the minimum size in the message
- [x] [경계] `prepareChannelImage` — should accept a file of 5242880 bytes but reject 5242881 bytes
- [x] [경계] `prepareChannelImage` — should accept 25000000 pixels but reject more
- [x] [경계] `prepareChannelImage` — should lower the quality to 0.8 and 0.7 while the result is over 1048576 bytes and reject when it still is
- [x] [경계] `ProfileImage` — should show the new image when the name changes after the previous one failed to load
- [x] [경계] `ChannelManagePage` — should keep the unsaved channel name and the newer banner when the profile response arrives late
- [x] [경계] `ChannelManagePage` — should keep the saved image when an older channel lookup answers afterwards

### 예외

- [x] [예외] `ChannelImageKind.of` — should reject with INVALID_INPUT when the path value is neither profile nor banner
- [x] [예외] `ChannelImageJpeg.reencode` — should reject with IMAGE_INVALID when the body is empty, text, PNG or a JPEG cut off after its size
- [x] [예외] `ChannelImageJpeg.reencode` — should reject without decoding when the JPEG declares 65500x65500 pixels
- [x] [예외] `ChannelImageService.upload` — should reject with IMAGE_INVALID and leave the channel and the folder unchanged when the size or the ratio is wrong
- [x] [예외] `ChannelImageService.upload` — should count the upload and reject with IMAGE_INVALID when the content type is not image/jpeg
- [x] [예외] `ChannelImageService.upload` — should reject a valid image after five invalid ones but still allow deleting
- [x] [예외] `ChannelImageService.upload` — should not read the body when the upload limit is exceeded
- [x] [예외] `ChannelImageService.upload` — should reject with IMAGE_STORE_UNAVAILABLE and keep the previous image when the folder cannot be written
- [x] [예외] `ChannelImageRateLimiter.check` — should allow the upload when Redis cannot be reached
- [x] [예외] `ChannelImagePurger.purge` — should delete nothing when the database cannot be read
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 401 when not logged in
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 403 FORBIDDEN when a member without the streamer role calls
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 403 STUDIO_TERMS_NOT_AGREED when a streamer has not agreed to the terms
- [x] [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 400 INVALID_INPUT when the kind is preview
- [x] [예외] `nginx /images` — should answer 404 for a temporary file, the folder and any other name
- [x] [예외] `prepareChannelImage` — should reject a GIF without reading it
- [x] [예외] `prepareChannelImage` — should reject a text file renamed to jpg as unreadable
- [x] [예외] `ProfileImage` — should show the default picture when the image fails to load
- [x] [예외] `ChannelBanner` — should draw nothing when the banner fails to load
- [x] [예외] `ChannelManagePage` — should show the reason and keep the previous image without uploading when the picked file is rejected
- [x] [예외] `ChannelManagePage` — should show the reason and keep the picked file for another try when saving fails
- [x] [예외] `ChannelManagePage` — should say the image is too large when nginx answers 413 without JSON
- [x] [예외] `ChannelManagePage` — should keep the image and show the reason when deleting fails
- [x] [예외] `MyChannelPage` — should hide 배너 설정하기 from a member without a channel
- [x] [예외] `MyChannelPage` — should hide 배너 설정하기 while the channel is loading and when it cannot be read
- [x] [예외] `MyChannelPage` — should show neither the banner nor 배너 설정하기 when the banner fails to load

### 검증 후 추가

AC 4의 배너 지우기를 확인한다(2026-12-25 사용자 승인).

- [x] [정상] `ChannelImageService.delete` — should clear only the banner and keep the profile when the banner is deleted
- [x] [정상] `ChannelManagePage` — should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `ChannelService.find` — should read the database once when the channel is offline | `backend/src/main/java/com/livestream/channel/ChannelService.java`의 `find`·`viewerCountOf` | #11, #39 |
| [정상] `BroadcastListService.list` — should read the live rows once when a page of the main list is requested | `backend/src/main/java/com/livestream/broadcast/BroadcastListService.java` | #41 |
| [경계] `nginx /api/studio/images` — should pass a body of 1048576 bytes to Spring and reject 1048577 bytes with 413 | `infra/nginx/nginx.conf`의 `location /api/`. nginx의 본문 상한 기본값이 1MB다. 이 이슈는 그 값을 경로에 직접 적는다 | 골격 |
| [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 401 when not logged in | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`의 `/api/studio/**` 규칙 | 기존 장치 |
| [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 403 FORBIDDEN when a member without the streamer role calls | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`의 `/api/studio/**` 규칙 | 기존 장치 |
| [예외] `PUT, DELETE /api/studio/images/{kind}` — should answer 403 STUDIO_TERMS_NOT_AGREED when a streamer has not agreed to the terms | `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java` | 기존 장치 |
| [정상] `ChannelImageService.delete` — should clear only the banner and keep the profile when the banner is deleted | `backend/src/main/java/com/livestream/channel/ChannelImageService.java`의 `delete` | #177(이 이슈의 Green) |
| [정상] `ChannelManagePage` — should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner | `frontend/src/components/ChannelImagePicker.tsx` | #177(이 이슈의 Green) |

마지막 두 줄은 AC 검증 뒤에 더했다. 처음부터 통과할 수 있다는 것까지 테스트를 돌리기 전에 승인받았다.

401·403 세 줄은 Red에서 통과한 것을 보고 사람의 승인을 받아 더했다. 스튜디오 경로를 막는 장치가 새 경로에도 걸리는지 지키는 테스트다.

앞의 두 줄은 왕복 수가 늘지 않는지 지키는 테스트다.

---

## 기대값이 바뀌는 기존 테스트

응답에 필드가 늘어난 것뿐이고 다른 기대값은 그대로다(이슈의 "이 이슈에서 정한 것").

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `member/MemberServiceTest.java:265` | `MemberResponse(7, …, STREAMER)` | `MyInfoResponse(7, …, STREAMER, null)`. 준비 코드도 `findById` 대신 `findMyInfo`를 흉내 낸다 | 내 정보 조회의 응답 타입이 바뀐다 |
| `channel/ChannelServiceTest.java:56·171·199` | `ChannelResponse(…)` | 끝에 `new ChannelImages(null, null)` | 필드 추가 |
| `broadcast/BroadcastListServiceTest.java:200·201` | `BroadcastListItem(…)` | 끝에 `null` | 필드 추가 |
| `follow/FollowServiceTest.java:263` | `FollowingChannel(…)` | 끝에 `null` | 필드 추가 |
| `follow/FollowControllerTest.java:119` | 항목에 `title`까지 | 항목 끝에 `"profileImage": null` | 필드 추가. 엄격 비교라 Green에서 실패해 사람의 승인을 받아 더했다 |

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `channel/ChannelControllerTest.java`, `channel/ChannelOperatorControllerTest.java` | `ChannelResponse` 생성자에 이미지 인자 |
| `broadcast/BroadcastExploreServiceTest.java`, `broadcast/BroadcastListServiceTest.java`, `broadcast/BroadcastSearchServiceTest.java` | `BroadcastListRow` 생성자에 `null` |
| `follow/FollowControllerTest.java`, `follow/FollowServiceTest.java` | `FollowingChannel` 생성자에 `null` |
| `member/MemberControllerTest.java:247` | `findMe`가 `MyInfoResponse`를 돌려준다 |
| `frontend/src`의 채널·회원·방송·팔로잉·검색 예시 값(`ChannelManagePage`, `MyChannelPage`, `ChannelPage`, `StudioBroadcastPage`, `StudioAlertsPage`, `StudioFollowersPage`, `StudioRestrictionsPage`, `StudioLayout`, `ChatPanel`, `Header`, `NotificationBell`, `Sidebar`, `HomePage`, `LivesPage`, `SearchPage`, `FollowingPage`, `MyPointsPage`, `MyPointsHistory`, `broadcastList`) | `images`·`profileImage` 필드. 채널 관리의 가짜 API에 올리기·지우기·내 정보 |

---

## AC 대조

화면 이름만 적은 것은 그 화면의 시나리오다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 프로필 고르기·저장·취소 | 테스트 + 수동 확인 | 가운데가 잘린 모습: `cropArea`, `prepareChannelImage — should draw the center …`. 저장 전에는 보내지 않음, 저장, 취소: `ChannelManagePage` 세 줄. 320×320 저장: `ChannelImageService.upload — should store …`. 두 헤더·내 채널: `Header`, `StudioHeader`, `MyChannelPage`, `ChannelManagePage — should update both cached copies …`. 실제로 잘린 그림은 「화면 확인」. 1600×900은 예시값 |
| 2. 다른 사람 화면의 프로필 | 테스트 | 서버: `BroadcastMapper`, `BroadcastListItem.of`, `FollowService.following`, `ChannelMapper.searchChannels`, `ChannelService.find`. 화면: `ChannelPage`, `LiveCard`, `HomePage`, `LivesPage`, `SearchPage`, `FollowingPage`, `Sidebar`. 기본 그림: `ProfileImage` 정상·예외 |
| 3. 배너와 "배너 설정하기" | 테스트 + 수동 확인 | `ChannelPage`, `ChannelBanner` 두 줄, `MyChannelPage`의 배너 시나리오 여섯 줄. 1200×300 비율은 CSS라 「화면 확인」에서 좌표로 본다 |
| 4. 바꾸기와 지우기 | 테스트 | 주소가 바뀜, 다른 값 유지: `upload — should answer with a new name …`, `ChannelManagePage — should keep the unsaved channel name …`. 지우기: `ChannelImageService.delete`, `ChannelManagePage`의 삭제 두 줄. 배너 지우기: 「검증 후 추가」 두 줄. 고른 파일이 있으면 삭제 없음: `should show the cropped image … offer only 저장 and 취소 …` |
| 5. 화면이 거르는 파일 | 테스트 | `prepareChannelImage`의 경계 세 줄과 예외 두 줄이 이유마다 다른 문구를 단언한다. 보내지 않고 앞의 이미지 유지: `ChannelManagePage — should show the reason and keep the previous image …` |
| 6. API를 직접 부를 때의 크기·형식 | 테스트 | `ChannelImageKind.accepts` 세 줄, `ChannelImageJpeg.reencode` 예외 두 줄, `upload — should reject with IMAGE_INVALID and leave …`, 1,048,576·1,048,577바이트 두 줄(앱과 nginx) |
| 7. 촬영 위치와 덧붙은 데이터 | 테스트 | `ChannelImageJpeg.reencode — should return a JPEG of the same size without …` |
| 8. 권한과 종류 | 테스트 | `PUT, DELETE /api/studio/images/{kind}` 예외 네 줄, `upload — should store the image and change only the profile of the caller's channel …` |
| 9. 횟수 제한 | 테스트 | `ChannelImageRateLimiter.check` 경계 네 줄과 정상 한 줄, `upload — should reject a valid image after five invalid ones but still allow deleting`. 뺀 경계: 정확히 60초·24시간은 Redis 시계로 재고 Docker 시계가 최대 1.5초씩 뒤로 가서 55초·65초로 둔다(24시간도 앞뒤 5초) |
| 10. 폴더에 쓸 수 없음 | 테스트 | `upload — should reject with IMAGE_STORE_UNAVAILABLE …`, `ChannelManagePage — should show the reason and keep the picked file …` |
| 11. 정리 작업 | 테스트 | `ChannelImagePurger.purge` 세 줄. 뺀 경계: 정확히 1시간은 같은 시계 문제로 59분·61분으로 둔다 |
| 12. nginx 주소와 왕복 수 | 테스트 + 수동 확인 | `nginx /images` 두 줄, 왕복 수 두 줄(기존 구현). 캐시 키는 고치지 않으며 기존 `NginxChannelCacheTest`·`NginxBroadcastListCacheTest`가 지킨다. 실제 볼륨의 권한과 nginx가 읽는 것은 「화면 확인」 |

**커버리지:** AC 12개 / 시나리오 87개 / 미커버 0개 / 테스트 아닌 확인 3개(모두 테스트와 함께)

수동 확인은 Docker로 띄운 `:8000`을 창 없는 Chrome으로 본다. 세로로 찍은 사진, 투명한 PNG, WebP를 한 번씩 올리고 자른 결과, 배너 비율, 좁은 폭을 「화면 확인」 절에 적는다. jsdom에는 그림을 푸는 기능과 화면 배치가 없어 테스트로 볼 수 없다.

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 작은 파일이 엄청나게 큰 그림이라고 적어 보내 서버 메모리를 다 쓴다 | 시나리오 | [예외] `ChannelImageJpeg.reencode` — should reject without decoding when the JPEG declares 65500x65500 pixels |
| 정리 작업이 쓰이는 파일이나 지금 올리는 파일을 지운다. 지우면 되살릴 수 없다 | 시나리오 | [정상]·[예외] `ChannelImagePurger.purge` |
| 요청을 동시에 여러 개 보내 횟수 제한을 넘긴다 | 시나리오 | [경계] `ChannelImageRateLimiter.check` — should allow exactly five when ten uploads arrive at the same time |
| 프로필과 배너를 거의 같이 저장하면 늦은 응답이 새 배너를 옛것으로 덮는다 | 시나리오 | [경계] `ChannelManagePage` — should keep the unsaved channel name and the newer banner when the profile response arrives late |
| 저장 전에 보낸 채널 조회가 늦게 와서 옛 이미지로 돌아간다 | 시나리오 | [경계] `ChannelManagePage` — should keep the saved image when an older channel lookup answers afterwards |

---

## Red 기록

이 이슈의 시나리오 85개를 테스트 85개로 옮겼다(`check-scenarios.mjs` 불일치 0).

| 러너 | 종료 코드 | 새 테스트 | 실패 | 통과 |
| --- | --- | --- | --- | --- |
| Gradle(JUnit) | 1 | 43 | 37 | 6(모두 기존 구현) |
| Vitest | 1 | 42 | 42 | 0 |

기대값이 바뀐 기존 `MemberServiceTest`의 `should return email, nickname and role when member exists`도 실패한다. `findMe`가 아직 `findMyInfo`를 부르지 않는다.

### 기존 구현으로 통과
- `should read the database once when the channel is offline` — `backend/src/main/java/com/livestream/channel/ChannelService.java`의 `find`
- `should read the live rows once when a page of the main list is requested` — `backend/src/main/java/com/livestream/broadcast/BroadcastListService.java`의 `list`
- `should pass a body of 1048576 bytes to Spring and reject 1048577 bytes with 413` — `infra/nginx/nginx.conf`의 `location /api/`
- `should answer 401 when not logged in` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:69`
- `should answer 403 FORBIDDEN when a member without the streamer role calls` — 같은 곳
- `should answer 403 STUDIO_TERMS_NOT_AGREED when a streamer has not agreed to the terms` — `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java`

AC 검증 뒤에 더한 두 줄(2026-12-25, 돌리기 전에 승인. 구현은 고치지 않았다):
- `should clear only the banner and keep the profile when the banner is deleted` — `backend/src/main/java/com/livestream/channel/ChannelImageService.java`의 `delete`
- `should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner` — `frontend/src/components/ChannelImagePicker.tsx`

401·403 세 줄은 시나리오 단계에서 선언하지 않아 멈추고 물었고, 테스트를 그대로 두고 기존 구현으로 선언하는 승인을 받았다.

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `MyChannelPage`의 기존 테스트 `should show the terms popup when a streamer who has not agreed clicks 방송하기` — 원인: 앞 테스트가 실패하면 한 번만 쓰는 약관 응답이 남아 넘어왔다 / 고친 것: `beforeEach`에서 흉내를 처음 모양으로 되돌린다 / 고친 뒤: 통과. 새 테스트 6개는 그대로 단언에서 실패

---

## Green 기록

처음 시나리오 85개와 「검증 후 추가」 두 줄이 모두 통과한다.

### 장치에 기대는 테스트
- `should allow exactly five when ten uploads arrive at the same time` — `backend/src/main/java/com/livestream/channel/ChannelImageRateLimiter.java`의 `ACQUIRE`(판정과 기록을 한 스크립트로 한다)
- `should run on only one server when two servers start at the same time` — `backend/src/main/java/com/livestream/channel/ChannelImagePurger.java`의 `setIfAbsent`

---

## 화면 확인

Docker로 띄운 `:8000`을 창 없는 Chrome으로 봤다. 좁은 폭은 개발자 도구 프로토콜로 화면 폭을 360으로 정하고 `innerWidth`가 360인 것을 확인했다.

| 올린 파일 | 본 것 |
| --- | --- |
| 옆으로 눕혀 저장하고 방향 표시(Exif 6)를 넣은 세로 사진 1200×1600 | 바로 선 채로 가운데가 잘렸다. 위 빨강·가운데 흰 표시·아래 파랑이 제자리다. 저장한 파일 320×320, 3,196바이트. 넣어 둔 Exif·위치 글자·덧붙인 글자가 없다 |
| 투명한 PNG 800×800 | 투명한 모서리가 흰색(255,255,255)이다 |
| WebP 2400×1350 | 배너 1200×300으로 잘렸다 |
| GIF, 확장자만 .jpg인 글자 파일 | 각각 형식 문구와 읽을 수 없다는 문구가 뜨고 그림은 그대로다 |

| 화면 | 1280 배너 | 360 배너 | 360에서 가로 넘침 |
| --- | --- | --- | --- |
| 채널 관리 | 704×176 | 265×66.3 | 없음 |
| 내 채널 | 961×240.3 | 328×82 | 없음 |
| 방송 화면 | 609×152.3 | 313×78.3 | 없음 |
| 검색 결과 | 배너 없음, 프로필 40×40 | 배너 없음, 프로필 40×40 | 없음 |

- 저장하면 헤더의 프로필 이미지가 같은 주소로 바뀐다. 약관에 동의하기 전의 "배너 설정하기"는 약관 팝업을 띄운다
- 실제 볼륨에 api가 쓰고 nginx가 읽는다. 응답은 200, `image/jpeg`, `public, max-age=31536000, immutable`, `nosniff`다. `/images`, `/images/`, `/images/none.jpg`는 404다
- API로 1,048,577바이트를 보내면 413이다. 1분에 다섯 번(올린 3번, 거절된 2번)을 쓴 뒤에는 429 `IMAGE_RATE_LIMITED`다

### 확인 안 함
- 방송 카드, 사이드바, 팔로잉 화면의 프로필 이미지 모양(테스트로만 확인)
- 배너를 읽지 못했을 때 빈자리가 없는지(브라우저에서는 보지 않았다)

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

줄 번호의 `Integration`은 `backend/src/test/java/com/livestream/channel/ChannelImageIntegrationTest.java`, `Manage`는 `frontend/src/pages/ChannelManagePage.test.tsx`다. 구현의 `channel/`은 `backend/src/main/java/com/livestream/channel/`이다.

### AC 1 — 프로필을 고르면 잘린 모습이 먼저 보이고, 저장·취소가 된다

✅ 충족 (테스트 + 수동 확인)
- 테스트: `should draw the center of a 1600x900 file on white at 320x320 with quality 0.9`(`prepareChannelImage.test.ts:75`), `should show the cropped image without uploading …`(Manage:260), `should show the new image with 삭제 …`(Manage:275), `should return to the previous image …`(Manage:289), `should update both cached copies of my channel and read my info again …`(Manage:331), `Header.test.tsx:28`, `StudioHeader.test.tsx:28`, `MyChannelPage.test.tsx:65`, `ChannelImageJpegTest.java:51`(크기를 바꾸지 않고 저장)
- 구현: `frontend/src/components/prepareChannelImage.ts:28·66`, `ChannelImagePicker.tsx:42-60`, `channel/ChannelImageService.java:30`
- 근거: 자른 영역 (350, 0, 900, 900)을 320×320에 그리는 것과 저장 전 올리기 호출 0회를 단언한다. 두 헤더와 내 채널은 `['me']`를 읽고, 저장이 그 값을 다시 읽게 한다
- 수동 확인: 「화면 확인」에 세로 사진·투명 PNG·WebP의 절차와 결과가 있다(저장한 파일 320×320)

### AC 2 — 다른 사람 화면의 프로필 이미지

✅ 충족
- 서버 테스트: `BroadcastSearchIntegrationTest.java:91`(메인·폴백·전체 방송·검색 조회)와 `:108`, Integration:481(팔로잉)·493(채널 검색), `ChannelServiceTest`의 `should include the image names or null …`
- 화면 테스트: `ChannelPage.test.tsx:81`, `LiveCard.test.tsx:8`, `HomePage.test.tsx:97`, `LivesPage.test.tsx:34`, `SearchPage.test.tsx:92`, `FollowingPage.test.tsx:54`, `Sidebar.test.tsx:98`, 기본 그림 `ProfileImage.test.tsx:19·27`
- 구현: `BroadcastMapper.xml`·`FollowMapper.xml`·`ChannelMapper.xml`의 `c.profile_image`, `ProfileImage.tsx:16`
- 근거: 자리마다 `/images/{이름}.jpg`를 단언하고, 모든 자리가 `ProfileImage` 하나를 써서 없음·실패가 기본 그림이 된다

### AC 3 — 배너와 "배너 설정하기"

✅ 충족 (테스트 + 수동 확인)
- 테스트: `ChannelPage.test.tsx:81`, `ChannelBanner.test.tsx:8·16`, `MyChannelPage.test.tsx:65`(홈 탭에만)·`79`(스트리머·운영자, 채널 관리로 이동)·`101`(약관 전)·`112`(일반 회원)·`120`(읽는 중·읽지 못함)·`136`(배너를 불러오지 못함)
- 구현: `MyChannelPage.tsx:40`, `ChannelBanner.tsx:9`, `ChannelPage.module.css:181`과 `MyChannelPage.module.css:173`의 `:empty`
- 근거: 불러오지 못하면 배너가 아무것도 그리지 않고, 빈 바깥 칸은 `:empty { display: none }`이라 여백도 없다. 이 여백은 CSS를 읽어 판단했고 브라우저에서는 확인 안 함
- 수동 확인: 「화면 확인」의 좌표가 모두 4:1이다(961×240.3, 609×152.3, 328×82, 313×78.3)

### AC 4 — 바꾸기와 지우기

⚠️ 부분 충족 — **배너를 지우는 동작을 확인하는 테스트도 수동 확인 기록도 없다**
- 충족한 조건
  - 주소가 바뀌고 배너·이름·소개는 그대로: Integration:180
  - 프로필 삭제, 없는 것 삭제, 다른 종류 유지: Integration:243
  - 확인 창 없이 기본 그림: Manage:303. 지우지 못하면 그대로 + 이유: `should keep the image and show the reason when deleting fails`. 고른 파일이 있으면 "삭제" 없음: Manage:260
- 빠진 조건: "배너 자리가 없어진다". 배너가 있는 상태에서 지우는 경우가 서버와 화면 어느 쪽에도 없다
  - 명령: `grep -rnE "service\.delete\(|…" ChannelImage*.java` → 3건. 248·249는 `PROFILE`이고, 220은 `BANNER`지만 올린 배너가 없는 채널에서 응답의 `id`만 본다
  - 명령: `grep -rnE "deleteMock|deleteChannelImage" frontend/src --include=*.test.ts*` → 지우는 테스트는 303·452행 부근 둘뿐이고 둘 다 프로필이다(`toEqual([['profile']])`)
  - 「화면 확인」에 삭제 기록이 없다
- 구현을 읽은 결과: `channel/ChannelImageService.java:42·53`과 `ChannelImagePicker.tsx:43·50`이 종류를 그대로 넘겨 배너도 지워질 코드다. 결함을 찾은 것이 아니라 증거가 빠진 것이다. `delete`가 종류를 무시하고 프로필만 비우게 바뀌어도 지금 테스트는 통과한다(코드로 판단, 실행은 확인 안 함)

### AC 5 — 화면이 거르는 파일

✅ 충족
- 테스트: `prepareChannelImage.test.ts:153`(GIF), `:120`(5,242,880/5,242,881바이트), `:129`(2,500만 화소 양쪽), `:100`(80×80/79×79, 300×75/299×75), `:160`(글자 파일), 보내지 않고 앞의 이미지 유지 Manage:406
- 구현: `prepareChannelImage.ts:37-77`, `ChannelImagePicker.tsx:75-82`
- 근거: 다섯 이유의 문구를 각각 전체 일치로 단언한다. 거르면 예외로 끝나 올릴 이미지가 생기지 않는다

### AC 6 — API를 직접 부를 때

✅ 충족
- 테스트: Integration:196(321×321·320×200·79×79·글자, DB와 폴더 그대로), `ChannelImageKindTest.java:43·52·64`(크기와 비율 1·2픽셀), `ChannelImageJpegTest.java:65·82`, `ChannelImageServiceTest.java:65`(1,048,576/1,048,577바이트), `NginxChannelImageTest.java:120`(nginx의 같은 경계), 80×80 저장 Integration:185
- 구현: `channel/ChannelImageJpeg.java:36`(적힌 크기를 `reader.read`보다 먼저 본다), `ChannelImageKind.java:32`, `ChannelImageService.java:67-71`
- 근거: 20000×20000으로 적은 파일이 메모리 부족이 아니라 `IMAGE_INVALID`로 끝난다. 1픽셀 어긋난 320×319는 `ChannelImageJpegTest.java:52`에서 새 JPEG까지 만들어진다

### AC 7 — 촬영 위치와 덧붙은 데이터

✅ 충족
- 테스트: `ChannelImageJpegTest.java:51`
- 구현: `channel/ChannelImageJpeg.java`의 `write`(새 RGB 그림에 옮겨 그리고 메타데이터 없이 쓴다)
- 근거: 받은 바이트에 위치 글자와 덧붙은 글자가 있음을 먼저 확인하고, 결과에 `Exif`·위치·덧붙은 글자가 없음을 단언한다. 「화면 확인」의 실제 저장 파일도 같다

### AC 8 — 권한과 종류

✅ 충족
- 테스트: Integration:439(401)·447(403 `FORBIDDEN`)·456(403 `STUDIO_TERMS_NOT_AGREED`)·465(400 `INVALID_INPUT`). 모두 PUT과 DELETE를 함께 본다. 자기 채널만 바뀜 Integration:165
- 구현: `SecurityConfig.java:69`, `StudioTermsInterceptor`, `ChannelImageKind.of`, `ChannelImageService.channelIdOf`
- 근거: 실제 보안 필터를 지나고 상태와 code를 함께 단언한다. 요청에 채널 번호가 없어 로그인한 회원의 채널만 고른다

### AC 9 — 횟수 제한

✅ 충족
- 테스트: Integration:286(5번째/6번째, 두 서버)·298(55초/65초)·310(20/21번째, 24시간 앞뒤 5초)·324(동시 10개)·343(다른 채널)·211(400도 센다, 지우기는 된다), `ChannelImageServiceTest.java:91`(429면 본문을 읽지 않고 파일도 없다)
- 구현: `channel/ChannelImageRateLimiter.java:23`, `ChannelImageService.java:32`
- 근거: 429는 파일 저장과 UPDATE보다 앞에서 나가 앞의 이미지가 남는다. 뺀 경계(정확히 60초·24시간)의 이유는 성립한다. 시계가 최대 1.5초 뒤로 가면 정확한 순간은 결과가 갈리고, 5초 앞뒤가 창의 길이를 양쪽에서 잡는다
- 변이 검사: 판정과 기록을 두 번의 호출로 나누자 `should allow exactly five when ten uploads arrive at the same time`이 실패했다(Integration:338)

### AC 10 — 폴더에 쓸 수 없음

✅ 충족
- 테스트: Integration:225, `should show the reason and keep the picked file for another try when saving fails`(Manage:420)
- 구현: `channel/ChannelImageFiles.java:42`, `ChannelImagePicker.tsx`(실패하면 `picked`를 비우지 않는다)
- 근거: 503 코드와 DB의 이미지가 그대로인 것, 다시 눌러 저장되는 것을 단언한다

### AC 11 — 정리 작업

✅ 충족
- 테스트: Integration:372(쓰는 파일·61분·59분)·391(두 서버 동시)·404(DB를 읽지 못함)
- 구현: `channel/ChannelImagePurger.java:35-39`
- 근거: 남은 파일 이름을 정확히 단언한다. 뺀 경계(정확히 1시간) 대신 59분·61분을 둔 이유는 성립한다
- 변이 검사: `setIfAbsent`를 무조건 진행으로 바꾸자 `should run on only one server when two servers start at the same time`이 실패했다(Integration:398)

### AC 12 — nginx 주소와 왕복 수

✅ 충족 (테스트 + 수동 확인)
- 테스트: `NginxChannelImageTest.java:87`(200, `image/jpeg`, 1년 캐시, `nosniff`)·`101`(임시 파일·폴더·그 밖의 이름 9개가 404), `ChannelServiceTest.java:75`, `BroadcastListServiceTest.java:218`, 캐시는 기존 `NginxChannelCacheTest`·`NginxBroadcastListCacheTest`
- 구현: `infra/nginx/nginx.conf:89-101`, `compose.yml`의 `channel-images:/channel-images:ro`
- 근거: `git diff main -- infra`에 `proxy_cache_key`·`proxy_cache_valid` 변경이 없다. 조회는 이미 읽던 `channel` 행에 열만 더했고 Redis를 읽는 코드는 바뀌지 않았다
- 수동 확인: 「화면 확인」에 실제 볼륨의 응답 헤더와 404 결과가 있다

### 요약

AC 12개 중 — ✅ 11 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

AC 4

- [ ] [정상] `ChannelImageService.delete` — should clear only the banner and keep the profile when the banner is deleted
- [ ] [정상] `ChannelManagePage` — should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner

### 변이 검사

| AC | 변이 | 실패를 예상한 테스트 | 결과 |
| --- | --- | --- | --- |
| 9 | `ACQUIRE`에서 기록을 빼고 Java에서 따로 `ZADD` | `should allow exactly five when ten uploads arrive at the same time` | 실패(잡음) |
| 11 | `setIfAbsent` 대신 `set` 뒤 무조건 진행 | `should run on only one server when two servers start at the same time` | 실패(잡음) |

두 변이를 한 번에 넣어 21개 중 예상한 2개만 실패했다. 되돌린 뒤 `git status`가 깨끗했고 같은 테스트가 통과했다.

### 가짜 테스트 목록

없음.

- (선택) `ChannelImageIntegrationTest.java:220` — 지운 결과를 `id`로만 본다. 막히지 않는 것을 보는 목적에는 충분하다
- (선택) `deleteChannelImage`의 주소와 메서드를 보는 테스트가 없다. `api/channels.test.ts`는 올리기만 본다

### 실행한 명령

1. 이슈 본문 파일, 시나리오 문서, `spec-fixed.md`·PRD C6·C7 읽기 → AC 12개와 기준 확인
2. `git diff main`(백엔드·화면·nginx·compose), 새 테스트와 구현 파일 읽기 → 단언과 구현 대조
3. 변이 2개를 넣고 `./gradlew test --tests "ChannelImageIntegrationTest"` → 21개 중 2개 실패(예상한 것만)
4. `git checkout -- ChannelImageRateLimiter.java ChannelImagePurger.java`, `git status --short` → 변경 없음
5. `./gradlew test`(`ChannelImage*`, `NginxChannel*`, `NginxBroadcastListCacheTest`, `ChannelServiceTest`, `BroadcastListServiceTest`, `BroadcastSearchIntegrationTest`, `FollowServiceTest`, `FollowControllerTest`, `MemberServiceTest`) → 188개 통과
6. `npx vitest run` → 파일 62개, 테스트 681개 통과
7. `node C:/tdd-harness/scripts/check-scenarios.mjs 177` → 시나리오 85, 테스트 85, 불일치 0
8. `grep -rnE "deleteMock|deleteChannelImage" frontend/src --include=*.test.ts*`, `grep -rnE "service\.delete\(|updateBannerImage|/api/studio/images/banner|DELETE"`(채널 이미지 테스트) → 있는 배너를 지우는 테스트 0건

확인 안 함: 백엔드 전체 테스트, 브라우저 화면(기록으로만 판정했다)

---

## AC 검증 (재검증 2026-12-25)

> `harness:ac-verifier` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

대상은 AC 4 하나다. 첫 검증 뒤 테스트 2개를 더했다(커밋 `039e299`). 구현은 그대로다.

### AC 4 — 바꾸기와 지우기

✅ 충족
- 새 테스트
  - `should clear only the banner and keep the profile when the banner is deleted` (`ChannelImageIntegrationTest.java:258`): 프로필과 배너를 모두 올려 둘 다 있는 것을 먼저 확인하고 배너를 지운다. 응답과 다시 읽은 값이 모두 `(profile, null)`이다
  - `should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner` (`ChannelManagePage.test.tsx:317`): 배너가 보이는 상태에서 "삭제"를 누르면 그림이 없어지고, `banner`로 한 번만 부르고, 버튼은 "배너 추가"만 남고, 프로필은 그대로다
- 구현: `ChannelImageService.delete()`(`ChannelImageService.java:42`)와 `updateImage()`(53행)가 종류에 맞는 열만 비운다(`ChannelMapper.xml:101·105`). 화면은 `ChannelImagePicker.tsx:43`이 종류를 그대로 보내고, `ChannelBanner.tsx`는 이미지가 없으면 아무것도 그리지 않는다
- 근거: 첫 검증에서 빠졌던 "배너 자리가 없어진다"를 서버와 화면이 각각 단언으로 확인한다. 아래 변이 검사에서 두 테스트 모두 빨간불이 켜졌다
- 나머지 조건의 테스트도 그대로 있고 이번 실행에서 통과했다
  - 주소가 바뀌고 배너·이름·소개는 그대로: `ChannelImageIntegrationTest.java:180`
  - 프로필 지우기, 없는 것 지우기: `ChannelImageIntegrationTest.java:243`
  - 새 이미지가 보임: `ChannelManagePage.test.tsx:275`. 확인 창 없이 기본 그림: 303. 지우지 못하면 그대로 + 이유: 467. 고른 파일이 있으면 "삭제" 없음: 260
- 경계: 이 AC에는 판정이 갈리는 숫자 값이 없다

### 요약

AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 추가 시나리오 제안

없음.

### 변이 검사

| 변이 | 실패를 예상한 테스트 | 결과 |
| --- | --- | --- |
| `ChannelImageService.delete`가 종류를 무시하고 프로필만 비운다 | `should clear only the banner and keep the profile when the banner is deleted` | 실패(잡음). 267행의 응답 단언. 22개 중 이것만 실패 |
| `ChannelImagePicker`의 지우기가 언제나 `'profile'`을 보낸다 | `should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner` | 실패(잡음). `[['profile']]`이 `[['banner']]`와 다르다. 24개 중 이것만 실패 |

되돌린 뒤 `git status --short`가 비어 있었고, 같은 테스트가 22개와 24개 모두 통과했다.

### 가짜 테스트 목록

없음.

### 실행한 명령

1. 이슈 본문 파일, 이 문서, `git show 039e299`, 구현 파일(`ChannelImageService`·`ChannelImageController`·`ChannelImagePicker`·`ChannelBanner`)과 두 테스트 파일의 관련 부분 읽기 → AC 4의 조건과 새 단언 대조
2. `sed`로 변이 2개를 넣고 `git diff` → 두 파일에서 한 줄씩만 바뀜
3. `./gradlew test --tests "ChannelImageIntegrationTest*"`(변이) → 22개 중 1개 실패(예상한 것)
4. `npx vitest run ChannelManagePage.test.tsx`(변이) → 24개 중 1개 실패(예상한 것)
5. `sed`로 되돌리고 `git status --short` → 출력 없음
6. 3번과 4번의 명령을 다시 실행 → 22개 통과, 24개 통과
7. `grep`으로 테스트와 구현의 줄 번호, `ChannelMapper.xml`의 두 UPDATE 확인 → 열이 하나씩 따로 바뀜

확인 안 함: 두 파일 밖의 테스트, 브라우저에서 배너를 지우는 화면

나머지 AC는 첫 검증 판정을 유지한다.
