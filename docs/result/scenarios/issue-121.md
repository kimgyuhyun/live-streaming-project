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
    FollowersResponse followers(LoginMember member, int offset, String nickname);
}

class FollowService {
    FollowersResponse followers(long memberId, int offset, String nickname);
}

interface FollowMapper {
    List<FollowerItem> findFollowers(long channelId, String nickname, int offset, int limit);
}
```

`offset`의 기본값은 0이다. 음수 오프셋이나 12자를 넘는 검색어에는 400 `INVALID_INPUT`을 반환한다. 검색어가 없거나 빈 문자열이면 전체를 조회한다. 채널이 없는 인증 회원은 기존 스튜디오 조회와 같이 404 `CHANNEL_NOT_FOUND`를 받는다. 비로그인은 401, 일반 회원 또는 약관 미동의 스트리머는 기존 스튜디오 규칙에 따라 403이다.

```typescript
// frontend/src/api/follows.ts
interface FollowerItem { nickname: string; followedAt: string }
interface FollowersResponse { items: FollowerItem[]; hasMore: boolean }
function fetchFollowers(offset: number, nickname: string, signal?: AbortSignal): Promise<FollowersResponse>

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
