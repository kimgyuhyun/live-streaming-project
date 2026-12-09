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

- [x] [경계] `ChannelManagePage` — should allow adding a fifth link when four links are saved

- 바로 통과: 기존 구현으로 새 시나리오 1개가 통과했다. 화면 한도를 잠시 4로 바꾸자 버튼 활성화 단언이 실패했고, 5로 원복하면 통과했다.

### 리뷰 후 추가

- [x] [경계] `ChannelPage` — should preserve a visible hostname when removing www would leave the label empty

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-09). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 저장 200 및 스튜디오 조회의 등록 순서

✅ 충족
- 테스트: `should save and read links in registration order` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:204`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelController.java:33`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/channel/ChannelService.java:93`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`
- 근거: 두 URL과 순서를 저장 응답과 다음 스튜디오 응답에서 배열 동등성으로 각각 확인한다.

### AC 2 — 기존 목록을 새 목록으로 교체

✅ 충족
- 테스트: `should replace the previous links` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:214`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelService.java:93`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:93`
- 근거: 같은 세션으로 앞의 URL을 저장한 뒤 다른 URL을 하나 보내고, 다음 조회가 두 번째 URL만 갖는지 확인한다.

### AC 3 — 빈 배열을 보내면 목록 삭제

✅ 충족
- 테스트: `should clear the links when the list is empty` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:225`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:11`, `backend/src/main/java/com/livestream/channel/ChannelService.java:101`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 링크가 있는 채널에 빈 배열을 저장해 200을 받은 뒤 스튜디오 응답의 배열 타입과 빈 값을 확인한다.

### AC 4 — 쉼표가 든 URL을 한 원소로 보존

✅ 충족
- 테스트: `should preserve a comma inside a single link` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:236`)
- 구현·기록: `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 쉼표가 든 원문 하나와 조회 배열 전체를 비교한다. 집계와 분리에 공백을 쓴다.

### AC 5 — 300자 URL 5개 저장 및 공개 조회

✅ 충족
- 테스트: `should save five links of exactly 300 characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:247`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:13`, `backend/src/main/java/com/livestream/channel/ChannelService.java:102`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`
- 근거: 서로 다른 정확히 300자 URL 5개의 저장 200과 공개 조회 배열 전체를 확인한다. 299자·4개(`ChannelIntegrationTest.java:259`)와 301자·6개(279, 270)도 검증한다.

### AC 6 — 6개를 보내면 400 INVALID_INPUT

✅ 충족
- 테스트: `should reject a sixth link` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:270`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:13`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: HTTP 상태·코드·개수 오류 문구를 직접 확인한다. 4개와 5개 저장 성공은 각각 백엔드 259, 247행에서 검증한다.

### AC 7 — 301자 URL을 보내면 400 INVALID_INPUT

✅ 충족
- 테스트: `should reject a link of 301 characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:279`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:15`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: 301자 URL 하나를 보내 상태·코드·주소 오류 문구를 확인한다. 299자와 300자의 저장·조회도 259, 247행에서 확인한다.

### AC 8 — 스크립트 스킴 거부

✅ 충족
- 테스트: `should reject a script scheme` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:285`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: 금지 스킴 입력의 400, INVALID_INPUT 및 주소 오류 문구를 검사한다. 검증을 통과한 요청만 서비스에 전달한다.

### AC 9 — FTP 스킴 거부

✅ 충족
- 테스트: `should reject an FTP scheme` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:291`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: FTP URL 입력의 400, 오류 코드 및 주소 오류 문구를 확인한다.

### AC 10 — 호스트가 없는 주소 거부

✅ 충족
- 테스트: `should reject a link without a host` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:297`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 스킴만 있는 입력과 스킴 바로 뒤가 슬래시인 입력에 400, 오류 코드 및 주소 오류 문구를 확인한다.

### AC 11 — 공백을 포함한 주소 거부

✅ 충족
- 테스트: `should reject a link containing an ASCII space` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:304`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 경로 내부에 공백이 있는 입력의 400, 오류 코드 및 주소 오류 문구를 확인한다. 서버에서 문자열을 그대로 검증한다.

### AC 12 — 한글을 인코딩하지 않은 주소 거부

✅ 충족
- 테스트: `should reject unencoded non-ASCII characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:310`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 한글이 들어 있는 직접 입력의 400, 오류 코드 및 주소 오류 문구를 확인한다.

### AC 13 — 목록이 null이면 오류이며 기존 링크 유지

✅ 충족
- 테스트: `should preserve saved links when the list is null` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:316`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:12`, `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:20`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 기존 링크를 저장한 뒤 null 본문 필드의 400, 코드, 누락 메시지와 이후 배열의 동등성을 확인한다. 필드 생략도 328행에서 확인한다.

### AC 14 — 비로그인 저장 401

✅ 충족
- 테스트: `should reject a missing session` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:334`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:44`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 세션 쿠키 없이 새 PUT 경로를 호출한다. Red 때도 같은 스튜디오 권한 규칙이 먼저 적용되고 Green 후에도 해당 경로에서 401을 확인한다.

### AC 15 — 일반 회원 저장 403

✅ 충족
- 테스트: `should reject a member without the streamer role` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:340`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 실제 일반 회원으로 로그인해 403과 FORBIDDEN을 확인한다. Red 때부터 스튜디오 역할 가드가 적용되었다.

### AC 16 — A가 저장해도 B의 링크 유지

✅ 충족
- 테스트: `should only change the authenticated streamer's links` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:350`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/channel/ChannelService.java:94`
- 근거: B에 한 주소를 저장한 후 A가 다른 주소를 저장한다. 각자의 세션으로 두 응답을 조회해 각 배열 전체를 비교한다.

### AC 17 — 로그인 없는 공개 조회의 저장 배열과 빈 배열

✅ 충족
- 테스트: `should return saved and empty links on public reads` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:365`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:59`, `backend/src/main/java/com/livestream/channel/ChannelController.java:22`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 세션을 붙이지 않은 GET 두 번의 상태를 확인한다. 링크가 있는 채널은 두 URL의 등록 순서를, 없는 채널은 빈 배열 타입과 값을 각각 확인한다.

### AC 18 — 공개 조회 응답에서 링크·태그·카테고리 동시 확인

✅ 충족
- 테스트: `should return links with the saved tags and category` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:379`)
- 구현·기록: `backend/src/main/resources/mapper/channel/ChannelMapper.xml:39`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:54`, `backend/src/main/java/com/livestream/channel/ChannelService.java:124`
- 근거: 같은 채널에 세 종류의 실제 데이터를 저장한 뒤 링크 배열, 태그 배열, 카테고리 ID와 이름을 한 응답에서 비교한다.

### AC 19 — 기존 데이터가 있는 Compose DB에서 V20 적용 및 빈 링크 조회

✅ 충족
- 수동 확인: 같은 격리 Compose DB의 V19 및 V20 확인 기록
- 구현·기록: `backend/src/main/resources/db/migration/V20__add_channel_links.sql:1`, `docs/result/scenarios/issue-122.md:151`
- 근거: 위 수동 확인 절에서 격리 Compose 프로젝트의 같은 Oracle 볼륨을 사용한 V19→V20 순서, V19 시점의 기존 채널 등록, Flyway V20 성공 기록, 비인증 GET 200과 빈 배열을 확인했다.

### AC 20 — 관리 화면에서 두 주소를 등록 순서로 표시

✅ 충족
- 테스트: `should show saved links in registration order` (`frontend/src/pages/ChannelManagePage.test.tsx:92`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:16`, `frontend/src/pages/ChannelManagePage.tsx:197`
- 근거: 두 주소가 든 응답을 화면에 공급하고 리스트 항목 안의 텍스트를 순서까지 비교한다.

### AC 21 — 추가 시 두 URL을 보내고 저장 응답으로 다시 표시

✅ 충족
- 테스트: `should append the trimmed URL and render the saved response` (`frontend/src/pages/ChannelManagePage.test.tsx:101`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:165`, `frontend/src/pages/ChannelManagePage.tsx:178`, `frontend/src/api/channels.ts:50`
- 근거: 앞뒤 공백을 넣어 입력한 주소가 기존 링크의 뒤에 붙어 한 번 전송되는지와 제출 URL과 다른 서버 응답 주소가 DOM에 표시되는지를 각각 확인한다.

### AC 22 — 첫 주소의 X를 누르면 남은 주소만 전송

✅ 충족
- 테스트: `should save only the remaining URL after removal` (`frontend/src/pages/ChannelManagePage.test.tsx:114`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:203`, `frontend/src/api/channels.ts:50`
- 근거: 첫 URL 삭제 버튼을 눌러 두 번째 URL만 한 번 전송하는지를 확인하고 DOM의 삭제 및 잔존도 검사한다. 구현은 누른 위치만 제외한다.

### AC 23 — 등록된 링크가 5개면 추가 버튼 비활성화

⚠️ 부분 충족
- 테스트: `should disable adding a link at five saved links` (`frontend/src/pages/ChannelManagePage.test.tsx:126`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:12`, `frontend/src/pages/ChannelManagePage.tsx:175`, `frontend/src/pages/ChannelManagePage.tsx:244`
- 근거: 정확히 5개에서 비활성화는 확인했다. 4개에서 UI로 5번째를 추가할 수 있는 직전 경계 테스트가 없다. 백엔드 4개 테스트는 화면에서 버튼을 일찍 막는 결함을 잡지 못한다. 6개는 서버가 저장을 거부하므로 실제 UI에 올 수 없는 경우다. `rg` 결과에 해당 UI 경계 테스트는 126행 한 건만 있다.

### AC 24 — 스킴 없는 입력에서 저장을 막고 입력 아래 오류 표시

✅ 충족
- 테스트: `should explain an invalid address without saving` (`frontend/src/pages/ChannelManagePage.test.tsx:137`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:178`, `frontend/src/pages/ChannelManagePage.tsx:220`, `frontend/src/pages/ChannelManagePage.tsx:253`, `frontend/src/pages/channelLink.ts:1`
- 근거: 스킴 없는 주소를 입력하여 저장 호출이 없고, 링크 오류가 입력 DOM 뒤에 표시되는지 검사한다. 기존 변이 검사는 호출 검증이 실제 실패함을 확인했다.

### AC 25 — 400 응답에서 기존 목록을 보존하고 서버 문구 표시

✅ 충족
- 테스트: `should retain the saved links and show the server message when saving fails` (`frontend/src/pages/ChannelManagePage.test.tsx:148`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:166`, `frontend/src/pages/ChannelManagePage.tsx:175`, `frontend/src/pages/ChannelManagePage.tsx:253`, `frontend/src/api/client.ts:41`
- 근거: 400 거절 뒤 서버 문구 그대로 표시되는지와 입력보다 뒤에 있는지, 원래 URL만 목록에 남는지를 확인한다.

### AC 26 — 링크를 추가해도 이름·소개·프로필 저장 상태 보존

✅ 충족
- 테스트: `should preserve unsaved profile fields and the save button state when adding a link` (`frontend/src/pages/ChannelManagePage.test.tsx:162`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:59`, `frontend/src/pages/ChannelManagePage.tsx:72`, `frontend/src/pages/ChannelManagePage.tsx:169`, `frontend/src/pages/ChannelManagePage.tsx:220`
- 근거: 저장 전의 이름과 소개를 바꾼 뒤 링크 추가 성공을 기다린다. 입력 두 값과 저장 버튼 비활성 여부를 비교하고 프로필 저장 호출이 없음을 확인한다.

### AC 27 — 채널 소개 바로 아래 등록 순서의 호스트·원래 링크·새 탭

✅ 충족
- 테스트: `should show ordered host names below the description with safe new-tab links` (`frontend/src/pages/ChannelPage.test.tsx:81`)
- 구현·기록: `frontend/src/pages/ChannelPage.tsx:18`, `frontend/src/pages/ChannelPage.tsx:119`
- 근거: 소개 다음 DOM 요소가 링크 목록임을 확인하고 두 항목의 호스트·원본 주소·target·rel을 순서대로 비교한다.

### AC 28 — 링크 없는 채널에서 공개 목록 숨김

✅ 충족
- 테스트: `should omit the social links row when there are no links` (`frontend/src/pages/ChannelPage.test.tsx:97`)
- 구현·기록: `frontend/src/pages/ChannelPage.tsx:120`
- 근거: 소개가 표시되어 로딩이 끝난 뒤 목록이 없음을 확인한다. Red의 기존 동작은 원래 링크 목록이 없었기 때문이며 81행의 양성 케이스와 함께 읽으면 렌더 생략 규칙을 검증한다.

### 요약

AC 28개 중 — ✅ 27 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `ChannelManagePage` — should allow adding a fifth link when four links are saved

### 가짜 테스트 목록

없음. Red에서 통과한 권한 두 건과 빈 목록 한 건의 대상 경로 및 단언을 본문에 확인했다. 새 변이 검사는 요청받지 않았다.

### 범위 대조 참고

- 운영 diff는 V20, 채널 조회·저장의 매퍼·서비스·컨트롤러 및 타입, 채널 관리·채널 페이지·API와 주소 검사 안에 있다.
- 공개 조회와 내 채널 조회는 기존 SELECT 안에서 링크를 집계한다. 방송 목록 쿼리, Redis, 시청자 집계, nginx, 인가 설정의 운영 diff는 없다.
- 기존 채널 응답 기대값에 더한 배열은 `links`이며, 기존 매퍼 테스트 대역은 새 메서드의 위임만 추가했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding utf8 C:/tdd-harness/agents/ac-verifier.md`로 검증 지시를 읽었다.
2. `Get-Content -Raw -Encoding utf8 .claude/harness.json`, `git status --short --branch`, `git diff --name-status 928d0cf...4d02af6`, `node C:/tdd-harness/scripts/check-scenarios.mjs 122 928d0cf...4d02af6`으로 설정, 브랜치, 파일 범위, 시나리오 29개와 테스트 29개 일치를 확인했다.
3. `gh issue view 122`로 GitHub에서 AC 28개와 중단 조건을 확인했다.
4. `rg -n '^##|^- \\[[ x]\\]|^\\| [0-9]' docs/result/scenarios/issue-122.md`로 AC 대조, Red와 Green 기록, 수동 확인 위치를 찾았다.
5. `rg -n -A 12 -B 2 … ChannelIntegrationTest.java`, `rg -n -A 17 -B 3 … ChannelManagePage.test.tsx ChannelPage.test.tsx`로 백엔드·프론트 테스트 본문과 기대값을 확인했다.
6. `rg -n -A 10 -B 3 …`로 컨트롤러·서비스·매퍼·인가 규칙 및 두 화면·API·주소 검사 구현을 읽었다. V20 수동 기록에는 격리 프로젝트의 마이그레이션 이력과 기존 채널의 응답이 있었다.
7. `rg -n 'four|at five|MAX_LINKS|1-character host|single-character host|channel links|소셜 링크' frontend/src/pages/ChannelManagePage.test.tsx backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java docs/result/scenarios/issue-122.md`에서 4개 경계 검증은 백엔드에만 있고 해당 화면은 5개일 때만 확인하는 것을 확인했다.
8. `Get-Content -Encoding utf8 backend/src/main/java/com/livestream/channel/ChannelService.java`의 90~132행, `rg -n … backend/src/main`, 프론트 테스트·클라이언트의 줄 번호 검색 및 기존 채널 테스트의 `git diff`로 구현 참조와 fixture 변경을 대조했다.

---

## AC 검증 (재검증 2026-12-09)

> `harness:ac-verifier` 재검증 출력 원문.

### AC 1 — 저장 200 및 스튜디오 조회의 등록 순서

✅ 충족
- 테스트: `should save and read links in registration order` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:204`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelController.java:33`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/channel/ChannelService.java:93`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`
- 근거: 성공 저장과 후속 스튜디오 조회 모두 두 주소의 등록 순서를 확인한다.

### AC 2 — 기존 목록을 새 목록으로 교체

✅ 충족
- 테스트: `should replace the previous links` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:214`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelService.java:93`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:93`
- 근거: 같은 세션에서 두 번 저장한 뒤 마지막 주소만 반환되는지 확인한다.

### AC 3 — 빈 배열을 보내면 목록 삭제

✅ 충족
- 테스트: `should clear the links when the list is empty` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:225`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:11`, `backend/src/main/java/com/livestream/channel/ChannelService.java:101`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 링크가 있는 채널에 빈 배열을 저장하고 내 채널의 빈 배열 응답을 확인한다.

### AC 4 — 쉼표가 든 URL을 한 원소로 보존

✅ 충족
- 테스트: `should preserve a comma inside a single link` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:236`)
- 구현·기록: `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 쉼표가 포함된 주소가 배열의 원소 하나로 그대로 유지된다.

### AC 5 — 300자 URL 5개 저장 및 공개 조회

✅ 충족
- 테스트: `should save five links of exactly 300 characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:247`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:13`, `backend/src/main/java/com/livestream/channel/ChannelService.java:102`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`
- 근거: 각각 300자인 주소 5개를 저장하고 공개 응답 배열과 대조한다. 299자·4개 성공 및 301자·6개 실패와 짝을 이룬다.

### AC 6 — 6개를 보내면 400 INVALID_INPUT

✅ 충족
- 테스트: `should reject a sixth link` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:270`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:13`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: 유효 주소 6개의 HTTP 상태·코드·한도 문구를 확인한다.

### AC 7 — 301자 URL을 보내면 400 INVALID_INPUT

✅ 충족
- 테스트: `should reject a link of 301 characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:279`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:15`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: 301자의 HTTP 상태·코드·주소 오류 문구를 확인한다. 299자와 300자 저장도 검증된다.

### AC 8 — 스크립트 스킴 거부

✅ 충족
- 테스트: `should reject a script scheme` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:285`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: 금지된 스크립트 스킴 입력이 서버 검증에서 거부된다.

### AC 9 — FTP 스킴 거부

✅ 충족
- 테스트: `should reject an FTP scheme` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:291`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:32`
- 근거: FTP 스킴 주소의 HTTP 상태·코드·주소 오류 문구를 검사한다.

### AC 10 — 호스트가 없는 주소 거부

✅ 충족
- 테스트: `should reject a link without a host` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:297`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 스킴만 보내는 경우와 호스트 전에 슬래시가 시작되는 경우를 거부한다.

### AC 11 — 공백을 포함한 주소 거부

✅ 충족
- 테스트: `should reject a link containing an ASCII space` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:304`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 주소 경로의 공백을 포함한 값을 처리하기 전에 거부한다.

### AC 12 — 한글을 인코딩하지 않은 주소 거부

✅ 충족
- 테스트: `should reject unencoded non-ASCII characters` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:310`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:16`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 한글이 들어간 주소의 서버 검증 오류를 확인한다.

### AC 13 — 목록이 null이면 오류이며 기존 링크 유지

✅ 충족
- 테스트: `should preserve saved links when the list is null` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:316`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:12`, `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:20`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 기존 링크 저장 후 null 목록에 대한 검증 오류와 조회 배열의 불변을 확인한다. 필드 누락도 별도로 검증한다.

### AC 14 — 비로그인 저장 401

✅ 충족
- 테스트: `should reject a missing session` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:334`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:44`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 세션 없이 새 PUT 경로에 도달하면 기존 인증 규칙에서 401을 반환한다.

### AC 15 — 일반 회원 저장 403

✅ 충족
- 테스트: `should reject a member without the streamer role` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:340`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/main/java/com/livestream/channel/ChannelController.java:57`
- 근거: 일반 회원으로 실제 로그인한 세션은 스튜디오 역할 규칙에서 403 FORBIDDEN을 받는다.

### AC 16 — A가 저장해도 B의 링크 유지

✅ 충족
- 테스트: `should only change the authenticated streamer's links` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:350`)
- 구현·기록: `backend/src/main/java/com/livestream/channel/ChannelController.java:57`, `backend/src/main/java/com/livestream/channel/ChannelService.java:94`
- 근거: 서로 다른 두 세션을 이용해 A 저장 뒤 A와 B의 배열을 개별 조회한다.

### AC 17 — 로그인 없는 공개 조회의 저장 배열과 빈 배열

✅ 충족
- 테스트: `should return saved and empty links on public reads` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:365`)
- 구현·기록: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:59`, `backend/src/main/java/com/livestream/channel/ChannelController.java:22`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:45`, `backend/src/main/java/com/livestream/channel/Channel.java:155`
- 근거: 로그인하지 않은 두 GET으로 링크가 있는 배열의 순서 및 빈 배열의 타입과 값을 확인한다.

### AC 18 — 공개 조회 응답에서 링크·태그·카테고리 동시 확인

✅ 충족
- 테스트: `should return links with the saved tags and category` (`backend/src/test/java/com/livestream/channel/ChannelIntegrationTest.java:379`)
- 구현·기록: `backend/src/main/resources/mapper/channel/ChannelMapper.xml:39`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml:54`, `backend/src/main/java/com/livestream/channel/ChannelService.java:124`
- 근거: 같은 채널의 링크와 태그 배열 및 카테고리 ID·이름을 공개 응답에서 비교한다.

### AC 19 — 기존 데이터가 있는 Compose DB에서 V20 적용 및 빈 링크 조회

✅ 충족
- 수동 확인: 같은 격리 Compose DB의 V19 및 V20 확인 기록
- 구현·기록: `backend/src/main/resources/db/migration/V20__add_channel_links.sql:1`, `docs/result/scenarios/issue-122.md:157`
- 근거: 격리 Compose의 V19 Oracle 볼륨에 채널을 등록한 뒤 같은 볼륨에 V20을 적용했다. 성공 이력과 기존 채널 비인증 GET 200 및 links 빈 배열의 수동 기록을 검토했다.

### AC 20 — 관리 화면에서 두 주소를 등록 순서로 표시

✅ 충족
- 테스트: `should show saved links in registration order` (`frontend/src/pages/ChannelManagePage.test.tsx:92`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:16`, `frontend/src/pages/ChannelManagePage.tsx:197`
- 근거: 두 리스트 항목의 주소 텍스트를 등록 순서대로 비교한다.

### AC 21 — 추가 시 두 URL을 보내고 저장 응답으로 다시 표시

✅ 충족
- 테스트: `should append the trimmed URL and render the saved response` (`frontend/src/pages/ChannelManagePage.test.tsx:101`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:165`, `frontend/src/pages/ChannelManagePage.tsx:178`, `frontend/src/api/channels.ts:50`
- 근거: 입력을 트림하여 목록 뒤에 붙여 보내고, 입력값과 다른 저장 응답 주소가 화면을 갱신하는지 확인한다.

### AC 22 — 첫 주소의 X를 누르면 남은 주소만 전송

✅ 충족
- 테스트: `should save only the remaining URL after removal` (`frontend/src/pages/ChannelManagePage.test.tsx:114`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:203`, `frontend/src/api/channels.ts:50`
- 근거: 첫 링크의 삭제 버튼으로 남은 주소만 한 번 전송하고 첫 링크가 화면에서 제거되는지 확인한다.

### AC 23 — 등록된 링크가 5개면 추가 버튼 비활성화

✅ 충족
- 테스트: `should allow adding a fifth link when four links are saved` (`frontend/src/pages/ChannelManagePage.test.tsx:137`), `should disable adding a link at five saved links` (`frontend/src/pages/ChannelManagePage.test.tsx:126`)
- 구현: `frontend/src/pages/ChannelManagePage.tsx:12`, `frontend/src/pages/ChannelManagePage.tsx:175`, `frontend/src/pages/ChannelManagePage.tsx:188`, `frontend/src/pages/ChannelManagePage.tsx:247`, `backend/src/main/java/com/livestream/channel/UpdateLinksRequest.java:13`
- 근거: 초기 링크 4개에서 버튼 활성 상태를 단언한 뒤, 실제 UI로 다섯 번째 링크를 입력·제출한다. 정확한 5개 배열을 한 번 전송하는지와 저장 결과 렌더링을 검증한다. 기존 테스트는 5개일 때 버튼이 비활성화되는지 확인한다. 서버가 링크 6개 저장을 거부하므로 6개는 도달할 수 없는 화면 상태다. 두 테스트 모두 재검증에서 통과했다.

### AC 24 — 스킴 없는 입력에서 저장을 막고 입력 아래 오류 표시

✅ 충족
- 테스트: `should explain an invalid address without saving` (`frontend/src/pages/ChannelManagePage.test.tsx:152`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:178`, `frontend/src/pages/ChannelManagePage.tsx:220`, `frontend/src/pages/ChannelManagePage.tsx:253`, `frontend/src/pages/channelLink.ts:1`
- 근거: 스킴 없는 주소에서 저장 호출이 없고 입력 아래에 오류가 뜨는지 확인한다.

### AC 25 — 400 응답에서 기존 목록을 보존하고 서버 문구 표시

✅ 충족
- 테스트: `should retain the saved links and show the server message when saving fails` (`frontend/src/pages/ChannelManagePage.test.tsx:163`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:166`, `frontend/src/pages/ChannelManagePage.tsx:175`, `frontend/src/pages/ChannelManagePage.tsx:253`, `frontend/src/api/client.ts:41`
- 근거: 400 응답의 서버 문구를 그대로 표시하고 기존 목록을 보존하는지 확인한다.

### AC 26 — 링크를 추가해도 이름·소개·프로필 저장 상태 보존

✅ 충족
- 테스트: `should preserve unsaved profile fields and the save button state when adding a link` (`frontend/src/pages/ChannelManagePage.test.tsx:177`)
- 구현·기록: `frontend/src/pages/ChannelManagePage.tsx:59`, `frontend/src/pages/ChannelManagePage.tsx:72`, `frontend/src/pages/ChannelManagePage.tsx:169`, `frontend/src/pages/ChannelManagePage.tsx:220`
- 근거: 프로필 이름·소개를 편집한 채 링크를 저장해 입력과 저장 버튼 상태를 비교하고 프로필 저장은 호출하지 않는다.

### AC 27 — 채널 소개 바로 아래 등록 순서의 호스트·원래 링크·새 탭

✅ 충족
- 테스트: `should show ordered host names below the description with safe new-tab links` (`frontend/src/pages/ChannelPage.test.tsx:81`)
- 구현·기록: `frontend/src/pages/ChannelPage.tsx:18`, `frontend/src/pages/ChannelPage.tsx:119`
- 근거: 소개 다음 행에서 호스트·원본 주소·새 탭·rel을 두 항목 순서대로 비교한다.

### AC 28 — 링크 없는 채널에서 공개 목록 숨김

✅ 충족
- 테스트: `should omit the social links row when there are no links` (`frontend/src/pages/ChannelPage.test.tsx:97`)
- 구현·기록: `frontend/src/pages/ChannelPage.tsx:120`
- 근거: 채널 소개가 렌더링된 뒤 비어 있는 링크 행의 부재를 검증한다. 앞선 양성 테스트로 링크 행 표시를 함께 확인했다.

### 요약

AC 28개 중 — ✅ 28 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. AC 23의 바로 통과 테스트는 버튼의 활성 상태와 컴포넌트가 보낸 전체 배열을 직접 단언한다. 구현자 기록의 한도 4 변이에서 활성 상태 단언이 실패했다. 이번에는 변이를 추가하지 않고 두 화면 경계를 재실행했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding utf8 C:/tdd-harness/agents/ac-verifier.md`, `git status --short --branch`, `git log --oneline -4`, `git diff --stat 4d02af6..HEAD`로 검증 지시와 비교할 HEAD를 확인했다.
2. `Get-Content -Encoding utf8 .claude/harness.json`, `Get-Content -Encoding utf8 docs/result/scenarios/issue-122.md`, `gh issue view 122 --json body,title,state,url`로 검증 설정, 기존·추가 근거 및 GitHub AC 28개를 확인했다.
3. 프론트 디렉터리에서 `node ./node_modules/vitest/vitest.mjs run --testNamePattern 'should allow adding a fifth link|should disable adding a link at five saved links' src/pages/ChannelManagePage.test.tsx`를 실행했다. 테스트 2개가 통과했다(필터 제외 9개).
4. `node C:/tdd-harness/scripts/check-scenarios.mjs 122 main...HEAD`로 시나리오와 추가 테스트 30개가 일치함을 확인했다.
5. `rg -n -A …`와 `Get-Content -Encoding utf8 frontend/src/pages/ChannelManagePage.test.tsx | Select-Object -Skip 135 -First 16`으로 백엔드·프론트 테스트의 단언과 구현을 대조했다.
6. `git diff --name-only main...HEAD`, `git diff --stat 4d02af6..HEAD -- backend/src/main frontend/src/pages/ChannelManagePage.tsx`로 변경 범위를 확인했다. 추가 검증 단계에서 해당 운영 코드에는 변경이 없었다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-09). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ V20 테이블 `channel_link`와 채널 외래 키, 순서 기본 키 — `backend/src/main/resources/db/migration/V20__add_channel_links.sql`
- ✅ 새 저장 API `PUT /api/studio/links` 및 요청 검증 DTO — `backend/src/main/java/com/livestream/channel/ChannelController.java`, `UpdateLinksRequest.java`
- ✅ 채널 조회·수정 응답에 `links` 추가 — `backend/src/main/java/com/livestream/channel/Channel.java`, `ChannelResponse.java`, `ChannelService.java`
- ✅ 기존 채널 SELECT 내부 링크 집계와 링크 교체용 SQL — `backend/src/main/resources/mapper/channel/ChannelMapper.xml`, `backend/src/main/java/com/livestream/channel/ChannelMapper.java`
- ✅ 채널 관리의 별도 저장 폼, 공개 채널 링크 행, 주소 규칙 검사, 채널 API와 화면 스타일 — `frontend/src/pages/ChannelManagePage.tsx`, `ChannelManagePage.module.css`, `ChannelPage.tsx`, `ChannelPage.module.css`, `channelLink.ts`, `frontend/src/api/channels.ts`
- ✅ 백엔드 기존 테스트의 응답 계약 반영 및 테스트 대역 위임 — `ChannelControllerTest.java`, `ChannelOperatorControllerTest.java`, `ChannelServiceTest.java`, `StreamerApplicationReviewIntegrationTest.java`. 기존 기대값에는 `links`만 추가됐다. `ChannelIntegrationTest.java`는 시나리오만 추가됐다.
- ✅ 프론트 기존 테스트의 `links` fixture 및 새 테스트 — `ChannelManagePage.test.tsx`, `ChannelPage.test.tsx`, `StudioLayout.test.tsx`, `StudioAlertsPage.test.tsx`, `StudioBroadcastPage.test.tsx`, `StudioFollowersPage.test.tsx`. 기존 단언은 유지됐다.

목록에 있으나 바뀌지 않음:

- Redis 키, nginx 설정과 캐시 키, `SecurityConfig`, `BroadcastMapper.xml`, `ViewerCounter`, `ViewerSnapshot`

### 🔴 1 — `www.`만 있는 호스트의 공개 링크에 이름이 사라진다

- 위치: `frontend/src/pages/ChannelPage.tsx:20`, `frontend/src/pages/ChannelPage.tsx:124`
- 상황: `https://www./`는 이슈의 ASCII와 한 글자 이상 호스트 규칙을 충족한다. URL 파서가 돌려준 호스트는 `www.`다. 화면은 글자와 접근 가능한 이름이 없는 링크를 그려 방문자가 등록된 링크를 확인할 수 없다.
- 근거: 주소 검사에는 호스트 앞글자를 `/`, `?`, `#`로 제한하는 조건만 있다(`channelLink.ts:2`, `UpdateLinksRequest.java:16`). 호스트 표시 함수가 `www.`를 제거한 뒤 빈 값도 그대로 반환한다. 제거하고 남은 호스트가 없을 때 원래 호스트를 유지하면 저장 계약과 원래 `href`를 유지하면서 링크를 읽을 수 있다.
- 제안 시나리오: - [ ] [경계] `ChannelPage` — should preserve a visible hostname when removing www would leave the label empty

### 확인한 동작

- 본인 채널 ID는 인증된 회원 ID로 찾는다. `@Transactional` 아래에서 기존 채널 행 잠금을 얻은 뒤 링크 삭제와 순차 삽입을 수행한다. 저장 목록이 비어 있어도 잠글 채널 행이 있다. 두 채널 조회에는 같은 `columns`를 쓰는 SELECT가 각각 하나 있다.
- 새 쓰기 경로는 기존 `/api/studio/**` 역할 규칙과 약관 인터셉터에 포함된다. HTTP 함수는 같은 출처의 API로 보낸다. 공개 링크의 `href`는 저장값이며, 새 탭 링크에 `noopener noreferrer`가 있다.
- 이름과 소개를 저장하는 버튼은 `form` 속성으로 프로필 폼을 지정한다. 링크 폼의 저장은 별도 mutation에서 응답의 `links`만 캐시에 합친다. 같은 주소를 여러 번 등록해도 삭제할 위치를 인덱스로 고른다.

- **요약** — 🔴 1 / 🟡 0 / ⚪ 0 · 범위 ❌ 0
- **판단하지 않은 것** — 주소 사이트의 응답, 의존성 취약점, 성능 측정은 이 코드 리뷰의 범위에서 제외했다. 테스트 실행은 독립 AC 판정과 회귀 검증 기록에서 확인한다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding utf8 C:/tdd-harness/agents/code-reviewer.md`와 `.claude/harness.json`을 읽었다. `git diff --stat 928d0cf...ab06da4`, `git diff --check 928d0cf...ab06da4`, `git status --short --branch`로 대상과 공백 검사를 확인했다.
2. `gh issue view 122 --json body --jq .body`로 이슈의 변경 목록과 중단 조건을 확인했다.
3. `git diff 928d0cf...ab06da4 -- backend/src/main`, 프론트 운영 diff, `rg`로 채널 행 잠금·매퍼 SELECT·`/api/studio/**` 적용을 대조했다.
4. `git diff --unified=0 --diff-filter=M 928d0cf...ab06da4`의 테스트 변경 줄과 `git diff --word-diff=plain`으로 기존 단언 및 fixture 수정을 대조했다. 시나리오 시그니처·위험 표와 PRD 채널 약관 결정, 코드 컨벤션을 읽었다.
5. Node의 `RegExp`와 `new URL` 표현식으로 `https://www./`의 규칙 결과는 `true`, 호스트는 `www.`, 접두사 제거 결과는 빈 문자열임을 확인했다. 프로젝트 테스트는 실행하지 않았다.
6. `git diff --name-only 928d0cf...ab06da4`를 제한 경로로 확인해 방송 목록·시청자 집계·nginx·보안 설정·측정 스크립트 변경이 없음을 확인했다. `git ls-tree -r --name-only ab06da4 backend/src/main/resources/db/migration`으로 V19와 새 V20을 확인했다.

### 결함 처리

- 🔴 1 고침. `https://www./`를 줄 때 링크 이름이 없어서 새 테스트가 실패했다(1개 실행, 1개 실패). 접두어 뒤에 호스트 글자가 있을 때만 `www.`를 제거하도록 수정했다. 공개 채널·관리 화면 테스트 51개가 통과했다.

## Refactor 기록

- 코드 리뷰의 구조 지적은 0건이었다. 링크 저장은 기존 채널 행 잠금·조회·응답 경로를 재사용한다. 이번 diff에 구조만 바꿀 항목이 없어 구현을 더 수정하지 않았다.

## 보안 점검

- 즉시 수정이 필요한 항목은 0건이다. 타입 검사에서 Java 컴파일·테스트 컴파일과 TypeScript를 확인했다.
- 스튜디오 역할·약관 검사를 거친 뒤 인증 주체의 채널만 갱신한다. 링크는 `@Valid`로 검증해 MyBatis 바인드 변수로 넘기며, 공개 페이지는 React가 그린 HTTP(S) 앵커를 `noopener noreferrer`와 함께 사용한다.
- 변경된 운영 코드에 자격증명 리터럴, 클라이언트 공개 환경변수, 주소·개인정보 로그, HTML 직접 주입이 없음을 변경 줄에서 확인했다. 환경·의존성 설정 및 잠금 파일은 변경하지 않았다.
- 외부 `npm audit`는 프로젝트 의존성 메타데이터를 외부 npm 레지스트리로 전송할 명시적 승인이 없다는 이유로 자동 검토가 거부했다. 로컬 `npm audit --offline --json`은 종료 0과 결과 0건을 반환했다. 최신 레지스트리 권고는 확인하지 못했다.

### 전체 검증 결과

- 첫 `{verify}`의 백엔드 빌드는 테스트 997개 중 기존 캐시 시간 경계 테스트 2개가 실패해 종료 코드 1을 반환했다. 링크 Oracle 통합 테스트는 20개 모두 통과했다.
- `NginxBroadcastListCacheTest.java:132`는 `expected: "EXPIRED" but was: "HIT"`를 반환했다. `NginxChannelCacheTest.java:209`는 `expected: 2L but was: 1L`를 반환했다.
- 두 캐시 클래스는 실제 nginx 설정과 가짜 Spring 응답을 사용한다. 해당 파일을 고치지 않은 상태로 두 클래스만 재실행해 20개 모두 통과했다.
- 설정된 전체 검증을 다시 실행해 종료 코드 0을 확인했다. 백엔드 빌드와 테스트 997개, 프런트 린트·빌드와 Vitest 388개, perf lint 위반 0개까지 통과했다.
- 프런트 린트의 `OverlayTtsPage.tsx` 경고와 프런트 번들 크기 경고는 앞 이슈에서도 기록된 기존 경고다. Playwright 설정 파일이 없어 브라우저 E2E는 실행하지 않았다.

전체 검증: `{verify}` 통과, 코드 지문 cff9d4093993d6fafb51a9aff5f065851fe77fe7
