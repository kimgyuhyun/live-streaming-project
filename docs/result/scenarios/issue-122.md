# 이슈 #122 — 채널 관리에서 소셜 링크를 등록하고 채널 페이지에 보여 준다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/122
> PRD: `docs/result/prd/channel.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

채널은 스트리머당 하나이며, 스튜디오 요청은 기존 스트리머·운영자 권한과 약관 동의 규칙을 거친다. #115의 태그처럼 V20으로 채널의 자식 테이블을 만들고 기존 채널 SELECT 안에서 등록 순서대로 집계한다. 이 방식으로 조회 시 DB 왕복 횟수를 유지한다.

### 타입과 저장 계약

- `PUT /api/studio/links`는 `{"links": string[]}`를 받아 `ChannelResponse`를 돌려준다.
- `UpdateLinksRequest(List<String> links)`는 최대 5개를 받는다. 주소는 소문자 `http://` 또는 `https://`와 비어 있지 않은 호스트로 시작하며 ASCII 출력 문자 300자 이하를 받는다. 서버는 입력을 그대로 저장한다.
- `ChannelService.updateLinks(long memberId, UpdateLinksRequest request): ChannelResponse`는 로그인 회원의 채널 행을 잠그고 목록을 한 트랜잭션으로 교체한다.
- `ChannelMapper.deleteLinks(long channelId): void`, `ChannelMapper.insertLink(long channelId, int sortOrder, String url): void`는 V20의 `channel_link`를 쓴다. 채널 행 잠금은 태그에서 쓰는 쿼리를 재사용한다.
- `Channel.getLinks(): List<String>`, `Channel.setLinks(List<String> links): void`, `Channel.setLinksJoined(String linksJoined): void`를 사용한다. 기존 두 채널 조회 SELECT에서 공백으로 이어 읽어 응답의 `links`로 보내며, 링크가 없으면 빈 배열이다.
- `updateLinks(links: string[]): Promise<ChannelResponse>`, `isValidChannelLink(url: string): boolean`을 사용한다. `ChannelResponse.links`는 `string[]`이다. 페이지들의 외부 Props는 그대로다.

### 에러 케이스

| 상황 | HTTP · 코드 | 메시지 |
| --- | --- | --- |
| 목록 누락 또는 null | 400 `INVALID_INPUT` | 링크 목록을 보내 주세요 |
| 개수 초과 | 400 `INVALID_INPUT` | 링크는 5개까지 넣을 수 있습니다 |
| 주소 규칙 위반 | 400 `INVALID_INPUT` | 링크는 http:// 또는 https://로 시작하는 300자 이하 주소만 넣을 수 있습니다 |
| 세션 없음 | 401 | 기존 인증 오류 |
| 스트리머·운영자 권한 또는 약관 동의 없음 | 403 | 기존 접근 제어 오류 |
| 내 채널 없음 | 404 `CHANNEL_NOT_FOUND` | 기존 채널 오류 |

## 범위 확인

- V20에 `channel_link` 한 테이블을 추가하고 채널 DTO·서비스·컨트롤러·매퍼만 고친다.
- 프론트 운영 코드 변경은 채널 관리·채널 페이지 및 각각의 CSS, 채널 API 타입·저장 함수, 주소 검사 함수에 한정한다.
- 채널 조회는 기존 SELECT의 스칼라 서브쿼리(결과가 값 하나인 하위 쿼리)를 이용한다. 방송 목록, 조회 캐시, 시청자 집계, 요청 인가 규칙을 유지한다.
- 응답에 추가되는 `links` 타입을 기존 테스트의 입력 객체에 반영한다. 테스트에서 직접 구현한 매퍼에는 새 메서드 위임만 추가하며 기존 단언은 유지한다.
- 주소 연결 확인, 사이트별 아이콘, 순서 드래그, 클릭 집계는 이 이슈 범위 밖이다.

## 테스트 시나리오

### 저장 API와 조회

- [x] [정상] `updateLinks` — should save and read links in registration order
- [x] [정상] `updateLinks` — should replace the previous links
- [x] [경계] `updateLinks` — should clear the links when the list is empty
- [x] [정상] `updateLinks` — should preserve a comma inside a single link
- [x] [경계] `updateLinks` — should save five links of exactly 300 characters
- [x] [경계] `updateLinks` — should accept four 299-character links and allow duplicates
- [x] [예외] `updateLinks` — should reject a sixth link
- [x] [예외] `updateLinks` — should reject a link of 301 characters
- [x] [예외] `updateLinks` — should reject a script scheme
- [x] [예외] `updateLinks` — should reject an FTP scheme
- [x] [예외] `updateLinks` — should reject a link without a host
- [x] [예외] `updateLinks` — should reject a link containing an ASCII space
- [x] [예외] `updateLinks` — should reject unencoded non-ASCII characters
- [x] [예외] `updateLinks` — should preserve saved links when the list is null
- [x] [예외] `updateLinks` — should reject a missing link list
- [x] [예외] `updateLinks` — should reject a missing session
- [x] [예외] `updateLinks` — should reject a member without the streamer role
- [x] [정상] `updateLinks` — should only change the authenticated streamer's links
- [x] [정상] `channel` — should return saved and empty links on public reads
- [x] [정상] `channel` — should return links with the saved tags and category

### 채널 관리

- [x] [정상] `ChannelManagePage` — should show saved links in registration order
- [x] [정상] `ChannelManagePage` — should append the trimmed URL and render the saved response
- [x] [정상] `ChannelManagePage` — should save only the remaining URL after removal
- [x] [경계] `ChannelManagePage` — should disable adding a link at five saved links
- [x] [예외] `ChannelManagePage` — should explain an invalid address without saving
- [x] [예외] `ChannelManagePage` — should retain the saved links and show the server message when saving fails
- [x] [정상] `ChannelManagePage` — should preserve unsaved profile fields and the save button state when adding a link

### 채널 페이지

- [x] [정상] `ChannelPage` — should show ordered host names below the description with safe new-tab links
- [x] [경계] `ChannelPage` — should omit the social links row when there are no links

### 검증 후 추가 (자동 메우기)

- [ ] [경계] `ChannelManagePage` — should allow adding a fifth link when four links are saved

### 리뷰 후 추가

- [ ] [경계] `ChannelPage` — should preserve a visible hostname when removing www would leave the label empty

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 기존 구현 |
| --- | --- |
| [예외] `updateLinks` — should reject a missing session | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:43`, 63 |
| [예외] `updateLinks` — should reject a member without the streamer role | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63` |
| [경계] `ChannelPage` — should omit the social links row when there are no links | `frontend/src/pages/ChannelPage.tsx:110`의 소개 뒤에 링크 행이 없음. 링크 유무를 구별하는 동작은 바로 앞 시나리오와 함께 검증한다. |

## AC 대조

| AC 순번 | 확인 방법 | 시나리오 · 근거 |
| --- | --- | --- |
| 1 | 테스트 | should save and read links in registration order |
| 2 | 테스트 | should replace the previous links |
| 3 | 테스트 | should clear the links when the list is empty |
| 4 | 테스트 | should preserve a comma inside a single link |
| 5 | 테스트 | should save five links of exactly 300 characters |
| 5, 6, 7 · 개수와 길이 한도 직전, 중복 허용 | 테스트 | should accept four 299-character links and allow duplicates |
| 6 | 테스트 | should reject a sixth link |
| 7 | 테스트 | should reject a link of 301 characters |
| 8 | 테스트 | should reject a script scheme |
| 9 | 테스트 | should reject an FTP scheme |
| 10 | 테스트 | should reject a link without a host |
| 11 | 테스트 | should reject a link containing an ASCII space |
| 12 | 테스트 | should reject unencoded non-ASCII characters |
| 13 | 테스트 | should preserve saved links when the list is null |
| 13 · 명세의 누락 입력 | 테스트 | should reject a missing link list |
| 14 | 테스트 | should reject a missing session |
| 15 | 테스트 | should reject a member without the streamer role |
| 16 | 테스트 | should only change the authenticated streamer's links |
| 17 | 테스트 | should return saved and empty links on public reads |
| 18 | 테스트 | should return links with the saved tags and category |
| 20 | 테스트 | should show saved links in registration order |
| 21 | 테스트 | should append the trimmed URL and render the saved response |
| 22 | 테스트 | should save only the remaining URL after removal |
| 23 | 테스트 | should disable adding a link at five saved links |
| 24 | 테스트 | should explain an invalid address without saving |
| 25 | 테스트 | should retain the saved links and show the server message when saving fails |
| 26 | 테스트 | should preserve unsaved profile fields and the save button state when adding a link |
| 27 | 테스트 | should show ordered host names below the description with safe new-tab links |
| 28 | 테스트 | should omit the social links row when there are no links |
| 19 | 수동 확인 | 격리된 Oracle에서 V19 DB에 채널을 먼저 만든 뒤 앱 시작 시 V20을 적용한다. V20 성공과 기존 채널의 공개 응답 `links: []`를 아래 수동 확인 절에 남긴다. |

## 놓치기 쉬운 위험

| 위험 | 처리 |
| --- | --- |
| 같은 채널의 목록 교체가 겹침 | 기존 채널 행 잠금을 재사용하고 읽은 회원의 채널에서만 한 트랜잭션으로 교체한다. #115 태그 통합 테스트가 기존 행 잠금 동작을 이미 검증한다. |
| URL 집계 길이와 구분자 | 경계 테스트로 300자 5개를 읽는다. 쉼표 보존과 공백 거부를 검증한다. |
| 링크 추가가 프로필 저장을 유발함 | 저장 중인 이름·소개와 저장 버튼 상태를 직접 검사한다. |
| 동일 주소의 반복 등록 | 허용을 명시하고 한도 직전 저장 테스트에 포함한다. |

## Red 기록

- 백엔드: 새 테스트 20개 중 18개가 링크 처리의 스텁 HTTP 501에서 실패했다. 기존 권한 규칙 테스트 2개는 통과했다(Gradle 종료 1).
- 프론트: 새 테스트 9개 중 8개가 주소, 입력란, 삭제 버튼, 비활성 버튼, 공개 목록 단언에서 실패했다. 기존 빈 목록 화면 테스트 1개는 통과했다(Vitest 종료 1).

### 기존 구현으로 통과

- `should reject a missing session`, `should reject a member without the streamer role` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:43`, 63
- `should omit the social links row when there are no links` — `frontend/src/pages/ChannelPage.tsx:110`

### 선언했지만 실패

없음

### Red에서 고친 테스트

없음

## V20 수동 확인

- 검증용 Compose 프로젝트는 `lsp-issue122-v20`으로 띄웠다. 기존 개발 프로젝트와 다른 네트워크와 Oracle 볼륨을 사용했고, 앱에는 임의의 루프백 포트를 할당했다. Oracle 이미지는 저장소가 고정한 `gvenzl/oracle-free:23.26.4-slim-faststart`였다.
- Flyway 목표 버전을 19로 두고 앱을 시작했다. 이력의 마지막 버전은 19였고 `CHANNEL_LINK` 테이블은 없었다. 이 상태에서 소개가 있는 채널을 등록하고 커밋했다.
- 같은 Oracle 볼륨에서 V20을 포함한 앱을 다시 시작했다. Flyway 이력에 V20 성공이 기록되었다. 인증 없이 `GET /api/channels/1`을 요청했을 때 HTTP 200과 `{"name":"V20 Existing Channel","description":"Seeded on V19","links":[]}`를 확인했다(응답에서 관련 필드만 인용).
- 같은 격리 DB에서 저장 순서의 중복은 ORA-00001, 존재하지 않는 채널은 ORA-02291, NULL URL은 ORA-01400으로 거부됨을 확인했다. 제약 확인에 사용한 행은 롤백했다. 확인 뒤 격리 Compose의 컨테이너와 네트워크를 내렸다.

## 테스트 변이 확인

- 링크를 교체할 때 기존 목록 삭제를 잠시 빼자 `should replace the previous links`가 실패했다(1개 실행, 1개 실패).
- 관리 화면의 주소 검증 조건을 잠시 반대로 바꾸자 `should explain an invalid address without saving`가 저장 요청 호출 단언에서 실패했다(1개 실행, 1개 실패).
- 두 변이를 원복한 뒤 원래 코드를 검증했다.


## Green 기록

- 백엔드 관련 테스트 136개와 프론트 관련 테스트 112개가 모두 통과했다. 추가 테스트는 백엔드 20개와 프론트 9개다.
- 프론트 타입 검사에서 누락된 기존 응답 fixture 2곳을 채웠다. 새 테스트의 버튼 조회에 지원되지 않는 옵션을 빼고 비동기 호출을 기다렸다. 기존 테스트 단언과 새 테스트의 요청 내용 단언은 그대로다.
- TanStack Query가 mutation 함수에 전달하는 실행 컨텍스트를 API 함수에 넘기지 않도록 태그와 같은 호출형을 썼다.
- 커버리지 수집은 하네스에 설정되어 있지 않다.
