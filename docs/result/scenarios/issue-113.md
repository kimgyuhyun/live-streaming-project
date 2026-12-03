# 이슈 #113 — 스튜디오에서 방송 카테고리를 고르고, 채널 페이지와 방송 목록에서 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/113
> PRD: `docs/result/prd/channel.md`, `docs/result/prd/viewer.md` V2
> 상태: Green 통과

## 시그니처

### 관련 ADR

채널에 방송 제목을 두는 결정과 같은 방식으로 카테고리를 채널에 저장한다. 채널과 방송 목록의 기존 쿼리에 `LEFT JOIN category`를 붙인다. viewer V2의 판과 시작순 조회 모두 진행 중인 방송을 카테고리 유무에 관계없이 돌려준다. 쓰기 요청은 스튜디오 약관과 역할 검사를 따른다.

### 백엔드

| 대상 | 시그니처 |
| --- | --- |
| 카테고리 | `Category(long id, String name)`, `CategoryMapper.findAll(): List<Category>`, `CategoryMapper.findById(long id): Optional<Category>` |
| 공개 목록 | `GET /api/categories` → `List<Category>`, `sort_order` 순 |
| 스튜디오 저장 | `PUT /api/studio/category`의 `UpdateCategoryRequest(Long categoryId)` → `ChannelResponse` |
| 서비스·매퍼 | `ChannelService.updateCategory(long memberId, UpdateCategoryRequest request): ChannelResponse`, `ChannelMapper.updateCategory(long id, Long categoryId): void` |
| 응답 | `ChannelResponse.category()`와 `BroadcastListItem.category()`는 `Category` 또는 `null` |

V16이 `category`와 52개 seed, nullable `channel.category_id`를 만든다. 이전 마이그레이션은 그대로 사용한다.

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 존재하지 않는 id | `CATEGORY_NOT_FOUND` | 400 |
| 필드 누락 | `INVALID_INPUT` | 400 |
| 미로그인 | `UNAUTHENTICATED` | 401 |
| 일반 회원 | `FORBIDDEN` | 403 |
| 스튜디오 약관 미동의 | `STUDIO_TERMS_NOT_AGREED` | 403 |
| 내 채널 없음 | `CHANNEL_NOT_FOUND` | 404 |

### 프론트

- `Category = { id: number; name: string }`, `fetchCategories(): Promise<Category[]>`, `updateCategory(categoryId: number | null): Promise<ChannelResponse>`
- `ChannelResponse.category`와 `BroadcastItem.category`는 `Category | null`이다. `BroadcastInfo`에 저장된 값을 넘기고 `LiveCardData`는 선택적 `category`를 받는다.
- 스튜디오에서 목록을 읽고 부분 일치로 거른다. 선택과 지우기는 같은 저장 API를 호출한다.

## 테스트 시나리오

### 정상

- [x] [정상] `GET /api/categories` — should return all 52 seeded categories in display order without login
- [x] [정상] `PUT /api/studio/category` — should save the selected category and return it on the next studio channel read
- [x] [정상] `PUT /api/studio/category` — should update only the signed-in streamer's channel
- [x] [정상] `GET /api/channels/{id}` — should return the category object for a categorized channel and null for an uncategorized channel
- [x] [정상] `GET /api/broadcasts` — should return both broadcasts and their categories when a viewer snapshot is live
- [x] [정상] `GET /api/broadcasts` — should return both broadcasts and their categories in start order when no snapshot is live
- [x] [정상] `StudioBroadcastPage` — should filter categories by substring, save the chosen category and show it after reload
- [x] [정상] `ChannelPage` — should show the chosen category next to the broadcast title and omit it when unset
- [x] [정상] `HomePage` — should show the chosen category on its popular live card and omit it from an uncategorized card

### 경계

- [x] [경계] `PUT /api/studio/category` — should clear the saved category when categoryId is explicitly null
- [x] [경계] `StudioBroadcastPage` — should list all categories in display order for empty input and ignore letter case when filtering
- [x] [경계] `StudioBroadcastPage` — should clear the category on X and show an empty field

### 예외

- [x] [예외] `PUT /api/studio/category` — should reject an unknown category ID and preserve the previous category
- [x] [예외] `PUT /api/studio/category` — should reject a missing categoryId without clearing the previous category
- [x] [예외] `PUT /api/studio/category` — should answer 401 when the caller is not logged in
- [x] [예외] `PUT /api/studio/category` — should answer 403 when the caller is a regular member

### 리뷰 후 추가

- [ ] [예외] `PUT /api/studio/category` — should reject a fractional category ID without replacing the saved category
- [ ] [예외] `PUT /api/studio/category` — should reject an empty string category ID without clearing the saved category

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 근거 |
| --- | --- | --- |
| [예외] `PUT /api/studio/category` — should answer 401 when the caller is not logged in | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`, `:63` | 스튜디오 경로 검사 |
| [예외] `PUT /api/studio/category` — should answer 403 when the caller is a regular member | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `:63` | 스튜디오 경로 검사 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 비로그인 목록 52개, 순서와 응답 형태 | 테스트 | 공개 목록에서 52개 이름의 전체 순서, 고유 숫자 id, 객체의 필드를 비교 |
| 2. 스트리머 저장 후 내 채널 카테고리 | 테스트 | 선택 저장 응답과 후속 스튜디오 조회의 id·이름을 비교 |
| 3. 명시적 null 저장 | 테스트 | 카테고리를 저장한 뒤 null로 지우고 후속 조회에서 확인 |
| 4. 없는 id 400 및 이전 값 유지 | 테스트 | 기존 카테고리가 있을 때 없는 id를 보내고 오류 코드와 후속 조회 확인 |
| 5. 미로그인 401 | 테스트 | 쿠키 없이 카테고리 변경 요청 |
| 6. 일반 회원 403 | 테스트 | 일반 회원의 실제 로그인 쿠키로 변경 요청 |
| 7. A의 요청은 B를 바꾸지 않음 | 테스트 | A·B의 저장값을 각각 읽어 A만 변경되고 B는 같은지 확인 |
| 8. 공개 채널에 객체 또는 null | 테스트 | 카테고리가 있는 채널과 없는 채널로 요청해 필드의 모양 확인 |
| 9. 두 목록 경로 모두 객체 또는 null | 테스트 | 판이 있을 때와 없을 때 각각 두 방송의 순서와 카테고리 응답 확인 |
| 10. 기존 채널이 있는 Compose DB 업그레이드 | 수동 확인 | 격리 Compose DB에서 V15로 채널을 만든 뒤 V16을 적용하고 기존 채널 응답의 null 확인. 결과는 아래 절에 기록 |
| 11. 입력, 선택, 저장 및 재진입 | 테스트 | 스튜디오 검색과 선택 후 저장값을 다시 읽는 화면 흐름 및 빈 검색의 전체 순서·대소문자 무시 확인 |
| 12. X로 지우기 | 테스트 | 기존 선택을 지우고 저장값과 빈 입력 확인 |
| 13. 채널 제목 옆과 인기 LIVE 카드에 표시 | 테스트 | 선택된 채널·카드에 이름을 표시하고 미선택 채널·카드에서 생략 |

**커버리지:** AC 13개 / 시나리오 16개 / 미커버 0개 / 수동 확인 1개

id는 목록의 원소인지로 판정한다. 숫자 크기에 따른 임곗값은 없다. 필드 누락과 명시적 null의 경계는 각각 검증한다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 실수로 `{}`를 보내 기존 선택이 지워짐 | 시나리오 | 누락은 400이며 기존 값 유지 |
| 카테고리 없는 방송이 조인 결과에서 누락됨 | 시나리오 | 순위 판 및 시작순 목록에서 모두 확인 |
| 약관 미동의 스트리머가 쓰기 요청을 보냄 | 이미 막힘 | `/api/studio/**`의 기존 약관 검사 |

## Compose 업그레이드 수동 확인

별도 Compose 프로젝트 `live-streaming-issue113-verify`에서 저장소의 Oracle 23.26.4·Redis 이미지와 격리된 볼륨을 사용했다. `main`(`1ba0739`) 앱에서 V1~V15를 적용하고 스트리머의 채널을 추가했다. 채널 1의 이름은 `Legacy113`, 제목은 `BeforeV16`이었다.

같은 DB에서 이번 이슈의 앱을 띄웠다. Flyway 로그가 현재 버전 15와 V16 적용 성공을 기록했다. `GET /api/channels/1`은 HTTP 200과 함께 같은 id·이름·제목, 명시적 `"category":null`을 반환했다. 비로그인 `GET /api/categories`는 52개를 반환했고 첫 항목은 리그 오브 레전드, 끝 항목은 기타였다.

## Red 기록

백엔드 11개 중 새 동작 9개 실패. 공개 목록은 200 대신 401, 저장은 200 대신 404, 방송 목록은 명시적 JSON null 대신 필드가 누락됐다. 프론트 새 동작 5개는 선택지, 저장된 이름 또는 표시할 이름을 찾지 못해 실패했다.

### 기존 구현으로 통과

- `should answer 401 when the caller is not logged in` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`, `:63`
- `should answer 403 when the caller is a regular member` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `:63`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

- 백엔드 카테고리 변경 및 인접 테스트 121개 통과. 프론트엔드 스튜디오·채널·홈 및 채널·목록 응답을 쓰는 테스트 98개 통과. TypeScript 검사 통과.
- 기존 테스트 데이터에 카테고리 필드만 채웠다. 서비스 생성자와 매퍼 테스트 대역도 시그니처를 맞췄다. 기존 동작의 기대값은 모두 유지했다.
- 하네스에 커버리지 명령이 설정돼 있지 않다.
