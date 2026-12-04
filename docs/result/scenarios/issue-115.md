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
// StudioBroadcastPage의 내부 태그 입력 컴포넌트
function BroadcastTags({ tags }: { tags: string[] }): ReactNode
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

- [ ] [예외] `BroadcastTags` — should wait for the current member channel when another member's channel is cached and the current query is deferred
- [ ] [예외] `BroadcastTags` — should keep the current member's tags when a previous member's save resolves after switching members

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
