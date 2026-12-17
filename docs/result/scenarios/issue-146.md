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

### 리뷰 후 추가

- [x] [예외] `SearchPage` — should show connection feedback when the online manager is set offline before the first channel search
- [x] [예외] `searchChannels` — should reject a one-character query padded with a nonbreaking space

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-17). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 비로그인 상태에서 입력 중 요청 없이 Enter 또는 버튼으로 첫 채널 묶음 조회

✅ 충족

- **테스트** `Header.test.tsx:22–36,109–125`는 회원 조회를 401로 두고, 두 제출 경로에서 입력 직후 주소와 채널 요청이 그대로인지 확인한다. 제출 후 `/search?q=rank`와 `offset=0`의 검색 요청을 단언한다. 단위 테스트의 Enter 대용 `submit` 이벤트는 배포용 빌드의 Chromium에서 실제 Enter 입력으로 보완했다.
- **구현** `frontend/src/components/Header.tsx:65–75,97–114`가 네이티브 폼 제출에서 공백을 제거하고 이동한다. `frontend/src/router.tsx:39`가 결과 화면을 연결하고 `frontend/src/pages/SearchPage.tsx:8–19`가 첫 요청을 시작한다. `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:61`이 검색 GET을 공개하며, `ChannelSearchControllerTest.java:45–58`이 인증 정보 없이 200을 확인한다.

### AC 2 — 768px 미만에서 아이콘으로 입력창을 열고 같은 결과로 이동

✅ 충족 (테스트와 수동 확인)

- **테스트** `Header.test.tsx:39–50`이 아이콘 초기 상태, 클릭 후 입력 포커스, 버튼 제출 후 결과 주소와 요청을 단언한다.
- **구현** `Header.tsx:61–63,119–130`이 열림 상태와 포커스를 연결한다. `frontend/src/components/Header.module.css:29–45,200–217`이 기본 숨김, 열렸을 때 표시, 768px 이상에서 폼 상시 표시와 아이콘 숨김을 적용한다.
- **브라우저 확인** 배포용 프런트 빌드를 루프백 포트에서 제공하고 회원 조회는 401, 검색은 오프라인 `MyRank`를 돌려주는 모의 API에 연결했다. Chromium 767px에서 초기 폼이 숨고 아이콘을 누르면 입력란이 보이며 포커스를 받았다. 768px과 769px에서는 처음부터 입력란이 보이고 아이콘은 숨었다. 세 너비 모두 `  rank  ` 입력 중 채널 검색 요청은 0건이었다. 767px 및 769px에서 버튼, 768px에서 Enter 제출 후 `/search?q=rank`로 이동해 `/api/search/channels?q=rank&offset=0`을 한 번 호출하고 `MyRank`를 표시했다.

### AC 3 — 빈 값·1자·31자 제출 제한과 공개 API 입력 경계

✅ 충족

- **테스트** `Header.test.tsx:53–61`이 세 입력에서 기존 주소 유지, 2~30자 안내, 검색 요청 없음까지 단언한다. `SearchPage.test.tsx:112–119`가 직접 진입 시 누락·공백·1자·31자에서 동일한 안내와 무요청을 확인한다. `ChannelSearchControllerTest.java:75–80,116–132`가 공백 제거 후 0·1·31자와 q 누락, offset -1에 400 및 `INVALID_INPUT`을, 2·3·29·30자에 200을 확인한다. 기본 offset, 0, 1의 성공 응답은 같은 파일의 45–58행 및 90–113행에서 검증한다.
- **구현** `Header.tsx:65–75`와 `SearchPage.tsx:8–27`이 `frontend/src/api/search.ts:15–18`의 길이 검증을 사용한다. `backend/src/main/java/com/livestream/channel/ChannelSearchController.java:15–18`과 `ChannelSearchService.java:18–26`이 기본 offset 0, 누락 및 길이·offset 오류를 처리한다.

### AC 4 — 이름만 일치하는 오프라인 채널과 팔로워 표시

✅ 충족

- **테스트** `ChannelSearchControllerTest.java:45–58`이 방송 중인 제목 일치 채널과 오프라인 `MyRank`를 실DB에 넣고, 응답 한 건의 ID·이름·팔로워 17명·`live=false`를 확인한다. `SearchPage.test.tsx:70–74`가 이름 링크와 팔로워 수 및 오프라인 문구를 확인한다.
- **구현** `backend/src/main/resources/mapper/channel/ChannelMapper.xml:77–82`가 이름에만 `LOWER` 및 `INSTR` 조건을 적용하고 기존 방송 여부 SQL 조각을 사용한다. `SearchPage.tsx:29–36`이 필드를 표시한다.

### AC 5 — 한글 부분 문자열 및 `%_` 리터럴 검색

✅ 충족

- **테스트** `ChannelSearchControllerTest.java:61–72`의 두 Oracle 조회가 각각 정답 채널 ID 한 건만 반환함을 `contains`로 확인한다. `SearchPage.test.tsx:53–67`은 `나다`와 `%_`의 결과 주소와 실제 검색 요청 URL을 각각 단언한다.
- **구현** `ChannelMapper.xml:80`은 `INSTR`에 바인딩한 쿼리 문자열을 그대로 사용한다. `Header.tsx:75`와 `frontend/src/api/search.ts:21–23`이 각 URL을 인코딩한다.

### AC 6 — 정렬된 20+1건과 더 보기 종료

✅ 충족

- **테스트** `ChannelSearchControllerTest.java:83–113`이 19·20건에서 `hasMore=false`, 21건에서 팔로워 수가 큰 마지막 삽입 행을 맨 앞으로 둔 정확한 ID 순서와 `hasMore=true`를 단언한다. 나머지 동률 행은 ID 오름차순을 검사하고 offset 20의 남은 ID 한 건과 `hasMore=false`를 확인한다. `SearchPage.test.tsx:80–94`가 처음 20개 링크, 21번째의 끝 추가, 요청 offset 0·20, 더 보기 제거를 단언한다.
- **구현** `ChannelMapper.xml:77–82`의 정렬은 팔로워 수 내림차순과 ID 오름차순이다. SQL이 skip 이후 최대 21행을 읽으며 `ChannelSearchService.java:24–26`이 20행으로 자른다. `SearchPage.tsx:14–20,51–56`이 다음 offset 계산, 누적, 버튼 노출을 담당한다.
- **Red 수정 확인** `7471b07`에서 `sqlSession.clearCache()`를 같은 테스트 트랜잭션의 JDBC 행 추가 직후 두 곳에 넣었다. 실제 MockMvc 요청과 DB 정렬·건수·offset 단언은 유지된다. 실행한 Oracle 테스트가 19→20→21건에서 서로 다른 응답을 확인했다.

### AC 7 — 채널 결과를 눌러 상세 주소로 이동

✅ 충족

- **테스트** `SearchPage.test.tsx:70–77`이 `MyRank` 링크를 클릭하며 상세 라우트 렌더와 `/channels/42` 주소를 모두 확인한다.
- **구현** `SearchPage.tsx:33`이 결과 ID를 링크에 연결하고 `router.tsx:58`이 `/channels/:channelId`를 채널 화면으로 연결한다.

### AC 8 — 새 검색어로 offset을 초기화하고 빈 결과 표시

✅ 충족

- **테스트** `SearchPage.test.tsx:97–109`는 offset 20까지 불러온 뒤 헤더에서 `missing`을 제출한다. 새 요청의 `offset=0`, 빈 결과 문구, 두 페이지의 기존 링크가 각각 사라졌음을 확인한다.
- **구현** `Header.tsx:75` 및 `SearchPage.tsx:8–20,41`이 URL에서 새 검색어를 읽고 새 쿼리 키로 초기 페이지를 조회하며 빈 목록에 안내를 표시한다.

### AC 9 — 첫 조회와 더 보기 오류에서 같은 검색어·offset으로 재시도

✅ 충족

- **테스트** `SearchPage.test.tsx:121–150`이 첫 요청 실패 후 offset 0으로, 더 보기 실패 후 기존 20건을 유지한 채 offset 20으로 같은 `rank`를 다시 조회함을 단언한다. 두 경우 모두 재시도 응답을 화면에서 확인한다.
- **구현** `SearchPage.tsx:12–20,29–50`이 누적 페이지를 유지하고 실패 유형에 따라 `refetch()` 또는 `fetchNextPage()`를 선택한다.

### 요약

AC 9개 중 — ✅ 9 / ⚠️ 0 / ❌ 0

### 추가 시나리오 제안

없음.

### 가짜 테스트 목록 및 Red 수정 확인

해당 없음. `06336e7`은 `SearchPage.test.tsx:25–44`에서 모의 응답을 렌더 전에 등록하도록 순서를 바꿨다. 화면·링크·요청 URL·재시도 단언을 유지한다. 모의 응답은 화면을 구동하며 Oracle 통합 테스트가 실제 데이터 검색을 별도로 확인한다. `7471b07`의 캐시 갱신도 19·20·21건 검증의 입력 준비에만 해당한다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 판정과 기록 절차 확인.
2. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-146.md`; `rg -n 'GitHub 이슈의 AC와 대조한다|②' C:/tdd-harness/skills/test-scenarios/SKILL.md`; `git status --short --branch`; `git log -4 --oneline`; `git diff --name-only main...823d9b0`; `Get-Content -Encoding UTF8 .claude/harness.json`; `rg -n '^## |검색' docs/result/prd/viewer.md` → AC 대조와 Red 기록, 변경 파일, 실행 설정, V3 결정 확인. 검증 시작 시 브랜치 `feat/viewer/issue-146`, HEAD `823d9b0`, 작업 트리 깨끗함.
3. `Get-Content -Encoding UTF8`로 `Header.test.tsx`, `SearchPage.test.tsx`, `ChannelSearchControllerTest.java`, `SearchPage.tsx`, `Header.tsx`, 검색 서비스·컨트롤러, `frontend/vite.config.ts` 및 `test-scenarios/SKILL.md` ② 문단 확인. `rg -n`으로 라우터·CSS·SQL·권한·API의 대응 위치 확인. `git show --stat 7471b07`; `Test-Path` 및 `Get-Command node,npm.cmd` → Red 캐시 수정과 로컬 실행 도구 확인. `docker info --format '{{.ServerVersion}}'` → 샌드박스에서 엔진 접근 거부 확인.
4. `node -v`; `rg --files frontend -g '*playwright*' -g '*puppeteer*'`; `rg -n 'frontend|Oracle|TEST_ORACLE' docs/dev-setup.md`; `git log --oneline main..823d9b0`; `rg -n`으로 헤더 폼·쿼리 동작·테스트 컨테이너·라우터·API 함수 추적 → Node 22.17, Chrome 설치, JDK 21 경로와 Green·Red 커밋 및 확인 위치 식별.
5. 프런트엔드 `npm.cmd test -- --run src/components/Header.test.tsx src/pages/SearchPage.test.tsx` → 2파일 14건 통과. 백엔드 `$env:JAVA_HOME = "$HOME/.jdks/liberica-21.0.7"; .\gradlew.bat test --tests '*ChannelSearchControllerTest*' --console=plain` → Docker 접근을 허용한 실행에서 `BUILD SUCCESSFUL`. Gradle 결과 XML에서 통합 테스트 5건, 실패·오류 0건 확인.
6. 프런트엔드 `node --input-type=module -`로 Vite 개발 미들웨어·모의 API·헤드리스 Chromium 실행 → 767px 제출에서 동일한 첫 검색 URL이 두 번 기록되어 한 건 단언에서 종료 1. `Get-Content -Encoding UTF8`로 `frontend/src/main.tsx`의 개발 `StrictMode`와 `frontend/src/api/client.ts`의 fetch 경로 확인. 이번 확인은 개발 모드 재호출과 배포 동작을 구분하기 위해 이어서 배포용 빌드로 수행했다.
7. `git show 7471b07 -- backend/src/test/java/com/livestream/channel/ChannelSearchControllerTest.java`; `git log -p main..823d9b0 -- frontend/src/pages/SearchPage.test.tsx`; `rg -n '<testsuite|<testcase' backend/build/test-results/test -g '*ChannelSearchControllerTest*.xml'` → 두 Red 수정의 변경 내용, Oracle 통합 테스트 5건 통과 확인.
8. 프런트엔드 `node --input-type=module -`에서 Vite `build({ build: { write: false } })`, 루프백 모의 API 및 헤드리스 Chromium 실행 → 767·768·769px 모두 입력 중 검색 0건, 제출 후 첫 offset 0 검색 1건, 결과 주소와 채널 표시 확인. 종료 0.
9. `Get-Content -Encoding UTF8`로 CSS와 매퍼 SQL의 근거 줄 확인. `git show 06336e7 -- frontend/src/pages/SearchPage.test.tsx`; `git status --short --branch`; `rg -n '^## (AC 검증|Red 기록|Green 기록)|^### Red에서 고친 테스트' docs/result/scenarios/issue-146.md` → Red 단언 유지, 기존 AC 검증 절 없음 확인.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-17). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 저장 구조 변경 없음 — `git diff --name-status main...HEAD`
- ✅ 공개 GET /api/search/channels 및 응답 — `backend/src/main/java/com/livestream/channel/ChannelSearchController.java`, `ChannelSearchPage.java`, `ChannelSearchItem.java`, `ChannelSearchService.java`
- ✅ 공개 검색 GET 권한 추가 — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`
- ✅ 이름 검색 매퍼 추가 — `backend/src/main/java/com/livestream/channel/ChannelMapper.java`, `backend/src/main/resources/mapper/channel/ChannelMapper.xml`
- ✅ 익명 매퍼에 실제 매퍼 위임 추가 및 기존 기대값 유지 — `backend/src/test/java/com/livestream/channel/StreamerApplicationReviewIntegrationTest.java`
- ✅ 헤더 검색 입력·모바일 검색 버튼 — `frontend/src/components/Header.tsx`, `frontend/src/components/Header.module.css`
- ✅ 헤더 검색 시나리오 추가 및 기존 기대값 유지 — `frontend/src/components/Header.test.tsx`
- ✅ 검색 결과 경로·화면·조회 추가 — `frontend/src/router.tsx`, `frontend/src/pages/SearchPage.tsx`, `frontend/src/pages/SearchPage.module.css`, `frontend/src/api/search.ts`

### 🔴 1 — 연결이 끊긴 상태에서 첫 검색이 멈춰도 안내가 없다

- 위치: `frontend/src/pages/SearchPage.tsx:12`, `frontend/src/pages/SearchPage.tsx:40`
- 상황: 헤더를 연 뒤 기기가 인터넷 연결을 잃고, 사용자가 `rank`를 검색한다. 결과 화면에는 제목만 남고 로딩·연결 상태·재시도 안내가 모두 빠진다.
- 근거: 새 검색은 기본 `online` 모드의 React Query를 사용한다. 온라인 관리자가 오프라인 상태이면 첫 조회가 `pending`과 `paused`가 된다. 이때 화면이 검사하는 `isFetching`, `isError`, `isSuccess`가 모두 거짓이어서 표시할 상태가 없다.
- 제안 시나리오: - [ ] [예외] `SearchPage` — should show connection feedback when the online manager is set offline before the first channel search

### 🔴 2 — 줄바꿈 없는 공백이 붙은 검색어의 길이를 API가 잘못 센다

- 위치: `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:19`, `frontend/src/pages/SearchPage.tsx:9`, `frontend/src/components/Header.tsx:67`
- 상황: 공개 API 클라이언트에서 복사한 `나` 뒤에 U+00A0 공백 한 칸이 붙은 검색어를 보낸다. 앞뒤 공백을 빼면 1자이므로 400 `INVALID_INPUT`을 받아야 하지만, 서비스는 두 글자를 모두 DB로 보내고 조회 성공 시 200을 돌려준다.
- 근거: 브라우저의 `trim()`은 U+00A0을 지운다. 서비스의 `strip()`은 이 문자를 남겨 길이 검사를 통과시킨다. V3의 앞뒤 공백 제거를 두 경로에서 다르게 적용한다.
- 제안 시나리오: - [ ] [예외] `searchChannels` — should reject a one-character query padded with a nonbreaking space

### 🟡 1 — 모바일 검색 버튼의 키보드 포커스 스타일이 빠졌다

- 위치 `frontend/src/components/Header.tsx:120`, `frontend/src/components/Header.module.css:106` / `docs/design.md` 4절은 버튼의 키보드 포커스에 마우스를 올렸을 때와 같은 배경을 적용한다. 모바일 검색 버튼에 해당 `:focus-visible` 스타일을 적용한다.

### ⚪ 1 — 보조 평면 문자 한 글자가 검색어 길이 2로 계산된다

- `frontend/src/api/search.ts:17`과 `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:20`에서 `😀` 한 글자는 UTF-16 코드 단위 두 개로 계산되어 유효하다. 2~30자의 계산 단위가 문서에 정의되어 있지 않고 양쪽 구현은 같은 값을 계산한다.

**요약** — `🔴 2 / 🟡 1 / ⚪ 1 · 범위 ❌ 0`

**판단하지 않은 것**

- AC 충족과 회귀 테스트 실행은 별도 AC 검증이 맡는다.
- nginx와 기존 채널 상세 경로는 변경 범위 대조에 필요한 참조만 확인했다. 기존 경로의 동작과 보안 점검은 이 리뷰 범위에서 제외했다.
- 검색 결과 순서가 페이지 사이 팔로워 수 변경으로 달라지는 동작은 PRD V4에 명시되어 있다.
- `docs/result/issues.md`는 허용 파일 명시를 보완한 절차 기록이다. 새 테스트의 단언은 AC 검증 범위다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 리뷰 절차와 기록 형식 확인.
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json` → 운영 코드·테스트 범위와 컨벤션 경로 확인.
3. `git status --short --branch`, `git log -1 --oneline`, `git diff main...HEAD --stat` → `feat/viewer/issue-146`의 `823d9b0` 및 변경 파일 19개 확인.
4. `rg -n '^## ' docs/result/scenarios/issue-146.md docs/conventions.md docs/result/prd/viewer.md`와 `Get-Content -Encoding UTF8`에 `Select-Object`를 사용한 관련 절 읽기 → 시그니처, 위험, 계층 규칙과 V3·V4를 확인. PRD에서 `rg -n 'ADR|검색'`으로 결정 위치를 확인.
5. `git diff main...HEAD -- backend/src/main` 및 프런트 검색 운영 파일 6개 대상 `git diff main...HEAD -- …` → 공개 경로, SQL, 검증, 헤더, 조회 상태와 스타일 확인. `git diff --diff-filter=M main...HEAD -- backend/src/test frontend/src/components/Header.test.tsx` → 기존 기대값 유지 확인.
6. `rg -n`으로 `docs/result/spec-fixed.md`와 `docs/design.md`에서 검색·화면 규칙 위치 확인. `Get-Content -Encoding UTF8`로 `docs/design.md` 2~5절, `frontend/src/api/client.ts`, `frontend/src/components/Header.module.css`를 읽어 레이아웃, 전송과 포커스 처리 확인. `git diff --name-status main...HEAD` 및 `git diff main...HEAD -- docs/result/issues.md` → 마이그레이션 변경 없음과 허용 파일 목록 갱신 확인.
7. `rg -n`으로 운영 경로의 `QueryClient`, 정규화, 검색 상태 분기, 기존 매퍼·오류 변환, nginx 경로, CSS 변수와 포커스 선택자를 추적. `Get-Content -Encoding UTF8 frontend/package.json | Select-String 'tanstack'` 및 `rg -n`으로 설치된 `query-core/src/{query,retryer,queryObserver,onlineManager}.ts`의 초기 상태와 오프라인 분기 확인.
8. `git diff --check main...HEAD` → 커밋된 변경에 공백 오류 없음. `rg -n '^## ' docs/result/scenarios/issue-146.md`, `Get-Content -Encoding UTF8 docs/result/scenarios/issue-146.md -Tail 26`, `Get-Date -Format yyyy-MM-dd`, `git ls-files --eol -- docs/result/scenarios/issue-146.md` → 기존 AC 검증 기록과 리뷰 절 작성 위치, 날짜와 LF 확인.

### 결함 처리

- 🔴 1 고침. Red에서 오프라인 전환을 먼저 단언한 뒤 연결 안내를 찾지 못했다. 대기 상태에 연결 안내를 표시하고 신규 테스트와 프런트엔드 인접 테스트 422건이 통과했다.
- 🔴 2 고침. Red에서 400 대신 200이 반환됐다. API와 브라우저가 같은 앞뒤 공백을 제거하도록 맞추고 채널 패키지 테스트가 통과했다.

## 리팩터

- `Header.module.css`의 모바일 검색 버튼에 `:focus-visible`을 적용했다. 호버와 같은 배경을 사용하고 포커스 테두리에는 기존 색상 변수를 사용한다.
- 적용 전 채널 패키지와 프런트엔드 인접 테스트 422건이 통과했다. 적용 후 Oracle 검색 API 6건과 Header·SearchPage 15건이 통과했다. 포커스 색상은 브라우저에서 확인하지 않았다.

## 보안 점검

- 🔴 타입 검사에서 검색 테스트 3곳의 지원하지 않는 `ByRoleOptions.exact` 옵션을 발견했다. 문자열 역할 이름 검색의 기본 동작을 사용해 같은 `검색` 버튼 단언을 유지했다. 수정 후 백엔드 컴파일, 프런트엔드 타입 검사와 Header·SearchPage 15건이 통과했다.
- ⚪ `npm audit`은 발견 0건, Trivy 0.70.0은 기존 예외 적용 후 발견 0건이었다. 백엔드 예외 대장에는 재검토일이 2027-03-10인 6건이 있다. Spring 뷰·SSE·HTML 오류 렌더링과 Log4j JSON 직렬화 경로의 예외 4건 및 테스트 전용 의존성 예외 2건이 해당한다.
- 공개 권한은 `GET /api/search/channels` 한 경로에 한정된다. 서비스는 q 길이와 offset을 검사하고 MyBatis는 두 입력을 바인딩한다. 응답에는 채널 ID, 이름, 팔로워 수, 방송 상태, 다음 페이지 여부가 들어간다. 새 쿠키·자격 증명 저장·로그 경로가 없다.
- 운영 소스와 측정 코드에서 비밀값 패턴과 알려진 접두사 일치 0건. 브랜치와 워킹트리에서 커밋 대상으로 추가·변경된 `.env` 파일 0건.
- 전체 검증에서 백엔드 1,145건과 프런트엔드 437건이 통과했다. 프런트엔드 린트는 검색 범위 밖의 React 효과 경고 3건을 냈고, Vite는 번들 크기 경고를 냈다. 측정 코드 린트 위반은 0건이다.

전체 검증: {verify} 통과, 코드 지문 3bb92d8222e0ccc6b2c703b0710acb5d8fb61843

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
