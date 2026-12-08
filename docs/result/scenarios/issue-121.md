# 이슈 #121 — 스튜디오에서 팔로워 목록을 최근 팔로우 순으로 보고 닉네임으로 찾는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/121
> PRD: `docs/result/prd/viewer.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 기술 결정

viewer PRD의 `follow` 저장 구조와 #38의 오프셋 페이지 방식을 쓴다. 스튜디오의 기존 역할·약관 확인을 거치고, 인증된 회원 ID에서 자기 채널을 찾는다. 현재 닉네임은 `member`에서 읽는다. 날짜는 받은 후원과 같이 DB에 저장된 UTC 시각에 오프셋을 붙여 응답한다.

```java
// com.livestream.follow
record FollowerItem(String nickname, OffsetDateTime followedAt) {}
record FollowersResponse(List<FollowerItem> items, boolean hasMore) {}

class StudioFollowerController {
    // GET /api/studio/followers?offset=0&nickname=
    FollowersResponse followers(LoginMember member, int offset, String nickname, Long expectedMemberId);
}

class FollowService {
    FollowersResponse followers(long memberId, int offset, String nickname);
}

interface FollowMapper {
    List<FollowerItem> findFollowers(long channelId, String nickname, int offset, int limit);
}
```

`offset`의 기본값은 0이다. 음수 오프셋이나 12자를 넘는 검색어에는 400 `INVALID_INPUT`을 반환한다. 검색어가 없거나 빈 문자열이면 전체를 조회한다. 채널이 없는 인증 회원은 기존 스튜디오 조회와 같이 404 `CHANNEL_NOT_FOUND`를 받는다. 비로그인은 401, 일반 회원 또는 약관 미동의 스트리머는 기존 스튜디오 규칙에 따라 403이다.

스튜디오 화면은 목록을 캐시할 회원 ID를 `X-Studio-Member-Id`로 보낸다. 헤더가 있고 세션 회원과 다르면 채널 조회 전에 403 `FORBIDDEN`을 반환한다. 목록의 주체는 인증 정보에서 고르며, 헤더를 생략한 요청도 기존 호출 형식으로 처리한다.

```typescript
// frontend/src/api/follows.ts
interface FollowerItem { nickname: string; followedAt: string }
interface FollowersResponse { items: FollowerItem[]; hasMore: boolean }
function fetchFollowers(offset: number, nickname: string, signal?: AbortSignal, expectedMemberId?: number): Promise<FollowersResponse>

// frontend/src/pages/StudioFollowersPage.tsx
function StudioFollowersPage(): React.JSX.Element | null
```

기존 스튜디오 표와 버튼 스타일을 쓴다. 날짜와 기간은 브라우저의 달력 날짜를 기준으로 계산한다. 등록일을 포함해 날을 세고, 날짜 형식은 `YYYY.MM.DD`다.

## 범위 확인

- V19는 `follow(channel_id, created_at, member_id)` 색인을 만든 뒤 이전 `channel_id` 단일 색인을 제거한다. 새 SELECT와 기존 테이블·열, API와 응답 타입, 팔로워 화면과 조회 클라이언트가 이 이슈 범위다. 기존 공통 표를 그대로 쓰고, 읽기 전용 행에는 화면에서의 순서를 행 키로 쓴다.
- 팔로우 등록·취소, 팔로워 수 갱신, 채널 조회, Redis, nginx, 권한 설정을 수정 범위에서 제외한다.
- 승인된 기존 테스트 예외 한 건은 `StudioFollowersPage.test.tsx`의 `should not say it is quiet when there are followers`다. 준비 중 문구의 존재 단언을 데이터 행의 닉네임·날짜·기간 단언으로 바꾸고, 빈 목록 문구의 부재 단언을 보존한다. 다른 기존 테스트의 기대값은 그대로 둔다.

## 테스트 시나리오

### 백엔드

- [x] [정상] `followers` — should return the default page in newest follow order with offset timestamps
- [x] [경계] `followers` — should sort equal follow times by descending member id
- [x] [경계] `followers` — should return twenty followers and indicate a next page for twenty-one followers
- [x] [경계] `followers` — should return the last follower without repeating the first page
- [x] [경계] `followers` — should return twenty followers and no next page for exactly twenty followers
- [x] [경계] `followers` — should return nineteen followers and no next page for nineteen followers
- [x] [예외] `followers` — should reject a negative offset as invalid input
- [x] [경계] `followers` — should return an empty page at the largest valid offset
- [x] [정상] `followers` — should find Korean nickname substrings and retain newest follow order
- [x] [정상] `followers` — should match nickname substrings regardless of case
- [x] [정상] `followers` — should filter before paginating and calculate whether more matches exist
- [x] [경계] `followers` — should accept an eleven-character nickname query
- [x] [경계] `followers` — should accept a twelve-character nickname query
- [x] [예외] `followers` — should reject a thirteen-character nickname query as invalid input
- [x] [경계] `followers` — should return all followers when the nickname query is empty
- [x] [경계] `followers` — should return an empty page when the channel has no followers
- [x] [정상] `followers` — should return the current nickname when a follower changes it
- [x] [정상] `followers` — should expose only nickname and follow time for each follower
- [x] [예외] `followers` — should return unauthorized when no member is logged in
- [x] [예외] `followers` — should return forbidden for a regular member
- [x] [예외] `followers` — should require studio terms agreement for a streamer
- [x] [정상] `followers` — should exclude followers belonging to another channel
- [x] [예외] `followers` — should return channel not found when the streamer has no channel

### 프런트엔드

- [x] [정상] `StudioFollowersPage` — should show follower names dates and durations without an action column
- [x] [경계] `StudioFollowersPage` — should show one day for a follow earlier today
- [x] [정상] `StudioFollowersPage` — should append the next page using the displayed follower count as offset
- [x] [정상] `StudioFollowersPage` — should submit a trimmed nickname and start again at offset zero
- [x] [정상] `StudioFollowersPage` — should restart from offset zero on repeated search submissions
- [x] [정상] `StudioFollowersPage` — should keep editing a nickname local until the form is submitted
- [x] [경계] `StudioFollowersPage` — should show the search empty state when no nickname matches
- [x] [예외] `StudioFollowersPage` — should not show cached followers from a previous studio account
- [x] [정상] `fetchFollowers` — should encode the search parameters on the studio followers path

### 리뷰 후 추가

- [x] [예외] `StudioFollowersPage` — should keep the new account's followers out of the previous account's cache when a focus-triggered follower request finishes before the refreshed session identity
- [x] [예외] `followers` — should reject a mismatching expected member before lookup and accept a matching expected member

## 기존 구현으로 이미 동작하는 시나리오

- [예외] `followers` — should return unauthorized when no member is logged in
- [예외] `followers` — should return forbidden for a regular member

`backend/src/main/java/com/livestream/common/security/SecurityConfig.java:43`의 인증 실패·인가 실패 응답과 `:63`의 `/api/studio/**` 역할 규칙은 목록의 구현 전에 요청을 거부한다.

## AC 대조표

| AC | 확인 방법 | 시나리오 또는 근거 |
| --- | --- | --- |
| 1. 기본 조회의 최근 순과 닉네임·시간대 포함 등록일 | 테스트 | default page in newest follow order with offset timestamps |
| 2. 같은 시각에는 회원 ID 역순 | 테스트 | equal follow times by descending member id |
| 3. 21명 첫 페이지는 20명과 `hasMore: true` | 테스트 | twenty-one followers |
| 4. 21명 두 번째 페이지는 겹치지 않는 한 명과 `hasMore: false` | 테스트 | last follower without repeating the first page |
| 5. 20명이면 `hasMore: false` | 테스트 | exactly twenty followers. 판정 경계 바로 아래는 nineteen followers |
| 6. `offset=-1`은 400 `INVALID_INPUT` | 테스트 | negative offset. 0은 첫 페이지, 허용 범위 끝은 largest valid offset |
| 7. `랭` 부분 일치 | 테스트 | Korean nickname substrings and retain newest follow order |
| 8. `rank`의 대소문자 무시 | 테스트 | nickname substrings regardless of case |
| 9. 검색어 12자는 200 | 테스트 | twelve-character nickname query. 경계 직전은 eleven-character nickname query |
| 10. 검색어 13자는 400 `INVALID_INPUT` | 테스트 | thirteen-character nickname query |
| 11. 빈 검색어는 전체 목록 | 테스트 | nickname query is empty. 파라미터 생략은 default page |
| 12. 팔로워 0명이면 빈 배열과 `hasMore: false` | 테스트 | channel has no followers |
| 13. 변경한 닉네임 표시 | 테스트 | current nickname when a follower changes it |
| 14. 응답 항목은 닉네임과 날짜만 포함 | 테스트 | expose only nickname and follow time |
| 15. 비로그인 401 | 테스트 | unauthorized when no member is logged in |
| 16. 일반 회원 403 | 테스트 | forbidden for a regular member |
| 17. 다른 채널 팔로워 제외 | 테스트 | exclude followers belonging to another channel |
| 18. 데이터가 있는 Oracle에서 V19 기동, 팔로우·취소·팔로워 수 유지 | 수동 확인 | `## V19 검증`에 Compose와 같은 이미지의 격리 Oracle에서 V18→V19 앱 기동, 기존 데이터와 팔로워 수 및 팔로우·취소 확인 기록 |
| 19. 표의 닉네임·등록일·기간 및 액션 칸 제외 | 테스트 | show follower names dates and durations without an action column |
| 20. 오늘 팔로우한 경우 `1일` | 테스트 | one day for a follow earlier today. 직전 달력 날짜의 `2일`은 표 테스트에서 확인 |
| 21. 더 보기는 받은 개수를 오프셋으로 보내서 행을 붙임 | 테스트 | append the next page using the displayed follower count as offset |
| 22. 공백 제거와 검색 첫 페이지 | 테스트 | trimmed nickname and start again at offset zero. 반복 검색도 offset zero on repeated search submissions로 검증 |
| 23. 입력 중에는 조회하지 않음 | 테스트 | editing a nickname local until the form is submitted |
| 24. 검색 결과가 없는 메시지 | 테스트 | search empty state when no nickname matches |
| 25. 팔로워가 0명인 메시지 | 테스트 | 기존 `should say it is quiet when there are no followers`의 단언을 그대로 검증 |

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 약관 미동의 스트리머가 목록 조회 | 시나리오 | require studio terms agreement for a streamer |
| 채널이 없는 스트리머가 다른 채널로 조회 | 시나리오 | channel not found when the streamer has no channel |
| 검색어가 URL을 잘못 구성하거나 필터가 페이지 뒤에서 적용됨 | 시나리오 | encode the search parameters on the studio followers path, filter before paginating |
| 같은 검색어를 다시 제출했을 때 이전 페이지가 붙어 있음 | 시나리오 | restart from offset zero on repeated search submissions |
| 시간대 변환 때문에 자정 전후의 기간이 날짜 차이와 달라짐 | 시나리오 | 같은 날과 전날의 기간을 브라우저 로컬 날짜 기준으로 비교 |
| 같은 브라우저에서 계정이 바뀌었을 때 이전 회원의 비공개 목록이 노출됨 | 시나리오 | not show cached followers from a previous studio account |

## Red 기록

- 백엔드 `gradlew test --tests 'StudioFollowerControllerTest*'` 종료 1. 23개 실행, 21개는 새 엔드포인트의 `not implemented`에서 실패했다.
- 프런트 `npm test -- src/pages/StudioFollowersPage.test.tsx` 종료 1. 11개 실행, 9개는 아직 없는 화면 동작 또는 조회 함수 stub에서 실패했다. 수정하지 않은 기존 팔로워 수·빈 목록 테스트 두 개는 통과했다.
- `check-scenarios.mjs 121 main`에서 시나리오 32개와 diff의 테스트 이름 32개를 대조했고 불일치가 없었다. 기존 테스트의 승인된 이름·단언 교체 한 건을 포함한다.

### 기존 구현으로 통과

- `should return unauthorized when no member is logged in`, `should return forbidden for a regular member` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:43`, `:63`.

### 선언했지만 실패 (일반 Red로 처리)

없음.

### Red에서 고친 테스트

- `should require studio terms agreement for a streamer` — 기존 약관 인터셉터만으로 403 조건이 통과했다. 같은 회원이 동의한 뒤 200을 받는 조건을 추가했다. 같은 테스트 트랜잭션에서 JdbcTemplate로 동의 행을 직접 넣으면 MyBatis 세션에 이전 조회가 남아, 실제 `StudioTermsService.agree`를 사용했다. 수정 후 미동의 요청은 403이고 동의한 요청은 엔드포인트 stub에 도달해 실패했다.

## Green 기록

- Oracle·Redis Testcontainers를 사용한 API 테스트 23개와 Vitest 화면·클라이언트 테스트 11개가 통과했다. `check-scenarios.mjs`에서 시나리오 32개와 변경된 테스트 이름 32개가 일치했다.
- 첫 API 실행에서 응답 배열의 데이터와 순서는 기대값과 일치했으나, MockMvc가 배열을 `List.of` 또는 `subList`의 구체 타입으로 변환하면서 10건에서 `null`을 보고했다. 신규 테스트에서 배열 자체를 Hamcrest `contains`로 비교하도록 바꿨다. 개수·값·순서 기대값을 유지했고 기존 테스트는 이 수정의 영향을 받지 않았다.
- 일수 계산에서 당일 포함 `+ 1`을 잠시 빼니 기간 테스트 두 개가 실패했다. 원복 후 화면·클라이언트 테스트 11개가 다시 통과했다.
- 숫자 커버리지는 하네스에 명령이 설정되어 있지 않아 실행하지 않았다.

## V19 검증

### 데이터가 있는 Oracle에서 앱 기동과 기존 팔로우 동작

Compose와 동일한 Oracle Free 23.26.4·Redis 이미지를 별도로 띄우고 데이터를 넣은 V18 스키마에 Spring Boot 앱을 기동했다. Flyway 11.7.2가 V19 한 건을 적용했고 앱 상태는 `UP`이었다. 팔로우 총 100,000행과 대상 채널의 1,000행을 보존했으며, 이전 색인은 1개에서 0개로, 새 복합 색인은 0개에서 1개로 바뀌었다. Flyway가 Oracle 23.26 지원 미검증 경고를 출력했으며 마이그레이션은 성공했다.

대상 채널을 팔로우하지 않은 회원으로 시도했을 때 실제 HTTP 팔로우와 취소가 각각 204였고, 팔로우 상태 조회는 `false → true → false`, 채널 조회의 `followerCount`는 `1000 → 1001 → 1000`이었다. 공유 개발 DB에 이 마이그레이션을 적용하지 않았다.

### 실행 계획 전후 비교

Oracle Free 23.26.4 격리 스키마에 100개 채널, 회원 100,101명, 팔로우 100,000행을 넣고 `DBMS_STATS`로 통계를 갱신했다. 채널 42의 팔로우 1,000행 중 `rank`가 77개와 일치했다. 오프셋 0, 조회 상한 21로 조회했다. 워밍업 1회 뒤 JDBC에서 결과 21행을 끝까지 읽는 시간을 5회 재고 중위값을 썼다. `GATHER_PLAN_STATISTICS`와 `DBMS_XPLAN.DISPLAY_CURSOR(..., 'ALLSTATS LAST')`로 실제 행 수와 버퍼를 확인했다.

마이그레이션 작성 전에는 V18의 기본 SQL에서 두 쿼리 모두 팔로우·회원 풀 스캔과 `WINDOW SORT PUSHED RANK`를 확인했다. V19에서 복합 색인을 사용하더라도 기본 계획은 해시 조인과 정렬을 유지했다. `FIRST_ROWS(21)` 힌트를 반영한 최종 SQL은 새 격리 스키마에서 V18과 V19 모두 동일하게 실행해 아래 수치를 얻었다.

| 쿼리 | V18 계획 | V19 계획 | 중위 시간 | 총 버퍼 | `FOLLOW` 노드 출력 행 |
| --- | --- | --- | ---: | ---: | ---: |
| 목록 첫 페이지 | 풀 스캔·해시 조인·정렬 | 복합 색인 역순·중첩 루프·정렬 없는 중단 | 9.828 → 2.421ms | 1,320 → 53 | 1,000 → 21 |
| `rank` 검색 첫 페이지 | 풀 스캔·해시 조인·정렬 | 복합 색인 역순·중첩 루프·정렬 없는 중단 | 14.509 → 4.346ms | 1,320 → 599 | 1,000 → 272 |

일반 목록은 복합 색인의 처음 21행에서 멈췄다. 검색은 같은 순서로 후보 272행의 닉네임을 확인해 일치한 21번째에서 멈췄다.

<details>
<summary>V18 목록 · DBMS_XPLAN 및 실측 표본</summary>

```text
MIGRATION_PROOF version=18 follows=100000 channel42=1000 old_index=1 new_index=0
ISSUE121_LIST count=21 median_ms=9.828 samples_ms=[8.7668, 9.1158, 9.8281, 9.8423, 13.6106]
SQL_ID  9t4s4yvnxs9c6, child number 0
-------------------------------------
SELECT /*+ GATHER_PLAN_STATISTICS FIRST_ROWS(21) */ /* ISSUE121_LIST */
m.nickname, FROM_TZ(f.created_at, '+00:00') AS followed_at FROM follow
f JOIN member m ON m.id = f.member_id WHERE f.channel_id = :1 ORDER BY
f.created_at DESC, f.member_id DESC OFFSET :2 ROWS FETCH NEXT :3 ROWS
ONLY

Plan hash value: 4183485655

------------------------------------------------------------------------------------------------------------------------
| Id  | Operation                | Name   | Starts | E-Rows | A-Rows |   A-Time   | Buffers |  OMem |  1Mem | Used-Mem |
------------------------------------------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT         |        |      1 |        |     21 |00:00:00.01 |    1320 |       |       |          |
|*  1 |  VIEW                    |        |      1 |   1000 |     21 |00:00:00.01 |    1320 |       |       |          |
|*  2 |   WINDOW SORT PUSHED RANK|        |      1 |   1000 |     21 |00:00:00.01 |    1320 |  6144 |  6144 | 6144  (0)|
|*  3 |    FILTER                |        |      1 |        |   1000 |00:00:00.01 |    1320 |       |       |          |
|*  4 |     HASH JOIN            |        |      1 |   1000 |   1000 |00:00:00.01 |    1320 |  1538K|  1538K| 1672K (0)|
|*  5 |      TABLE ACCESS FULL   | FOLLOW |      1 |   1000 |   1000 |00:00:00.01 |     316 |       |       |          |
|   6 |      TABLE ACCESS FULL   | MEMBER |      1 |    100K|    100K|00:00:00.01 |    1004 |       |       |          |
------------------------------------------------------------------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------

   1 - filter(("from$_subquery$_004"."rowlimit_$$_rownumber"<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3 AND
              "from$_subquery$_004"."rowlimit_$$_rownumber">:2))
   2 - filter(ROW_NUMBER() OVER ( ORDER BY "F"."CREATED_AT" DESC ,"F"."MEMBER_ID" DESC
              )<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3)
   3 - filter(:2<GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3)
   4 - access("M"."ID"="F"."MEMBER_ID")
   5 - filter("F"."CHANNEL_ID"=:1)
```

</details>

<details>
<summary>V18 닉네임 검색 · DBMS_XPLAN 및 실측 표본</summary>

```text
MIGRATION_PROOF version=18 follows=100000 channel42=1000 old_index=1 new_index=0
ISSUE121_NICKNAME count=21 median_ms=14.509 samples_ms=[12.3861, 14.4927, 14.5091, 14.5878, 15.1999]
SQL_ID  589qq7jwjgmyy, child number 0
-------------------------------------
SELECT /*+ GATHER_PLAN_STATISTICS FIRST_ROWS(21) */ /*
ISSUE121_NICKNAME */ m.nickname, FROM_TZ(f.created_at, '+00:00') AS
followed_at FROM follow f JOIN member m ON m.id = f.member_id WHERE
f.channel_id = :1 AND INSTR(LOWER(m.nickname), LOWER(:2 )) > 0 ORDER BY
f.created_at DESC, f.member_id DESC OFFSET :3 ROWS FETCH NEXT :4 ROWS
ONLY

Plan hash value: 4183485655

------------------------------------------------------------------------------------------------------------------------
| Id  | Operation                | Name   | Starts | E-Rows | A-Rows |   A-Time   | Buffers |  OMem |  1Mem | Used-Mem |
------------------------------------------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT         |        |      1 |        |     21 |00:00:00.01 |    1320 |       |       |          |
|*  1 |  VIEW                    |        |      1 |   1000 |     21 |00:00:00.01 |    1320 |       |       |          |
|*  2 |   WINDOW SORT PUSHED RANK|        |      1 |   1000 |     21 |00:00:00.01 |    1320 |  4096 |  4096 | 4096  (0)|
|*  3 |    FILTER                |        |      1 |        |     77 |00:00:00.01 |    1320 |       |       |          |
|*  4 |     HASH JOIN            |        |      1 |   1000 |     77 |00:00:00.01 |    1320 |  1538K|  1538K| 1732K (0)|
|*  5 |      TABLE ACCESS FULL   | FOLLOW |      1 |   1000 |   1000 |00:00:00.01 |     316 |       |       |          |
|*  6 |      TABLE ACCESS FULL   | MEMBER |      1 |   5005 |   7799 |00:00:00.01 |    1004 |       |       |          |
------------------------------------------------------------------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------

   1 - filter(("from$_subquery$_004"."rowlimit_$$_rownumber"<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4 AND
              "from$_subquery$_004"."rowlimit_$$_rownumber">:3))
   2 - filter(ROW_NUMBER() OVER ( ORDER BY "F"."CREATED_AT" DESC ,"F"."MEMBER_ID" DESC
              )<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4)
   3 - filter(:3<GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4)
   4 - access("M"."ID"="F"."MEMBER_ID")
   5 - filter("F"."CHANNEL_ID"=:1)
   6 - filter(INSTR(LOWER("M"."NICKNAME"),LOWER(:2))>0)
```

</details>

<details>
<summary>V19 목록 · DBMS_XPLAN 및 실측 표본</summary>

```text
MIGRATION_PROOF version=19 follows=100000 channel42=1000 old_index=0 new_index=1
ISSUE121_LIST count=21 median_ms=2.421 samples_ms=[2.1899, 2.2765, 2.4207, 2.965, 3.9164]
SQL_ID  9t4s4yvnxs9c6, child number 0
-------------------------------------
SELECT /*+ GATHER_PLAN_STATISTICS FIRST_ROWS(21) */ /* ISSUE121_LIST */
m.nickname, FROM_TZ(f.created_at, '+00:00') AS followed_at FROM follow
f JOIN member m ON m.id = f.member_id WHERE f.channel_id = :1 ORDER BY
f.created_at DESC, f.member_id DESC OFFSET :2 ROWS FETCH NEXT :3 ROWS
ONLY

Plan hash value: 2486928460

-------------------------------------------------------------------------------------------------------------------------
| Id  | Operation                        | Name                       | Starts | E-Rows | A-Rows |   A-Time   | Buffers |
-------------------------------------------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT                 |                            |      1 |        |     21 |00:00:00.01 |      53 |
|*  1 |  VIEW                            |                            |      1 |     21 |     21 |00:00:00.01 |      53 |
|*  2 |   WINDOW NOSORT STOPKEY          |                            |      1 |     21 |     21 |00:00:00.01 |      53 |
|*  3 |    FILTER                        |                            |      1 |        |     21 |00:00:00.01 |      53 |
|   4 |     NESTED LOOPS                 |                            |      1 |     21 |     21 |00:00:00.01 |      53 |
|   5 |      NESTED LOOPS                |                            |      1 |     21 |     21 |00:00:00.01 |      32 |
|*  6 |       INDEX RANGE SCAN DESCENDING| IDX_FOLLOW_CHANNEL_CREATED |      1 |   1000 |     21 |00:00:00.01 |       4 |
|*  7 |       INDEX UNIQUE SCAN          | SYS_C009068                |     21 |      1 |     21 |00:00:00.01 |      28 |
|   8 |      TABLE ACCESS BY INDEX ROWID | MEMBER                     |     21 |      1 |     21 |00:00:00.01 |      21 |
-------------------------------------------------------------------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------

   1 - filter(("from$_subquery$_004"."rowlimit_$$_rownumber"<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3 AND
              "from$_subquery$_004"."rowlimit_$$_rownumber">:2))
   2 - filter(ROW_NUMBER() OVER ( ORDER BY "F"."CREATED_AT" DESC ,"F"."MEMBER_ID" DESC
              )<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3)
   3 - filter(:2<GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:2))),0)+:3)
   6 - access("F"."CHANNEL_ID"=:1)
   7 - access("M"."ID"="F"."MEMBER_ID")
```

</details>

<details>
<summary>V19 닉네임 검색 · DBMS_XPLAN 및 실측 표본</summary>

```text
MIGRATION_PROOF version=19 follows=100000 channel42=1000 old_index=0 new_index=1
ISSUE121_NICKNAME count=21 median_ms=4.346 samples_ms=[4.0265, 4.0428, 4.3464, 4.4397, 7.0132]
SQL_ID  589qq7jwjgmyy, child number 0
-------------------------------------
SELECT /*+ GATHER_PLAN_STATISTICS FIRST_ROWS(21) */ /*
ISSUE121_NICKNAME */ m.nickname, FROM_TZ(f.created_at, '+00:00') AS
followed_at FROM follow f JOIN member m ON m.id = f.member_id WHERE
f.channel_id = :1 AND INSTR(LOWER(m.nickname), LOWER(:2 )) > 0 ORDER BY
f.created_at DESC, f.member_id DESC OFFSET :3 ROWS FETCH NEXT :4 ROWS
ONLY

Plan hash value: 2486928460

-------------------------------------------------------------------------------------------------------------------------
| Id  | Operation                        | Name                       | Starts | E-Rows | A-Rows |   A-Time   | Buffers |
-------------------------------------------------------------------------------------------------------------------------
|   0 | SELECT STATEMENT                 |                            |      1 |        |     21 |00:00:00.01 |     599 |
|*  1 |  VIEW                            |                            |      1 |     21 |     21 |00:00:00.01 |     599 |
|*  2 |   WINDOW NOSORT STOPKEY          |                            |      1 |     21 |     21 |00:00:00.01 |     599 |
|*  3 |    FILTER                        |                            |      1 |        |     21 |00:00:00.01 |     599 |
|   4 |     NESTED LOOPS                 |                            |      1 |     21 |     21 |00:00:00.01 |     599 |
|   5 |      NESTED LOOPS                |                            |      1 |     22 |    272 |00:00:00.01 |     331 |
|*  6 |       INDEX RANGE SCAN DESCENDING| IDX_FOLLOW_CHANNEL_CREATED |      1 |   1000 |    272 |00:00:00.01 |       5 |
|*  7 |       INDEX UNIQUE SCAN          | SYS_C009068                |    272 |      1 |    272 |00:00:00.01 |     326 |
|*  8 |      TABLE ACCESS BY INDEX ROWID | MEMBER                     |    272 |      1 |     21 |00:00:00.01 |     268 |
-------------------------------------------------------------------------------------------------------------------------

Predicate Information (identified by operation id):
---------------------------------------------------

   1 - filter(("from$_subquery$_004"."rowlimit_$$_rownumber"<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4 AND
              "from$_subquery$_004"."rowlimit_$$_rownumber">:3))
   2 - filter(ROW_NUMBER() OVER ( ORDER BY "F"."CREATED_AT" DESC ,"F"."MEMBER_ID" DESC
              )<=GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4)
   3 - filter(:3<GREATEST(FLOOR(TO_NUMBER(TO_CHAR(:3))),0)+:4)
   6 - access("F"."CHANNEL_ID"=:1)
   7 - access("M"."ID"="F"."MEMBER_ID")
   8 - filter(INSTR(LOWER("M"."NICKNAME"),LOWER(:2))>0)
```

</details>

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-09). 구현자는 이견을 `### 구현자 이견`에 기록한다.

### AC 1 — 첫 페이지가 최근 순으로 3명의 닉네임과 등록일을 반환

✅ 충족
- **테스트** `should return the default page in newest follow order with offset timestamps` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:61`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/StudioFollowerController.java:18`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:41`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:48`
- **근거** 오프셋과 닉네임이 없는 실제 HTTP 조회에서 닉네임 세 개의 순서와 각 항목의 정확한 시간대 포함 시각을 검증한다.

### AC 2 — 같은 시각이면 `member_id`가 큰 회원이 먼저

✅ 충족
- **테스트** `should sort equal follow times by descending member id` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:80`)
- **구현·기록** `backend/src/main/resources/mapper/follow/FollowMapper.xml:48`
- **근거** 두 행에 같은 시각을 주고 두 회원 ID의 선후 관계와 반환 닉네임 순서를 확인한다.

### AC 3 — 팔로워 21명과 `offset=0`이면 20명과 `hasMore: true`

✅ 충족
- **테스트** `should return twenty followers and indicate a next page for twenty-one followers` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:94`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:73`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:49`
- **근거** 정확한 첫 20개 닉네임과 `true`를 검증한다. 19명과 20명 반대 경계도 각각 129·118행의 테스트에서 확인한다.

### AC 4 — 팔로워 21명과 `offset=20`이면 겹침 없는 1명과 `hasMore: false`

✅ 충족
- **테스트** `should return the last follower without repeating the first page` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:105`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/StudioFollowerController.java:20`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:49`, `backend/src/main/java/com/livestream/follow/FollowService.java:74`
- **근거** 첫 요청에서 앞 20명을 모두 확인하고, 같은 채널의 두 번째 요청에서 마지막 한 명과 `false`를 확인한다.

### AC 5 — 팔로워 20명과 `offset=0`이면 20명과 `hasMore: false`

✅ 충족
- **테스트** `should return twenty followers and no next page for exactly twenty followers` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:118`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:73`
- **근거** 정확히 20명에서 전체 배열과 `false`를 검증한다. 한 명 적은 경우와 한 명 많은 경우도 각각 검증한다.

### AC 6 — 음수 오프셋에 400 `INVALID_INPUT`

✅ 충족
- **테스트** `should reject a negative offset as invalid input` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:140`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:67`
- **근거** `-1`에서 상태 코드와 응답 오류 코드를 함께 확인한다. `0`을 사용하는 첫 페이지와 `Integer.MAX_VALUE` 조회도 있다.

### AC 7 — `랭`으로 검색하면 두 한국어 닉네임만 반환

✅ 충족
- **테스트** `should find Korean nickname substrings and retain newest follow order` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:156`)
- **구현·기록** `backend/src/main/resources/mapper/follow/FollowMapper.xml:43`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:45`
- **근거** 문자열 중간과 처음에 `랭`을 둔 팔로워를 넣는다. 비일치 항목을 제외하고 두 일치 항목의 최근 순서를 확인한다. 179행에는 검색 후의 페이지 경계 검증도 있다.

### AC 8 — `rank`로 `Rank1`을 검색

✅ 충족
- **테스트** `should match nickname substrings regardless of case` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:168`)
- **구현·기록** `backend/src/main/resources/mapper/follow/FollowMapper.xml:46`
- **근거** 대문자가 있는 닉네임과 비일치 항목을 함께 넣고 소문자로 검색해 정확히 한 일치 항목을 검증한다.

### AC 9 — 12자 검색어에 200

✅ 충족
- **테스트** `should accept a twelve-character nickname query` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:203`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:20`, `backend/src/main/java/com/livestream/follow/FollowService.java:67`
- **근거** 정확히 12자에서 빈 검색 결과의 200을 검증한다. 11자와 13자의 양옆 경계도 검증한다.

### AC 10 — 13자 검색어에 400 `INVALID_INPUT`

✅ 충족
- **테스트** `should reject a thirteen-character nickname query as invalid input` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:209`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:20`, `backend/src/main/java/com/livestream/follow/FollowService.java:67`
- **근거** 13자에서 상태 코드와 오류 코드를 함께 검증한다.

### AC 11 — `nickname=`으로 전체 목록 조회

✅ 충족
- **테스트** `should return all followers when the nickname query is empty` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:216`)
- **구현·기록** `backend/src/main/resources/mapper/follow/FollowMapper.xml:44`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:45`
- **근거** 빈 값을 명시한 요청에서 두 팔로워가 최근 순서로 모두 나오며 `hasMore`가 거짓임을 확인한다.

### AC 12 — 팔로워가 없으면 `items: []`, `hasMore: false`

✅ 충족
- **테스트** `should return an empty page when the channel has no followers` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:228`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowService.java:73`, `backend/src/main/java/com/livestream/follow/FollowService.java:74`
- **근거** 팔로우 행이 없는 채널의 200과 빈 배열·거짓 플래그를 strict JSON 비교로 확인한다.

### AC 13 — 팔로우 후 바뀐 현재 닉네임 반환

✅ 충족
- **테스트** `should return the current nickname when a follower changes it` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:234`)
- **구현·기록** `backend/src/main/resources/mapper/follow/FollowMapper.xml:41`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:43`
- **근거** 팔로우 행을 만든 뒤 회원 닉네임을 변경하고 새 값만 반환되는지 확인한다.

### AC 14 — 항목은 닉네임과 팔로우 등록일만 포함

✅ 충족
- **테스트** `should expose only nickname and follow time for each follower` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:246`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/FollowerItem.java:5`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:41`
- **근거** 실제 JSON 객체의 필드 집합을 두 필드와 정확히 비교해 회원 ID나 이메일이 추가되면 실패한다.

### AC 15 — 비로그인 요청에 401

✅ 충족
- **테스트** `should return unauthorized when no member is logged in` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:256`)
- **구현·기록** `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- **근거** 인증 principal이 없는 실제 경로에서 상태와 `UNAUTHENTICATED`를 모두 확인한다. Red에서 통과한 기존 필터 동작이다.

### AC 16 — 일반 회원에 403

✅ 충족
- **테스트** `should return forbidden for a regular member` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:263`)
- **구현·기록** `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- **근거** 일반 회원 권한을 부여하고 새 경로의 `FORBIDDEN`과 상태를 확인한다. Red를 녹색으로 유지한 기존 필터 동작이며 272행의 약관 테스트는 실제 약관 동의 전 403·동의 후 200을 분리해 검증한다.

### AC 17 — 다른 채널을 팔로우한 회원은 내 목록에서 제외

✅ 충족
- **테스트** `should exclude followers belonging to another channel` (`backend/src/test/java/com/livestream/follow/StudioFollowerControllerTest.java:283`)
- **구현·기록** `backend/src/main/java/com/livestream/follow/StudioFollowerController.java:22`, `backend/src/main/java/com/livestream/follow/FollowService.java:70`, `backend/src/main/resources/mapper/follow/FollowMapper.xml:44`
- **근거** 구분되는 두 채널과 팔로워를 만든 뒤 요청에 다른 채널 ID를 함께 넣는다. 응답에는 인증된 채널의 팔로워만 존재한다.

### AC 18 — 기존 팔로우 데이터가 있는 DB에서 V19 기동 후 팔로우·취소·수가 정상

✅ 충족
- **확인 방법** 수동 확인
- **구현·기록** `backend/src/main/resources/db/migration/V19__index_follow_channel_created.sql:2`, `docs/result/scenarios/issue-121.md:167`
- **근거** Compose와 동일한 Oracle·Redis 이미지의 격리 환경에서 데이터가 있는 V18에 앱을 기동했다. V19 적용과 건강 상태 `UP`, 팔로우 100,000행 보존, 양쪽 상태 변경 204와 팔로워 수 `1000 → 1001 → 1000`이 기록되어 있다. Flyway의 Oracle 23.26 지원 미검증 경고와 성공 결과가 모두 남아 있다.

### AC 19 — 표에 닉네임·팔로우 등록일·기간을 표시하고 액션을 제외

✅ 충족
- **테스트** `should show follower names dates and durations without an action column` (`frontend/src/pages/StudioFollowersPage.test.tsx:80`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:13`, `frontend/src/pages/StudioFollowersPage.tsx:41`, `frontend/src/pages/StudioFollowersPage.tsx:83`
- **근거** 세 열 이름과 내용이 정확히 일치하고 빈 목록 문구가 없는지 확인한다. 승인된 기존 단언 변경 한 건에서 준비 중 문구 기대를 실제 행 검증으로 교체했다.

### AC 20 — 오늘 팔로우했으면 `1일`

✅ 충족
- **테스트** `should show one day for a follow earlier today` (`frontend/src/pages/StudioFollowersPage.test.tsx:90`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:40`, `frontend/src/pages/StudioFollowersPage.tsx:43`, `frontend/src/pages/analyticsRange.ts:17`
- **근거** 브라우저 날짜를 자정 직후로 고정해 당일 등록의 `1일`을 확인한다. 날짜 경계의 직전은 80행에서 전날 23:59를 `2일`로 확인한다.

### AC 21 — 더 보기는 받은 수를 오프셋으로 요청하고 결과를 뒤에 붙임

✅ 충족
- **테스트** `should append the next page using the displayed follower count as offset` (`frontend/src/pages/StudioFollowersPage.test.tsx:97`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:29`, `frontend/src/pages/StudioFollowersPage.tsx:41`, `frontend/src/pages/StudioFollowersPage.tsx:90`
- **근거** 첫 페이지가 1행을 주면 더 보기의 요청이 `offset=1`인지 확인한다. 첫 행과 다음 행의 DOM 순서를 비교하고 마지막 페이지에서 버튼이 사라지는 것을 확인한다.

### AC 22 — ` 랭 `을 검색하면 `nickname=랭`, `offset=0`

✅ 충족
- **테스트** `should submit a trimmed nickname and start again at offset zero` (`frontend/src/pages/StudioFollowersPage.test.tsx:112`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:29`, `frontend/src/pages/StudioFollowersPage.tsx:51`, `frontend/src/api/follows.ts:51`
- **근거** 두 번째 페이지가 붙은 상태에서 검색한다. `0`, `랭`으로 요청하고 새 결과만 표시하는지 확인한다. 187행은 클라이언트가 실제 URL의 경로와 값으로 옮기는 것을 검증한다.

### AC 23 — 닉네임에 입력하는 동안 검색 요청을 보내지 않음

✅ 충족
- **테스트** `should keep editing a nickname local until the form is submitted` (`frontend/src/pages/StudioFollowersPage.test.tsx:144`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:24`, `frontend/src/pages/StudioFollowersPage.tsx:27`, `frontend/src/pages/StudioFollowersPage.tsx:76`
- **근거** 초기 결과가 나온 뒤 입력을 변경하고 호출 수가 1회로 유지되며 초기 행이 계속 표시되는 것을 확인한다.

### AC 24 — 검색 결과가 없으면 지정한 검색 빈 상태

✅ 충족
- **테스트** `should show the search empty state when no nickname matches` (`frontend/src/pages/StudioFollowersPage.test.tsx:157`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:47`, `frontend/src/pages/StudioFollowersPage.tsx:83`
- **근거** 검색 전 행이 보이는 상태에서 검색을 제출한다. `검색 결과가 없습니다.`가 표시되고 채널 빈 목록 문구가 없음을 확인한다.

### AC 25 — 팔로워가 0명일 때 기존 빈 목록 문구

✅ 충족
- **테스트** `should say it is quiet when there are no followers` (`frontend/src/pages/StudioFollowersPage.test.tsx:74`)
- **구현·기록** `frontend/src/pages/StudioFollowersPage.tsx:47`, `frontend/src/pages/StudioFollowersPage.tsx:83`, `frontend/src/pages/StudioAnalytics.tsx:161`
- **근거** 채널 팔로워 수 0 및 빈 목록 응답에서 `아직은 고요합니다..`가 표시됨을 기존 단언으로 검증한다.

### 요약

AC 25개 중 ✅ 25 / ⚠️ 0 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. 위 판정에서는 기존 테스트 변경 한 건의 승인 범위와 Red에서 통과하거나 수정한 보안 시나리오의 단언도 대조했다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md`로 판정 절차를 확인했다.
2. `gh issue view 121 --json body --jq '.body'`로 원격 AC 25개를 확인했다.
3. `Get-Content .claude/harness.json`, `git log -4 --oneline`, `git diff --stat main...HEAD`, `node C:/tdd-harness/scripts/check-scenarios.mjs 121 main...HEAD`로 검증 범위와 시나리오 대조를 확인했다. 시나리오와 변경된 테스트 이름이 각각 32개고 불일치는 0개였다.
4. `rg -n`과 `Get-Content`로 API·화면 테스트의 본문, SQL·서비스·컨트롤러의 동작, 권한·약관 설정과 실제 라우트, V19와 검증 기록을 대조했다. `git diff main...HEAD -- frontend/src/pages/StudioFollowersPage.test.tsx`에서 삭제된 기존 이름과 양의 단언은 승인된 한 건뿐이었다.
5. `Get-Content -LiteralPath`로 Gradle의 `StudioFollowerControllerTest` 결과 XML을 읽었다. 23개 실행, 실패·오류·건너뜀은 각각 0개였다. 프런트 11개는 Green 단계 실행 기록을 확인했다. 이 검증 단계에서 전체 테스트 스위트는 다시 실행하지 않았다.
6. `Get-Content -Tail 10 docs/result/scenarios/issue-121.md`와 `git status --short`로 기존 검증 절이 없는 문서 끝과 변경 상태를 확인했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-09). 구현자의 이견은 아래 `### 구현자 이견`에 기록한다.

### 범위 대조

- ✅ V19 팔로우 색인 교체. 같은 테이블·열에 복합 색인을 먼저 생성한 뒤 기존 색인을 제거한다. — `backend/src/main/resources/db/migration/V19__index_follow_channel_created.sql`
- ✅ 새 `GET /api/studio/followers`와 닉네임·등록일 응답. 컨트롤러가 인증 주체를 전달하고 서비스가 기존 `ChannelMapper.findByMemberId`를 사용한다. — `StudioFollowerController.java`, `FollowService.java`, `FollowerItem.java`, `FollowersResponse.java`
- ✅ 채널별 조회 SQL과 정렬·검색·페이지 처리 추가. 기존 팔로우·취소·팔로워 수 경로의 변경은 없다. — `FollowMapper.java`, `FollowMapper.xml`, `FollowService.java`
- ✅ 스튜디오 페이지·조회 함수 변경. 기존 채널 응답에서 팔로워 수를 읽고 공통 표를 재사용한다. — `frontend/src/pages/StudioFollowersPage.tsx`, `frontend/src/api/follows.ts`
- ✅ 기존 테스트의 승인된 단언 교체 한 건. 준비 중 문구를 실제 닉네임·등록일·기간 행으로 교체했고 비어 있다는 안내의 부재 단언을 보존했다. 기존 팔로워 수와 0명 문구의 기대값을 유지했다. — `frontend/src/pages/StudioFollowersPage.test.tsx:79`

목록에 있으나 바뀌지 않음

- 공통 표 `StudioAnalytics.tsx`, 기존 채널 조회 쿼리, Redis 키, nginx 설정, `SecurityConfig`.

### 🔴 1 — 계정 변경 직후 자동 재조회에서 새 계정의 목록이 이전 계정 캐시에 들어갈 수 있다

- **위치** `frontend/src/pages/StudioFollowersPage.tsx:21`, `:27`, `:28`. 세션 조회는 `frontend/src/layouts/StudioLayout.tsx:36`과 `:61`, 쿠키 전송은 `frontend/src/api/client.ts:24`에서 확인했다.
- **상황** A의 스튜디오 팔로워 페이지를 띄운 탭을 두고 다른 탭에서 약관에 동의한 스트리머 B로 계정을 전환한다. 스튜디오 탭이 다시 보일 때 자동 재조회가 시작된다. 회원 정보에서 B를 반환하는 응답이 늦고 팔로워 요청이 먼저 완료되면 B의 목록이 아직 A 컨텍스트인 화면에 나타나고 A의 목록 캐시에 저장된다. 5분 이내에 다시 A의 화면을 열면 A의 새 조회가 완료되기 전에 해당 B 목록이 표시될 수 있다.
- **근거** 프로젝트는 기본값의 전역 `QueryClient`를 사용한다. 고정 버전 TanStack Query의 `QueryCache.onFocus`는 오래된 활성 목록과 회원 조회를 각각 시작하고, 이 둘 사이의 완료 순서를 보장하지 않는다. 목록 쿼리는 클라이언트의 이전 회원 ID를 키에 쓰면서 HTTP 요청은 그 시점 세션 쿠키를 사용한다. 목록 API는 세션의 회원을 기준으로 자기 채널을 올바르게 반환한다. 키의 회원과 요청의 회원이 같은지 확인하는 지점이 없다. 현재 계정 변경 테스트는 A 컴포넌트를 먼저 내린 뒤 B 컨텍스트로 다시 마운트하므로 이 순서를 다루지 않는다.
- **제안 시나리오** - [ ] [예외] `StudioFollowersPage` — should keep the new account's followers out of the previous account's cache when a focus-triggered follower request finishes before the refreshed session identity
- **서버 측 보강 시나리오** - [ ] [예외] `followers` — should reject a mismatching expected member before lookup and accept a matching expected member
- **검증 기준** 프런트 테스트에서 회원 정보 응답을 보류해 목록 요청의 완료를 먼저 관찰하고, 목록 요청에 이전 컨텍스트의 회원 식별자가 포함됐는지 확인한다. 서버 테스트는 예상 회원이 다르면 조회 성공을 반환할 수 없고, 같으면 자기 채널을 조회할 수 있는지 확인한다.

### ⚪ 1 — 팔로우 관계가 페이지 사이에서 바뀌면 오프셋에 영향을 준다

- **위치** `backend/src/main/resources/mapper/follow/FollowMapper.xml:48`과 `frontend/src/pages/StudioFollowersPage.tsx:30`.
- **근거** 동일 데이터의 동률 정렬은 두 열로 안정화됐다. 첫 페이지와 다음 페이지 사이에 팔로우가 추가·취소되면 행이 이동할 수 있는 것은 이슈가 선택한 오프셋 방식의 특성이다.

### 요약

🔴 1 / 🟡 0 / ⚪ 1 · 범위 ❌ 0.

### 판단하지 않은 것

- AC 충족 여부와 테스트 실행 결과는 AC 검증 단계에 속한다. 운영 코드와 계정 변경 위험의 재현에 필요한 기존 테스트 구성만 대조했다.
- 비밀값, 의존성, 로깅에 대한 점검은 보안 단계에 속한다. 코드 리뷰에서는 팔로워 데이터가 어느 계정의 쿼리 키에 저장되는지 추적했다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/code-reviewer.md`와 `Get-Content .claude/harness.json`으로 리뷰 절차와 파일 범위를 확인했다.
2. `git status --short`, `git diff --stat 8971d04...34ec86d`, `git diff --name-status 8971d04...34ec86d`로 변경 범위와 AC 기록 파일 상태를 확인했다.
3. `git diff 8971d04...34ec86d -- backend/src/main frontend/src/api/follows.ts frontend/src/pages/StudioFollowersPage.tsx`와 `git diff --diff-filter=M 8971d04...34ec86d -- frontend/src/pages/StudioFollowersPage.test.tsx`로 운영 변경과 기존 단언의 교체를 대조했다.
4. `Get-Content`와 `rg -n`으로 이슈의 변경 항목 및 멈춤 조건, 시나리오 서명 및 위험, viewer PRD와 코드 컨벤션을 읽었다.
5. `rg -n`과 `Get-Content`로 `StudioLayout.tsx`, `StudioFollowersPage.tsx`, `main.tsx`, `client.ts`, 인증 컨트롤러, 고정 버전 `@tanstack/query-core`의 focus·캐시 구현을 대조했다. 테스트는 실행하지 않았다.

### 결함 처리

- 🔴 1 고침 — Red에서 지연된 회원 정보 요청보다 목록 요청이 먼저 끝났고, 이전 회원의 캐시에 새 회원의 행이 저장됐다. 실제 API도 불일치 헤더가 있는 요청을 200으로 처리했다. 수정 후 화면은 캐시 키의 회원 ID를 요청 헤더에 포함한다. 서버는 불일치에 403을 반환하고 일치하거나 헤더를 생략하면 세션 회원의 채널을 조회한다. 동일한 순서에서 다른 회원의 캐시를 오염시키지 않음을 확인했다. API 24개 및 화면·클라이언트 12개가 통과했다.

## 리팩토링

이슈 변경 파일에서 중복과 불필요한 추상화, 컨벤션과의 불일치를 확인했다. 오프셋 페이지의 동시 팔로우 변경 특성은 이슈에서 정한 방식의 범위다.

브라우저 현재 날짜를 외부 스냅샷으로 읽도록 바꿔 렌더의 순수성 경고를 제거했다. 탭 포커스에서 날짜를 다시 확인하며 캐시 수신 시각에 의존하지 않는다. 날짜·기간 단언을 포함한 화면 테스트 12개가 통과했고 변경 파일의 린트 경고가 없었다.

## 보안 점검

- 즉시 수정 필요 0건, 권장 수정 0건. Java 컴파일·테스트 컴파일과 TypeScript 타입 검사를 통과했고, 프런트 `npm audit` 보고 취약점은 0건이다.
- 새 API에 기존 스튜디오 역할·약관 확인이 적용된다. 본인 채널은 인증 주체로 찾고, 예상 회원 헤더가 다르면 조회 전에 거부한다. 응답 항목에는 닉네임과 팔로우 시각만 들어간다. 클라이언트 쿼리 키와 요청 헤더에 동일한 인증 회원 ID를 사용하고, nginx 공개 캐시 경로에 이 API는 포함되지 않는다.
- 검색 길이와 오프셋을 조회 전에 검사한다. SQL에서 채널·검색어·페이지 값은 MyBatis 바인드 변수로 전달한다. 변경 코드·설정에서 비밀값, 공개 환경변수, 개인정보 로그, `.env` 변경을 발견하지 않았다.
- 시간대가 없는 팔로우 시각은 기존 받은 후원 SQL과 같은 방식으로 UTC 오프셋을 붙인다. 같은 이미지를 쓰는 로컬 Oracle의 읽기 전용 SELECT에서 `SYSTIMESTAMP` 오프셋, `DBTIMEZONE`, `SESSIONTIMEZONE`이 모두 `+00:00`임을 확인했다.

### 전체 검증 결과

- 백엔드 `gradlew build` 성공. Oracle·Redis 등을 포함한 백엔드 977개 테스트를 실행했고 실패·오류·건너뜀이 없었다. 이후 프런트 날짜 리팩토링만 적용해서 최종 검증에서 Gradle이 동일한 백엔드 빌드·테스트 결과를 재사용했다.
- 프런트 린트·타입 검사·프로덕션 빌드와 Vitest 전체 377개, perf lint(위반 0) 통과. 린트는 변경 범위 밖인 `OverlayTtsPage.tsx` 경고 한 건을, 프로덕션 빌드는 분할되지 않은 번들 크기 경고를 출력했다. Playwright 설정이 없어 브라우저 E2E는 실행하지 않았다.
- 전체 검증: `{verify}` 통과, 코드 지문 65d8ab36f123b99c75fddeab82afb60dae96ac8d
