# 이슈 #115 — 스튜디오 방송하기에서 태그를 저장하고 채널·방송 목록에 보여 준다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/115
> PRD: `docs/result/prd/channel.md`
> 상태: 시나리오 승인

## 시그니처

PRD channel의 방송 제목 결정에 따라 방송 전에 채널에 태그를 저장한다. 저장은 기존 스튜디오 로그인·역할·약관 동의를 따른다. 태그는 V17의 `channel_tag`에 등록 순서와 함께 저장한다. 채널과 방송 목록의 기존 SELECT에서 `LISTAGG`(행을 문자열로 합치는 Oracle 함수)로 읽고 응답에서 배열로 변환한다. 방송당 한 행이 유지되어 방송 목록의 페이지 분할 단위가 보존된다.

```java
record UpdateTagsRequest(List<String> tags) {}
// ChannelController: PUT /api/studio/tags
ChannelResponse updateTags(LoginMember loginMember, UpdateTagsRequest request);
// ChannelService: 본인 채널의 태그를 트랜잭션으로 교체
ChannelResponse updateTags(long memberId, UpdateTagsRequest request);
// ChannelMapper: 저장 요청에서만 채널 행을 잡고 태그 삭제·삽입을 직렬화
long lockForTagUpdate(long id);
void deleteTags(long channelId);
void insertTag(long channelId, int sortOrder, String name);
// ChannelResponse, BroadcastListItem: List<String> tags (등록 순서, 기본값 [])
// Channel.setTagsCsv, BroadcastListRow.tagsCsv: SELECT에서 읽는 쉼표 구분 문자열 또는 null
```

```typescript
// api/channels.ts
function updateTags(tags: string[]): Promise<ChannelResponse>
// ChannelResponse, BroadcastItem: tags: string[]
// 내부 태그 입력 컴포넌트. Outlet의 회원 ID로 채널 캐시를 구분한다.
type MyChannelKey = readonly ['myChannel', number]
function BroadcastTags({ tags, channelKey }: { tags: string[]; channelKey: MyChannelKey }): ReactNode
function validateTag(tag: string, tags: string[]): string | null
```

| 상황 | HTTP | 오류 코드 |
| --- | --- | --- |
| 목록 누락·null, 6개 이상, null 요소, 형식 오류 | 400 | `INVALID_INPUT` |
| 대소문자 무시 중복 | 400 | `TAG_DUPLICATED` |
| 로그인 없음 | 401 | `UNAUTHENTICATED` |
| 일반 회원 | 403 | `FORBIDDEN` |
| 약관 미동의 | 403 | `STUDIO_TERMS_NOT_AGREED` |
| 채널 없음 | 404 | `CHANNEL_NOT_FOUND` |

## 테스트 시나리오

### 정상

- [x] [정상] `updateTags` — should save tags in registration order and return them on the next studio read
- [x] [정상] `updateTags` — should replace the previous list when new tags are saved
- [x] [정상] `updateTags` — should replace only the signed-in streamer's tags
- [x] [정상] `channel` — should return ordered tags for a tagged channel and an empty array for an untagged channel
- [x] [정상] `broadcasts` — should return each snapshot-ranked broadcast once with its ordered tags
- [x] [정상] `broadcasts` — should return each start-ordered broadcast once with its ordered tags
- [x] [정상] `StudioBroadcastPage` — should show saved tag chips in registration order when the studio opens
- [x] [정상] `StudioBroadcastPage` — should save the appended list with Enter and show the tags returned by the server
- [x] [정상] `StudioBroadcastPage` — should save the remaining list when removing a tag
- [x] [정상] `ChannelPage` — should show the saved tags in order immediately under the title on an offline channel
- [x] [정상] `HomePage` — should show ordered tags only on tagged popular live cards
- [x] [정상] `StudioBroadcastPage` — should save a valid tag when the add button is clicked

### 경계

- [x] [경계] `updateTags` — should return an empty array after saving an empty list
- [x] [경계] `updateTags` — should accept and persist five distinct 15-character tags
- [x] [경계] `StudioBroadcastPage` — should disable the tag input and add button when there are five tags
- [x] [경계] `ChannelPage` — should omit the tag list on an untagged channel
- [x] [경계] `updateTags` — should persist four tags including one-character and 14-character tags
- [x] [경계] `updateTags` — should persist the later committed list when two updates overlap on a channel without tags

### 예외

- [x] [예외] `updateTags` — should reject a list with six tags
- [x] [예외] `updateTags` — should reject a tag with 16 characters
- [x] [예외] `updateTags` — should reject a tag with an internal space
- [x] [예외] `updateTags` — should reject a tag with a special character
- [x] [예외] `updateTags` — should reject a null tag list without clearing stored tags
- [x] [예외] `updateTags` — should reject tags that differ only by case
- [x] [예외] `updateTags` — should preserve stored tags after rejecting a case-insensitive duplicate
- [x] [예외] `updateTags` — should return 401 for an anonymous tag update
- [x] [예외] `updateTags` — should return 403 for a regular member tag update
- [x] [예외] `StudioBroadcastPage` — should not send a tag update when the input contains a space
- [x] [예외] `StudioBroadcastPage` — should show the field error when a tag contains a space
- [x] [예외] `StudioBroadcastPage` — should show the duplicate error when a tag differs only by case
- [x] [예외] `StudioBroadcastPage` — should keep the previous chips when the tag update is rejected
- [x] [예외] `StudioBroadcastPage` — should show the server message under the tag field when an update is rejected
- [x] [예외] `updateTags` — should reject a missing tag list without clearing stored tags
- [x] [예외] `updateTags` — should reject an empty tag
- [x] [예외] `updateTags` — should reject a null tag
- [x] [예외] `updateTags` — should reject a tag with only Hangul jamo
- [x] [예외] `updateTags` — should reject a JSON number as a tag
- [x] [예외] `updateTags` — should reject a tag update from a streamer without studio terms acceptance

### 리뷰 후 추가

- [x] [예외] `BroadcastTags` — should wait for the current member channel when another member's channel is cached and the current query is deferred
- [x] [예외] `BroadcastTags` — should keep the current member's tags when a previous member's save resolves after switching members

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 근거 |
| --- | --- | --- |
| [예외] `updateTags` — should return 401 for an anonymous tag update | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63` | 기존 스튜디오 권한 |
| [예외] `updateTags` — should return 403 for a regular member tag update | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63` | 기존 스튜디오 권한 |
| [예외] `StudioBroadcastPage` — should not send a tag update when the input contains a space | `frontend/src/pages/StudioBroadcastPage.tsx:321` | 기존 추가 버튼에 저장 호출 없음 |
| [경계] `ChannelPage` — should omit the tag list on an untagged channel | `frontend/src/pages/ChannelPage.tsx:81` | 기존 제목 행 아래 태그 목록 없음 |
| [예외] `updateTags` — should reject a tag update from a streamer without studio terms acceptance | `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java:14` | #35. 새로운 컨트롤러 매핑 시 기존 인터셉터 적용 |

## AC 대조

| AC | 확인 방법 | 시나리오 또는 근거 |
| --- | --- | --- |
| 1 | 테스트 | [정상] `updateTags` — should save tags in registration order and return them on the next studio read |
| 2 | 테스트 | [정상] `updateTags` — should replace the previous list when new tags are saved |
| 3 | 테스트 | [경계] `updateTags` — should return an empty array after saving an empty list |
| 4 | 테스트 | [경계] `updateTags` — should accept and persist five distinct 15-character tags<br>4개·14자 직전 경계는 [경계] `updateTags` — should persist four tags including one-character and 14-character tags |
| 5 | 테스트 | [예외] `updateTags` — should reject a list with six tags |
| 6 | 테스트 | [예외] `updateTags` — should reject a tag with 16 characters<br>0자·1자 하한 경계는 [예외] `updateTags` — should reject an empty tag 및 [경계] `updateTags` — should persist four tags including one-character and 14-character tags |
| 7 | 테스트 | [예외] `updateTags` — should reject a tag with an internal space |
| 8 | 테스트 | [예외] `updateTags` — should reject a tag with a special character |
| 9 | 테스트 | [예외] `updateTags` — should reject a null tag list without clearing stored tags |
| 10 | 테스트 | [예외] `updateTags` — should reject tags that differ only by case |
| 11 | 테스트 | [예외] `updateTags` — should preserve stored tags after rejecting a case-insensitive duplicate |
| 12 | 테스트 | [예외] `updateTags` — should return 401 for an anonymous tag update |
| 13 | 테스트 | [예외] `updateTags` — should return 403 for a regular member tag update |
| 14 | 테스트 | [정상] `updateTags` — should replace only the signed-in streamer's tags |
| 15 | 테스트 | [정상] `channel` — should return ordered tags for a tagged channel and an empty array for an untagged channel |
| 16 | 테스트 | [정상] `broadcasts` — should return each snapshot-ranked broadcast once with its ordered tags |
| 17 | 테스트 | [정상] `broadcasts` — should return each start-ordered broadcast once with its ordered tags |
| 18. 데이터가 있는 Compose Oracle에 V17 적용 | 수동 확인 | 격리된 Compose Oracle을 V16까지 올리고 기존 채널을 만든 후 V17 적용 및 채널 GET에서 `tags: []` 확인. 결과는 수동 확인 절에 남긴다. |
| 19 | 테스트 | [정상] `StudioBroadcastPage` — should show saved tag chips in registration order when the studio opens |
| 20 | 테스트 | [정상] `StudioBroadcastPage` — should save the appended list with Enter and show the tags returned by the server |
| 21 | 테스트 | [정상] `StudioBroadcastPage` — should save the remaining list when removing a tag |
| 22 | 테스트 | [경계] `StudioBroadcastPage` — should disable the tag input and add button when there are five tags |
| 23 | 테스트 | [예외] `StudioBroadcastPage` — should not send a tag update when the input contains a space |
| 24 | 테스트 | [예외] `StudioBroadcastPage` — should show the field error when a tag contains a space |
| 25 | 테스트 | [예외] `StudioBroadcastPage` — should show the duplicate error when a tag differs only by case |
| 26 | 테스트 | [예외] `StudioBroadcastPage` — should keep the previous chips when the tag update is rejected |
| 27 | 테스트 | [예외] `StudioBroadcastPage` — should show the server message under the tag field when an update is rejected |
| 28 | 테스트 | [정상] `ChannelPage` — should show the saved tags in order immediately under the title on an offline channel |
| 29 | 테스트 | [경계] `ChannelPage` — should omit the tag list on an untagged channel |
| 30 | 테스트 | [정상] `HomePage` — should show ordered tags only on tagged popular live cards |

**커버리지** AC 30개, 시나리오 38개, 미커버 0개, 수동 확인 1개.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 같은 채널에 두 저장이 겹치면 이전 커밋의 행이 남거나 같은 순번의 키가 충돌한다 | 시나리오 | [경계] `updateTags` — should persist the later committed list when two updates overlap on a channel without tags |
| 누락·null을 빈 목록으로 읽어 저장값을 지운다 | 시나리오 | [예외] `updateTags` — should reject a missing tag list without clearing stored tags, [예외] `updateTags` — should reject a null tag list without clearing stored tags |
| null·숫자 요소가 문자열 목록으로 들어간다 | 시나리오 | [예외] `updateTags` — should reject a null tag, [예외] `updateTags` — should reject a JSON number as a tag |
| 자모만 들어간 태그가 저장된다 | 시나리오 | [예외] `updateTags` — should reject a tag with only Hangul jamo |
| 새 엔드포인트가 약관 동의 없이 열린다 | 기존 권한 경계 회귀 테스트 | [예외] `updateTags` — should reject a tag update from a streamer without studio terms acceptance |

## Red 기록

- 백엔드 대상 2개 파일에서 75개 실행, 22개 실패. 저장 경로 부재로 HTTP 상태 단언이 실패했고, 조회 응답에는 `tags` 필드가 없었다.
- 프론트엔드 대상 파일에서 84개 실행, 11개 실패. 칩과 태그 목록, 입력 차단, 검증 및 저장 실패 메시지 단언이 실패했다.
- 시나리오 대조: 시나리오 38개와 추가 테스트 38개 일치.

### 기존 구현으로 통과

익명·일반 회원·약관 미동의 저장 요청 거부, 잘못된 태그 입력 시 저장 요청 없음, 태그 없는 채널에서 태그 목록 없음.

### 선언했지만 실패 (일반 Red로 처리)

없음.

### Red에서 고친 테스트

없음.

## 수동 확인

2026-12-04 KST. 격리 Compose 프로젝트 `live-tags-115-check`에서 Oracle Free `23.26.4-slim-faststart`와 Redis `8.8.4-alpine`를 사용했다.

1. 기준 앱에서 Flyway V1–V16을 적용하고 SQLPlus로 테스트용 스트리머와 채널 1번을 넣었다. 적용된 최신 버전이 16인 상태에서 `GET /api/channels/1`이 HTTP 200, `name: "V16 Existing Channel"`, `title: "V16 title"`을 반환했다.
2. 같은 DB에 Green `backend/build/libs/app.jar`를 실행했다. Flyway 로그는 `Current version of schema "APP": 16`과 `Successfully applied 1 migration to schema "APP", now at version v17`을 기록했고 Spring 앱이 시작됐다.
3. 다시 `GET /api/channels/1`을 호출했다. HTTP 200과 기존 채널 ID·이름·제목, `"tags":[]`를 확인했다.

## Green 기록

- #115 대상 백엔드·응답 픽스처 133개, 프론트 대상 84개와 타입 검사·프로덕션 빌드 통과.
- 빈 채널에 두 저장이 겹치는 테스트에서 Oracle의 `v$session.blocking_session`으로 두 번째 요청의 실제 잠금 대기를 확인했다. 채널 행 잠금이 없을 때 2개 요청 중 1개가 `ORA-00001 (PK_CHANNEL_TAG)`로 실패했다. 저장 경로에 `FOR UPDATE WAIT 5`를 적용한 뒤 2개 모두 HTTP 200이고, 최종 채널 값은 두 번째 요청의 `["랭크"]`였다.
- MockMvc는 정확한 JSON 배열을 Hamcrest 목록 동등성으로 단언한다. 기존 테스트에 새로 필요한 태그 필드, 매퍼 위임 시그니처만 추가했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 스튜디오 저장과 순서 재조회

✅ 충족
- 테스트: `should save tags in registration order and return them on the next studio read` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:366`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:71`
- 근거: 실제 PUT과 후속 GET에서 `["솔로","롤","랭크"]` 배열을 각각 단언한다. 서비스가 순번대로 삽입하고 매퍼가 그 순서로 읽는다.

### AC 2 — 저장 목록 교체

✅ 충족
- 테스트: `should replace the previous list when new tags are saved` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:378`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:84`
- 근거: `["롤"]` 저장 후 `["랭크"]`를 저장하고 후속 GET에서 한 항목만 확인한다. 같은 트랜잭션에서 삭제 후 삽입한다.

### AC 3 — 빈 목록 저장으로 삭제

✅ 충족
- 테스트: `should return an empty array after saving an empty list` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:390`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:85`
- 근거: 태그를 먼저 저장하고 `[]`를 PUT한 뒤 후속 GET에서 정확히 빈 JSON 배열을 확인한다. 서비스는 삭제 뒤 삽입을 건너뛴다.

### AC 4 — 15자 태그 5개 허용

✅ 충족
- 테스트: `should accept and persist five distinct 15-character tags` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:402`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:12`
- 근거: 15자 태그 다섯 개의 200과 후속 GET의 전체 목록을 확인한다. 같은 파일 412행에서 4개·14자와 1자도 통과한다.

### AC 5 — 6개 거절

✅ 충족
- 테스트: `should reject a list with six tags` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:422`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:13`
- 근거: 6개 요청이 400 `INVALID_INPUT`인지, 개수 오류 문구를 반환하는지 확인한다. AC 4 및 412행이 5개·4개 허용 경계를 덮는다.

### AC 6 — 16자 거절

✅ 충족
- 테스트: `should reject a tag with 16 characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:429`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:15`
- 근거: 16자 요청이 400 `INVALID_INPUT`과 글자 오류 문구를 반환한다. 14·15자 및 0·1자 경계는 같은 파일 402·412·473행에서 확인된다.

### AC 7 — 태그의 공백 거절

✅ 충족
- 테스트: `should reject a tag with an internal space` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:436`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:15`
- 근거: `"롤 랭크"`에 400 `INVALID_INPUT`과 글자 오류 문구를 단언한다.

### AC 8 — 태그의 특수문자 거절

✅ 충족
- 테스트: `should reject a tag with a special character` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:443`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:15`
- 근거: `"#롤"`에 400 `INVALID_INPUT`과 글자 오류 문구를 단언한다.

### AC 9 — null 목록 거절

✅ 충족
- 테스트: `should reject a null tag list without clearing stored tags` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:450`)
- 구현: `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:12`
- 근거: 400 `INVALID_INPUT`과 누락 문구, 후속 GET의 `["롤"]`을 확인한다. 누락 자체도 같은 파일 462행에서 확인한다.

### AC 10 — 대소문자 중복 거절

✅ 충족
- 테스트: `should reject tags that differ only by case` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:502`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:73`
- 근거: `["LoL","lol"]`을 보내고 400 `TAG_DUPLICATED` 및 오류 문구를 확인한다. 서비스가 `Locale.ROOT` 소문자로 비교한다.

### AC 11 — 중복 거절 후 기존 목록 보존

✅ 충족
- 테스트: `should preserve stored tags after rejecting a case-insensitive duplicate` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:511`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:73`
- 근거: 기존 `["롤"]`을 저장하고 중복 오류 후 GET에서 같은 배열을 단언한다. 중복 검사는 DB 쓰기 전에 실행된다.

### AC 12 — 익명 요청 401

✅ 충족
- 테스트: `should return 401 for an anonymous tag update` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:524`)
- 구현: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`
- 근거: 기존 권한이 실제 PUT에서 유효한지 세션 쿠키 없이 401로 확인한다. `/api/studio/**` 규칙은 같은 설정 63행이다.

### AC 13 — 일반 회원 요청 403

✅ 충족
- 테스트: `should return 403 for a regular member tag update` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:531`)
- 구현: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- 근거: 가입한 일반 회원의 실제 로그인 쿠키로 PUT하여 403 `FORBIDDEN`을 단언한다. 스튜디오 역할 규칙을 그대로 탄다.

### AC 14 — 로그인한 스트리머의 채널만 수정

✅ 충족
- 테스트: `should replace only the signed-in streamer's tags` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:557`)
- 구현: `backend/src/main/java/com/livestream/channel/ChannelService.java:80`
- 근거: B에 `["솔로"]`를 넣은 다음 A에 `["롤"]`을 넣고 두 세션의 GET을 대조한다. 컨트롤러의 로그인 ID로 자기 채널을 찾는다.

### AC 15 — 공개 채널의 순서 있는 목록과 빈 배열

✅ 충족
- 테스트: `should return ordered tags for a tagged channel and an empty array for an untagged channel` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:620`)
- 구현: `backend/src/main/resources/mapper/channel/ChannelMapper.xml:44`
- 근거: 쿠키 없는 두 채널 GET이 200과 각각 정확한 순서의 배열·빈 배열을 반환한다. 채널은 `tags_csv`를 배열로 매핑한다.

### AC 16 — 시청자 판 목록에서 방송당 한 행

✅ 충족
- 테스트: `should return each snapshot-ranked broadcast once with its ordered tags` (`backend/src/test/java/com/livestream/broadcast/BroadcastListIntegrationTest.java:205`)
- 구현: `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:21`
- 근거: 실제 `/api/broadcasts`에서 판 번호와 두 방송 ID의 정확한 순서를 확인한다. SQL 삽입 순서와 달리 `sort_order` 순의 태그, 다른 행의 `[]`도 확인한다.

### AC 17 — 시작순 폴백에서 방송당 한 행

✅ 충족
- 테스트: `should return each start-ordered broadcast once with its ordered tags` (`backend/src/test/java/com/livestream/broadcast/BroadcastListIntegrationTest.java:222`)
- 구현: `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:34`
- 근거: 스냅샷이 `null`인 실제 목록에서 두 방송 ID를 시작 순서로 정확히 확인한다. 태그 배열도 두 행 각각 단언한다.

### AC 18 — 데이터가 있는 Compose에서 V17 적용

✅ 충족
- 수동 검증 기록: (`docs/result/scenarios/issue-115.md:167`)
- 구현: `backend/src/main/resources/db/migration/V17__add_channel_tags.sql:1`
- 근거: 격리 Oracle의 V16에 기존 채널을 생성하고 같은 DB에 Green 앱을 띄웠다. V17 성공 로그와 기존 ID·이름·제목, HTTP 200 및 `"tags":[]` 결과를 대조했다. 독립 검증에서 수동 절차를 재실행하지 않았다.

### AC 19 — 방송하기 진입 시 칩 순서

✅ 충족
- 테스트: `should show saved tag chips in registration order when the studio opens` (`frontend/src/pages/StudioBroadcastPage.test.tsx:123`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:398`
- 근거: 내 채널 조회 결과 `["롤","랭크"]`로 렌더링해 실제 목록의 텍스트 순서를 단언한다.

### AC 20 — Enter로 기존 목록 뒤에 추가

✅ 충족
- 테스트: `should save the appended list with Enter and show the tags returned by the server` (`frontend/src/pages/StudioBroadcastPage.test.tsx:130`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:360`
- 근거: Enter로 정확히 한 요청 `["롤","랭크"]`을 보내는지 확인한다. 응답을 의도적으로 `Rank`로 달리 둬 캐시에 응답 `tags`를 반영하는 동작도 확인한다.

### AC 21 — 칩의 X로 태그 제거 저장

✅ 충족
- 테스트: `should save the remaining list when removing a tag` (`frontend/src/pages/StudioBroadcastPage.test.tsx:143`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:409`
- 근거: `롤` 삭제 버튼을 눌러 `["랭크"]`를 한 번 전송하고 응답 후 기존 칩이 사라지는지 확인한다.

### AC 22 — 5개일 때 입력과 추가 차단

✅ 충족
- 테스트: `should disable the tag input and add button when there are five tags` (`frontend/src/pages/StudioBroadcastPage.test.tsx:154`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:355`
- 근거: 태그 5개에서 두 실제 DOM 컨트롤의 disabled를 단언한다. 같은 파일 130행에서 1개, 213행에서 0개로 저장 경로가 열려 있음도 확인한다. 6개는 저장 API에서 금지된다.

### AC 23 — 공백 입력 시 저장 요청 차단

✅ 충족
- 테스트: `should not send a tag update when the input contains a space` (`frontend/src/pages/StudioBroadcastPage.test.tsx:162`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:360`
- 근거: 추가 버튼을 눌러 저장 모의 함수에 호출이 없음을 확인한다. 213행의 유효 입력은 같은 버튼을 통해 1회 전송되므로 Green에서 경로가 연결돼 있음을 별도로 검증한다.

### AC 24 — 공백·특수문자 오류 이유 표시

✅ 충족
- 테스트: `should show the field error when a tag contains a space` (`frontend/src/pages/StudioBroadcastPage.test.tsx:171`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:395`
- 근거: 공백 입력을 실제로 제출한 뒤 글자 오류 문구를 확인한다. 오류는 입력·버튼 행 바로 뒤에 있으며 입력도 `aria-describedby`로 이를 가리킨다.

### AC 25 — 대소문자 중복 오류 이유 표시

✅ 충족
- 테스트: `should show the duplicate error when a tag differs only by case` (`frontend/src/pages/StudioBroadcastPage.test.tsx:181`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:335`
- 근거: 기존 `LoL`과 새 `lol`을 대조해 같은 태그 오류 문구를 확인한다.

### AC 26 — 저장 거절 후 이전 칩 보존

✅ 충족
- 테스트: `should keep the previous chips when the tag update is rejected` (`frontend/src/pages/StudioBroadcastPage.test.tsx:190`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:347`
- 근거: 400 오류가 화면에 표시된 시점에 목록이 `["롤"]`인지 확인한다. 응답 성공에서만 캐시 태그가 변경된다.

### AC 27 — 저장 거절 시 응답 메시지 표시

✅ 충족
- 테스트: `should show the server message under the tag field when an update is rejected` (`frontend/src/pages/StudioBroadcastPage.test.tsx:202`)
- 구현: `frontend/src/pages/StudioBroadcastPage.tsx:395`
- 근거: 400 응답의 고유 문구가 화면에 나오고 해당 요소가 입력의 `aria-describedby` 대상인지 확인한다. 기존 `api/client.ts:41`이 본문의 `message`를 반환한다.

### AC 28 — 채널 제목 아래에 순서대로 태그 표시

✅ 충족
- 테스트: `should show the saved tags in order immediately under the title on an offline channel` (`frontend/src/pages/ChannelPage.test.tsx:81`)
- 구현: `frontend/src/pages/ChannelPage.tsx:81`
- 근거: 방송이 꺼진 채널의 제목 행 바로 다음 DOM 형제 요소가 태그 목록이며 텍스트가 `롤`, `랭크` 순인지 확인한다.

### AC 29 — 태그 없는 채널 목록 생략

✅ 충족
- 테스트: `should omit the tag list on an untagged channel` (`frontend/src/pages/ChannelPage.test.tsx:92`)
- 구현: `frontend/src/pages/ChannelPage.tsx:85`
- 근거: 채널 제목 로딩 후 태그 목록 부재를 확인한다. 81행 테스트가 같은 접근성 이름의 목록을 조회하고 태그 순서를 단언한다.

### AC 30 — 메인 인기 LIVE 카드에만 해당 태그 표시

✅ 충족
- 테스트: `should show ordered tags only on tagged popular live cards` (`frontend/src/pages/HomePage.test.tsx:57`)
- 구현: `frontend/src/components/LiveCard.tsx:38`
- 근거: 두 방송의 카드 내부를 각각 검사해 태그 배열 순서와 빈 목록의 DOM 부재를 단언한다. `HomePage.tsx:68`에서 항목의 실제 태그를 넘긴다.

### 변경 범위와 중단 조건

- V17은 `channel_tag`의 테이블, 부모 채널 외래 키, 순번 기본 키, 대소문자 무시 유일 인덱스를 만든다. 새 HTTP 경로는 `PUT /api/studio/tags` 한 건이다. Redis 키나 시청자 판, nginx, `SecurityConfig`의 변경은 없다.
- 채널 `columns`와 방송 목록의 `findLiveRows`·`findLiveRowsByStart`는 기존 SELECT에서 같은 `tagNames` 스칼라 집계를 사용한다. `sort_order`에 따른 `LISTAGG`를 쓰므로 방송당 한 행과 `OFFSET/FETCH` 단위가 유지된다. 별도 `SELECT … FOR UPDATE`는 태그를 저장할 때만 호출되며 조회 경로와 분리된다.
- 기존 테스트의 단언에서 바뀐 생성자 인수는 추가된 `tags` 또는 그 조회 매핑 필드에 한정된다. 기존 응답의 다른 값과 단언은 보존된다.
- 중복 저장 재현은 `ChannelIntegrationTest.java:571`에서 두 번째 Oracle 세션의 실제 대기를 확인한 후 첫 트랜잭션을 커밋한다. 두 응답이 200이고 나중에 커밋된 `["랭크"]`만 조회되는 단언을 확인했다. 잠금 전 `ORA-00001`과 적용 후 결과는 Green 기록을 대조했다.

### 요약

AC 30개 중 ✅ 30 / ⚠️ 0 / ❌ 0. 자율 루프 중단 조건에 해당하는 변경은 확인되지 않았다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. Red에서 사전 선언한 권한 및 렌더링 조건 다섯 건은 실제 HTTP 상태와 오류 코드, DOM 또는 호출을 단언한다. 저장 호출 부재 및 목록 부재에는 같은 입력 경로에서 호출 또는 목록이 존재하는 보완 테스트가 있다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md`와 `Get-Content -Raw .claude/harness.json` → 검증 규칙과 문서 경로 확인.
2. `gh issue view 115 --json body,state` 및 `Get-Content docs/result/issues.md | Select-Object -Skip 486 -First 83` → OPEN 이슈의 AC 30개와 로컬 범위·중단 조건 대조.
3. `git diff 8bbd39d...1f2dab1 --name-status`와 `Get-Content -Raw docs/result/scenarios/issue-115.md` → 변경 경로, AC 대응, Red 예외 다섯 건, V16에서 V17 수동 검증 기록 확인.
4. `git diff 8bbd39d...1f2dab1 -- backend/src/test`, `-- backend/src/main`, `-- frontend/src` → 테스트 단언과 실제 저장·조회·렌더링 구현을 AC별로 대조.
5. `rg -n`으로 매퍼의 `tagNames`·`lockForTagUpdate`, 기존 스튜디오 역할 규칙, 프런트 DOM·변경 호출, 두 통합 테스트의 `@DisplayName`과 위치를 확인. `git diff 8bbd39d...1f2dab1 -U0 -- backend/src/test frontend/src`의 삭제 줄에서 기존 비교값 확인.
6. `git diff 8bbd39d...1f2dab1 --name-only -- infra '*ViewerSnapshot*' '*ViewerCounter*' '*SecurityConfig*'` → 출력 없음. 테스트 실행과 수동 업그레이드 결과는 Green 및 수동 기록을 읽어 대조했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 계정이 바뀌면 이전 회원의 태그가 현재 회원의 저장에 섞인다

- 위치 — `frontend/src/pages/StudioBroadcastPage.tsx:41`, `:347–364`, `:409`.
- 상황 — 같은 SPA에서 스트리머 A가 방송하기를 열고 로그아웃한 뒤 스트리머 B가 로그인한다. B의 채널 응답을 기다리는 동안 A의 칩이 보인다. 이때 B가 태그를 추가하거나 칩을 지우면 서버는 로그인한 B의 채널에 A의 칩에서 만든 목록을 저장한다.
- 근거 — `frontend/src/main.tsx:9`의 QueryClient를 브라우저 세션에서 공유한다. 로그인과 로그아웃은 `['me']`만 갱신하며 방송하기는 회원 ID 없이 `['myChannel']` 캐시를 읽는다. 추가와 삭제는 현재 칩 전체를 바탕으로 서버에 목록을 보낸다. A의 저장 응답이 B의 채널 응답보다 늦게 오는 경우에도 A의 성공 콜백이 같은 캐시를 취소하고 현재 채널 객체의 태그를 A의 응답으로 덮어쓴다. `StudioLayout.tsx:61`이 Outlet에 제공하는 로그인 회원으로 조회 키와 저장 성공 콜백의 캐시 대상을 정하면 두 경로를 막을 수 있다.
- 제안 시나리오
  - [ ] [예외] `BroadcastTags` — should wait for the current member channel when another member's channel is cached and the current query is deferred
  - [ ] [예외] `BroadcastTags` — should keep the current member's tags when a previous member's save resolves after switching members

### ⚪ 1 — 방송 중 태그 저장은 시청자 수 조회가 끝날 때까지 채널 행을 잠근다

- 위치 — `backend/src/main/java/com/livestream/channel/ChannelService.java:70–91`, `:108–119`, `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:216–224`.
- `updateTags`는 쓰기 트랜잭션 안에서 응답을 만들고, 방송 중이면 그 과정에서 기존 Redis 시청자 수 조회를 실행한다. Redis 응답이 늦으면 채널 행 잠금도 오래 유지된다. 기존 응답의 시청자 수를 그대로 구성하며 태그 변경 자체는 한 트랜잭션에서 모두 적용되거나 롤백된다.

### 범위와 중단 조건

- V17은 `channel_tag`와 명세의 PK·FK·함수 기반 유일 인덱스를 추가한다. 기존 마이그레이션·테이블 변경은 없다. 추가 엔드포인트는 `PUT /api/studio/tags`이며 기존 스튜디오 경로의 인증·역할·약관 필터를 탄다.
- 채널의 `findById`·`findByMemberId`와 방송 목록의 `findLiveRows`·`findLiveRowsByStart`는 기존 SELECT 안에 같은 정렬된 `LISTAGG` 스칼라 서브쿼리를 포함한다. 태그가 방송 행을 늘리지 않으며 읽기 경로의 새 DB 왕복은 없다. 잠금 SELECT의 호출 위치는 태그 저장에 한정된다.
- `ViewerCounter`·`ViewerSnapshot`·nginx·`SecurityConfig`·Redis 키의 diff는 없다. 기존 테스트 단언에서 제거된 줄은 `ChannelResponse`의 마지막 인자에 빈 태그를 추가한 것으로 확인했다. 나머지 기존 테스트 변경은 응답·행 픽스처 및 API 목의 추가 필드에 맞춘다.
- 태그 목록은 서버 검증과 대소문자 무시 중복 검사 뒤 트랜잭션 안에서 교체한다. 공용 `LiveCard`는 `LivesPage`가 보내는 기존의 태그 있는 예시 데이터를 계속 그린다.

### 요약

🔴 1 / 🟡 0 / ⚪ 1. 범위상 자율 루프 중단 조건 없음.

### 판단하지 않은 것

- AC의 테스트 근거와 수용 판정은 독립 AC 검증 결과를 따른다.
- 의존성 보안과 개인정보 로그는 보안 점검에서 다룬다.
- DB 보호 전후 동시 저장은 Green 기록을 참고했다. 리뷰에서 테스트를 다시 실행하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/code-reviewer.md`, `Get-Content -Raw .claude/harness.json`으로 리뷰 절차와 대상 경로를 확인했다.
2. `gh issue view 115 --json body,title,state`, `Get-Content docs/result/issues.md`, `Get-Content docs/result/prd/channel.md`, `Get-Content CLAUDE.md`, `Get-Content docs/result/scenarios/issue-115.md`로 GitHub·로컬 범위, 기술 결정과 시나리오 위험을 확인했다.
3. `git diff 8bbd39d...1f2dab1 --stat`, `git diff 8bbd39d...1f2dab1 --name-status`, `git diff --no-color 8bbd39d...1f2dab1 -- backend/src/main`, `git diff --no-color 8bbd39d...1f2dab1 -- frontend/src ':(exclude)*.test.*'`로 운영 코드 전체 변경 범위를 확인했다.
4. `git show 1f2dab1:backend/src/main/resources/mapper/channel/ChannelMapper.xml`, `rg -n 'tagNames|lockForTagUpdate|DELETE FROM channel_tag' backend/src/main/resources/mapper`, `rg -n 'studio/|handleUnreadable' backend/src/main/java/com/livestream/common`으로 SQL과 보안 경로를 추적했다. `Get-Content`로 `ChannelService.java`, `ViewerSnapshot.java`의 응답 및 Redis 호출을 확인했다.
5. `rg -n 'myChannel|resetQueries|removeQueries' frontend/src`, `Get-Content`로 `StudioBroadcastPage.tsx`·`StudioLayout.tsx`·`Header.tsx`·`LoginPage.tsx`를 읽고 계정 전환 시 캐시 동작을 추적했다. `rg -n '\bLiveCard\b' frontend/src`으로 공유 카드 호출자를 확인했다.
6. `git diff --no-color 8bbd39d...1f2dab1 -- backend/src/test frontend/src | Select-String '^-.+(assert|expect|\.andExpect|\.verify|mock|status\()'`으로 기존 기대값 변경을 대조했다. `git diff --name-only 8bbd39d...1f2dab1 -- infra backend/src/main/resources/db backend/src/main/java/com/livestream/common/security`의 출력은 V17 한 파일이다.

### 결함 처리

- 🔴 1 고침. 다음 회원의 채널 요청을 보류하면 이전 태그 입력칸이 그대로 노출됐고, 다음 회원으로 전환한 뒤 이전 회원의 저장 응답을 완료하면 다른 회원의 칩이 덮였다. 스튜디오 Outlet의 회원 ID로 방송하기 화면의 채널 조회와 수정 캐시를 격리했다. 두 회귀 테스트가 모두 실패하는 것을 확인한 뒤 수정했고, 변경 후 프론트 대상 86개와 타입 검사가 통과했다.

## 리팩터링

SQL 집계 조각을 채널·방송 목록에서 공유한다. 채널 응답과 방송 목록은 각각 자신의 읽기 모델에서 목록을 만든다. 계정별 캐시 격리와 리뷰 결함을 수정한 코드까지 확인했으며 별도 구조 변경은 필요하지 않았다.

## 보안 점검

- Java 운영·테스트 소스 컴파일과 TypeScript 검사가 통과했다. `npm audit`로 확인한 프론트엔드 의존성 취약점은 0건이다.
- 수정한 운영 코드에서 하드코딩된 자격증명, 공개 환경변수 접두사, 개인정보를 기록하는 로그의 추가는 0건이다. 환경 파일과 의존성 파일의 diff도 0건이다.
- 태그 저장은 기존 스튜디오 인증·역할·약관·출처 검사와 로그인 회원 ID를 사용한다. 요청 형식은 DTO에서 검증하고 태그 이름과 채널 ID는 바인드 파라미터로 전달한다.
- 백엔드 전체 909개 중 908개가 통과했다. 기존 `NginxChannelCacheTest`에서 캐시 만료 후 예상한 Spring 호출 2회 대신 1회가 관찰됐다. 해당 클래스만 다시 실행해 14개 전부 통과했다. 이 클래스와 nginx 설정은 이번 변경 범위 밖이다.
- 프론트엔드 전체 41개 파일의 346개 테스트가 통과했다.
- 즉시 수정 항목 0건, 권장 수정 항목 0건.
