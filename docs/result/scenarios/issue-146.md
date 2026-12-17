# 이슈 #146 — 헤더에서 이름으로 오프라인 채널까지 찾는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/146
> PRD: `docs/result/prd/viewer.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

V3의 LOWER와 INSTR로 채널 이름의 부분 일치를 찾는다. 진행 중인 방송 여부는 기존 채널 조회의 공통 SQL 조각을 사용한다. 채널은 팔로워 수 내림차순, 동률이면 ID 오름차순으로 조회하고 21번째 후보로 다음 페이지를 판단한다.

### 타입

- `ChannelSearchController.searchChannels(String q, int offset): ChannelSearchPage` — 공개 GET `/api/search/channels`, offset 기본값 0
- `ChannelSearchService.searchChannels(String q, int offset): ChannelSearchPage`
- `ChannelMapper.searchChannels(String q, int offset): List<ChannelSearchItem>` — 결과 최대 21건
- `ChannelSearchItem(long channelId, String name, long followerCount, boolean live)`
- `ChannelSearchPage(List<ChannelSearchItem> items, boolean hasMore)`
- `fetchChannelSearch(q: string, offset: number, signal?: AbortSignal): Promise<ChannelSearchPage>` — `api/search.ts`, 서버와 같은 응답 필드

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| q 누락·공백 제거 후 2~30자 밖·음수 offset | INVALID_INPUT | 400 |

### 컴포넌트 Props

`Header`의 기존 Props를 유지한다. `SearchPage()`는 Props 없이 URL의 q를 읽는다. 공백 제거 후 2~30자 범위는 헤더와 결과 화면에서 같은 검증을 쓴다.

## 범위 확인

저장 구조는 그대로 사용한다. 기존 파일은 SecurityConfig, ChannelMapper(인터페이스와 매퍼 XML), StreamerApplicationReviewIntegrationTest(익명 ChannelMapper의 searchChannels 실제 매퍼 위임만), Header(컴포넌트·CSS·테스트), router를 변경한다. 채널 검색 컨트롤러·서비스·응답 타입·통합 테스트, SearchPage·스타일·테스트, api/search를 추가한다. 방송 묶음, 상세 조회, 방송 목록, 집계, 캐시에는 범위가 이어지지 않는다.

## 테스트 시나리오

### 정상

- [x] [정상] `Header` — should load trimmed search only after enter or button submission
- [x] [정상] `Header` — should open search from the icon and submit from the opened form
- [x] [정상] `searchChannels` — should find an offline channel by name and exclude a title-only match
- [x] [정상] `searchChannels` — should match Hangul and wildcard characters literally
- [x] [정상] `SearchPage` — should preserve Hangul and literal wildcard characters in the URL and API
- [x] [정상] `SearchPage` — should show offline channel details and link to the channel
- [x] [정상] `SearchPage` — should append one item at offset twenty and hide load more
- [x] [정상] `SearchPage` — should clear old items and restart at offset zero after a new submission

### 경계

- [x] [경계] `searchChannels` — should accept query lengths two three twenty-nine and thirty
- [x] [경계] `searchChannels` — should split ordered results at twenty and flag only when another row exists

### 예외

- [x] [예외] `Header` — should keep the current location and show guidance for invalid submissions
- [x] [예외] `SearchPage` — should show guidance without fetching for an invalid direct URL
- [x] [예외] `searchChannels` — should reject missing and invalid queries and a negative offset
- [x] [예외] `SearchPage` — should retry the first failed request at offset zero
- [x] [예외] `SearchPage` — should keep items and retry a failed load more at the same offset

## 기존 구현으로 이미 동작하는 시나리오

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 비로그인·입력 중 무요청·Enter 또는 버튼·trim 후 첫 묶음 | 테스트 | Header의 두 제출 동작과 첫 요청을 결과 화면과 함께 확인한다. |
| 2. 768px 미만에서 검색 아이콘으로 열고 제출 | 테스트 + 수동 확인 | Header의 아이콘·제출 이벤트는 테스트하고 CSS 표시 전환은 jsdom에서 계산하지 않으므로 브라우저에서 767px/768px를 확인한다. |
| 3. 유효하지 않은 검색어·API 검증 | 테스트 | Header의 빈 값·1·31자, 직접 URL의 누락·빈 값·1·31자, 비로그인 API의 누락·빈 값·1·31자 및 -1, 길이 2·3·29·30을 확인한다. offset 0은 첫 요청, 1은 정렬 대조에서 확인한다. |
| 4. 이름만 일치·오프라인 상태·팔로워 표시 | 테스트 | Oracle에서 제목 일치 제외와 오프라인 데이터를, SearchPage에서 표시를 확인한다. |
| 5. 한글·와일드카드 문자 그대로 | 테스트 | Oracle과 브라우저 URL·API 요청에서 확인한다. |
| 6. 20+1건·팔로워 수·ID 순·더 보기 제거 | 테스트 | Oracle에 19·20·21건을 두고 조회하며, SearchPage는 20건 뒤에 1건을 붙인다. |
| 7. 채널 링크 | 테스트 | SearchPage 링크를 눌러 이동 주소를 확인한다. |
| 8. 새 검색어 초기화·빈 결과 | 테스트 | Header에서 새 검색을 제출해 기존 목록이 사라지고 offset 0으로 요청하는지 확인한다. |
| 9. 첫 요청·더 보기 재시도 | 테스트 | SearchPage에서 요청 검색어와 offset을 확인하고 더 보기 오류가 기존 항목을 유지하는지 확인한다. |

**커버리지:** AC 9개 / 시나리오 15개 / 미커버 0개 / 테스트 아닌 확인 1개

### 브라우저 확인

767px에서 헤더의 검색 아이콘을 누르고 입력란이 표시되면 유효한 검색어를 제출한다. 결과의 주소와 첫 요청을 확인한다. 768px에서도 헤더에 처음부터 입력란이 보이고 같은 결과로 이동하는지 확인한다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 주소 직접 입력이 헤더 검증을 우회한다 | 시나리오 | should show guidance without fetching for an invalid direct URL |
| 특수 문자가 주소 또는 쿼리 전송 과정에서 바뀐다 | 시나리오 | should preserve Hangul and literal wildcard characters in the URL and API |

## Red 기록

- Gradle 종료 1. 신규 5건 모두 공개 권한 미구현으로 기대한 200·400 대신 401에서 실패했다.
- Vitest 종료 1. 신규 10건은 헤더의 이동·검색 아이콘·안내 미구현 또는 SearchPage의 `not implemented`로 실패했다. 기존 Header 4건은 통과했다.
- 시나리오 15건과 신규 테스트 15건의 이름 대조에서 불일치 0건.

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- SearchPage의 첫 요청이 렌더에서 시작되므로 fetch 응답을 렌더 전에 등록한다.
- 페이지 경계 테스트가 같은 트랜잭션에서 JDBC로 행을 추가한 다음 다시 조회할 때 MyBatis 세션 캐시를 비운다.
- 두 수정 뒤에도 신규 백엔드 5건과 프런트엔드 10건이 미구현 동작에서 실패한다.

## Green 기록

- 신규 검색 시나리오 15건 통과. 같은 영역의 Oracle·백엔드 테스트 272건과 프런트엔드 테스트 432건 통과.
- 설정에 커버리지 명령이 없어 커버리지는 측정하지 않았다. 767px·768px 브라우저 확인은 AC 검증에서 수행한다.
