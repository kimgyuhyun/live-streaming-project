# 이슈 목록 — 계정, 채널·송출

> 상태: **확정, GitHub 등록 완료** (2026-11-20) — #1~#14(#26은 2026-11-21에 더함), 라벨 `member`·`channel`.
> 근거: `docs/result/spec-fixed.md`, `docs/result/prd/member.md`, `docs/result/prd/channel.md`
> 번호는 GitHub 번호와 같다(이 저장소의 이슈·PR이 0개라 #1부터 이어진다).

각 이슈는 **사용자가 볼 수 있는 동작** 하나다(수직 슬라이스). 테이블·API·화면을 이슈 안에서 함께 만든다. 화면이 없는 이슈는 "통합 테스트 결과가 데모"라고 적었다.

## 이슈 전 셋업 (이슈가 아님)

- [ ] 프론트: React Router, React Query, API 호출 공통 함수(쿠키 포함, 에러 응답 읽기) 뼈대 — #1 전에
- [ ] 프론트 테스트(Vitest): 화면 상태 로직이 처음 생기는 #12에서 넣는다 (CLAUDE.md)
- [ ] 의존성: Spring Security·Spring Session·`spring-security-test`는 #1, `mybatis-spring-boot-starter-test`는 첫 매퍼 테스트에서 추가한다

## 한눈에

| # | 제목 | 도메인 | 선행 | 크기 |
| --- | --- | --- | --- | --- |
| 1 | 이메일로 가입한다 | member | 없음 | 1일 |
| 2 | 로그인·로그아웃하고 내 정보를 본다 | member | #1 | 1일 |
| 3 | 로그인을 연속으로 틀리면 잠시 막힌다 | member | #2 | 1일 |
| 4 | 닉네임과 비밀번호를 바꾼다 | member | #2 | 반나절 |
| 5 | 운영자 계정이 앱 시작 때 준비된다 | member | #2 | 반나절 |
| 6 | 회원이 스트리머를 신청하고 상태를 본다 | channel | #2 | 반나절 |
| 7 | 운영자가 신청을 승인하면 채널이 생긴다 | channel | #5, #6 | 1일 |
| 8 | 채널 페이지를 보고 스트리머가 채널 정보를 고친다 | channel | #7 | 반나절 |
| 9 | 스튜디오에서 스트림 키를 발급하고 OBS 설정을 본다 | channel | #7 | 반나절 |
| 10 | 키가 맞을 때만 송출되고, 재발급하면 이전 송출이 끊긴다 | channel | #9 | 1일 |
| 11 | 송출이 시작·종료되면 채널이 방송 중·오프라인이 된다 | channel | #10 | 1일 |
| 12 | 채널 페이지에서 방송을 본다 | channel | #8, #11 | 1일 |
| 13 | 스튜디오에서 방송 제목을 정하고 연결 상태를 본다 | channel | #11 | 반나절 |
| 14 | 데모 방송 3개가 뜬다 | channel | #9, #12 | 1일 |
| 26 | MediaMTX API는 Spring만 부를 수 있다 | channel | #10 | 반나절 |
| 29 | 시청자가 몰려도 채널 조회는 nginx에서 1초 캐시로 답한다 | channel | #12 | 반나절 |
| 31 | 공개 API는 IP당 요청 수를 제한한다 | channel | #29 | 1일 |
| 113 | 스튜디오에서 방송 카테고리를 고르고, 채널 페이지와 방송 목록에서 본다 | channel | #13, #41 | 1일 |
| 115 | 스튜디오 방송하기에서 태그를 저장하고 채널·방송 목록에 보여 준다 | channel | #113 | 1일 |
| 116 | 메인 방송 카드에 방송 화면 썸네일이 보이고 5분마다 바뀐다 | channel | #11, #14, #41 | 1일 + 측정 30분 |
| 120 | 라이브 분석에서 기간 안의 방송 수·방송 시간·방송 목록·후원을 본다 | channel | #11, #73 | 1일 |
| 122 | 채널 관리에서 소셜 링크를 등록하고 채널 페이지에 보여 준다 | channel | #8, #115 | 1일 |


---

## #1 이메일로 가입한다

비로그인 시청자가 이메일·비밀번호·닉네임으로 가입한다. 회원 테이블 첫 마이그레이션, Spring Security 기본 설정(가입 경로 허용, 출처 검증 필터), 공통 에러 응답 형식, 가입 화면을 만든다. 1일.

**선행**: 없음

## Acceptance Criteria
- [ ] Given 가입된 적 없는 이메일, When 이메일·비밀번호 `abcd1234`·닉네임 `시청자1`로 가입하면, Then 201이고 역할 `MEMBER`인 회원이 생기며 비밀번호는 BCrypt 해시로만 저장된다
- [ ] Given `A@b.com`으로 가입된 회원, When `a@b.com`으로 가입하면, Then 409(이메일 중복)이다
- [ ] Given 가입 요청, When 비밀번호가 7자이거나 65자이거나 영문만·숫자만이면, Then 400이고, 8자·64자의 영문+숫자면 가입된다
- [ ] Given 가입 요청, When 닉네임이 1자·13자이거나 한글·영문·숫자 외 문자를 포함하면, Then 400이고, 2자·12자면 가입된다
- [ ] Given 닉네임 `시청자1`인 회원, When 같은 닉네임으로 가입하면, Then 409(닉네임 중복)이다
- [ ] Given 같은 닉네임으로 가입 요청 2개가 동시에 오면, When 둘 다 처리되면, Then 회원은 하나만 생기고 다른 하나는 409다
- [ ] Given `Origin` 헤더가 우리 도메인이 아닌 가입 요청, When 보내면, Then 403이다. `Origin`·`Referer`가 둘 다 없어도 403이다
- [ ] Given 가입 화면, When 가입에 성공하면, Then 로그인 화면으로 가고, 실패하면 서버가 준 메시지를 보여 준다

PRD: docs/result/prd/member.md

---

## #2 로그인·로그아웃하고 내 정보를 본다

회원이 로그인하면 세션(Redis, 색인 저장소)이 생기고, 로그아웃하면 사라진다. 로그인 화면과, 모든 화면 위에 닉네임을 보여 주는 머리글을 만든다. 1일.

**선행**: #1

## Acceptance Criteria
- [ ] Given 가입된 회원, When 맞는 비밀번호로 로그인하면, Then 200이고 `HttpOnly`·`SameSite=Lax` 세션 쿠키가 오며, 그 쿠키로 내 정보를 조회하면 이메일·닉네임·역할이 나온다
- [ ] Given 로그인 전에 받은 세션 ID, When 로그인하면, Then 로그인 후의 세션 ID는 그것과 다르다
- [ ] Given 가입된 회원, When 비밀번호를 틀리거나 없는 이메일로 로그인하면, Then 둘 다 401이고 메시지는 똑같이 "이메일 또는 비밀번호가 맞지 않습니다"다
- [ ] Given 없는 이메일로 로그인, When 처리하면, Then 비밀번호 비교(가짜 해시)가 한 번 일어난다
- [ ] Given `A@b.com`으로 가입한 회원, When `a@B.COM`으로 로그인하면, Then 로그인된다
- [ ] Given 로그인한 회원, When 로그아웃하면, Then 같은 쿠키로 내 정보를 조회할 때 401이다
- [ ] Given 로그인한 회원, When 세션을 보면, Then Redis에 저장돼 있고 유휴 만료 시간이 7일이다
- [ ] Given 로그인하지 않은 요청, When 내 정보를 조회하면, Then 401이다

PRD: docs/result/prd/member.md

---

## #3 로그인을 연속으로 틀리면 잠시 막힌다

이메일 기준(5번 연속 → 15분)과 IP 기준(15분 안에 20번 → 15분) 로그인 시도 제한. 비밀번호를 비교하기 전에 Redis 카운터를 먼저 올린다(계정 M3). 로그인 화면에 남은 시간을 보여 준다. 1일.

**선행**: #2

## Acceptance Criteria
- [ ] Given 같은 이메일로 5번 실패한 상태, When 맞는 비밀번호로 6번째 로그인하면, Then 429이고 남은 시간(초)이 응답에 있다
- [ ] Given 같은 이메일로 4번 실패한 상태, When 맞는 비밀번호로 로그인하면, Then 성공하고, 그 뒤 다시 5번을 틀려야 막힌다
- [ ] Given 5번째 실패 직후, When 차단 응답을 받으면, Then 남은 시간은 900초 이하이고 5번째 실패 시각 기준이다
- [ ] Given 4번 실패, When 각 실패가 일어날 때마다, Then 이메일 카운터의 만료가 15분으로 다시 잡힌다(마지막 실패 기준)
- [ ] Given 같은 IP에서 서로 다른 이메일로 20번 실패, When 21번째로 로그인하면, Then 429다. IP 카운터의 만료는 첫 실패 기준 15분이다
- [ ] Given 다른 IP에서 온 요청, When 실패를 세면, Then IP 카운터가 따로 센다(nginx가 넘긴 실제 IP 기준)
- [ ] Given 같은 이메일로 틀린 비밀번호 로그인 요청 20개가 동시에 오면, When 모두 처리되면, Then 비밀번호 비교는 5번까지만 일어난다
- [ ] Given 로그인 화면, When 429를 받으면, Then "로그인 시도가 너무 많습니다. N분 후 다시 시도해 주세요"를 보여 준다

PRD: docs/result/prd/member.md

---

## #4 닉네임과 비밀번호를 바꾼다

내 정보 화면에서 닉네임과 비밀번호를 바꾼다. 비밀번호를 바꾸면 다른 기기의 세션이 지워진다(계정 M2). 반나절.

**선행**: #2

## Acceptance Criteria
- [ ] Given 로그인한 회원, When 닉네임을 2~12자 규칙에 맞게 바꾸면, Then 바뀌고, 다른 회원이 쓰는 닉네임이면 409다
- [ ] Given 로그인한 회원, When 현재 비밀번호를 틀린 채 비밀번호 변경을 요청하면, Then 400이고 비밀번호는 그대로다
- [ ] Given 기기 A·B에 로그인한 회원, When A에서 비밀번호를 바꾸면, Then B의 쿠키로 내 정보를 조회할 때 401이고 A는 여전히 200이다
- [ ] Given 비밀번호를 바꾼 회원, When 새 비밀번호로 로그인하면, Then 성공하고, 이전 비밀번호로는 401이다
- [ ] Given 새 비밀번호가 규칙(8~64자, 영문+숫자)에 맞지 않으면, When 바꾸면, Then 400이다

PRD: docs/result/prd/member.md

---

## #5 운영자 계정이 앱 시작 때 준비된다

`OPERATOR_EMAIL`·`OPERATOR_PASSWORD`가 있으면 앱 시작 때 운영자 계정을 만든다(계정 M4). 화면이 없다 — **통합 테스트 결과가 데모다.** 반나절.

**선행**: #2

## Acceptance Criteria
- [ ] Given 두 환경변수가 있고 그 이메일의 계정이 없음, When 앱이 시작하면, Then 역할 `OPERATOR` 계정이 생기고 그 비밀번호로 로그인하면 내 정보의 역할이 `OPERATOR`다
- [ ] Given 그 이메일의 계정이 이미 있음, When 다른 비밀번호로 앱이 시작하면, Then 계정은 바뀌지 않는다(이전 비밀번호로 로그인된다)
- [ ] Given 환경변수가 없거나 둘 중 하나만 있음, When 앱이 시작하면, Then 운영자 계정을 만들지 않고 앱은 정상으로 뜬다
- [ ] Given 계정이 없음, When 운영자 생성이 두 번 동시에 실행되면, Then 계정은 하나이고 둘 다 예외 없이 끝난다
- [ ] `.env.example`에 두 키가 값 없이 적혀 있다

PRD: docs/result/prd/member.md

---

## #6 회원이 스트리머를 신청하고 상태를 본다

회원이 스트리머 신청을 하고 내 신청 상태(없음·대기·승인·거절)를 본다. 내 정보 화면에 신청 버튼과 상태를 둔다. 반나절.

**선행**: #2

## Acceptance Criteria
- [ ] Given 신청한 적 없는 회원, When 신청하면, Then 201이고 내 신청 상태가 `대기`다
- [ ] Given 대기 중인 신청이 있는 회원, When 다시 신청하면, Then 409다
- [ ] Given 신청한 적 없는 회원, When 신청 요청 2개가 동시에 오면, Then 대기 신청은 하나만 생긴다
- [ ] Given 신청이 거절된 회원, When 다시 신청하면, Then 새 대기 신청이 생긴다
- [ ] Given 스트리머나 운영자, When 신청하면, Then 409다
- [ ] Given 로그인하지 않은 요청, When 신청하면, Then 401이다

PRD: docs/result/prd/channel.md

---

## #7 운영자가 신청을 승인하면 채널이 생긴다

운영자가 대기 목록을 보고 승인·거절한다(화면 없는 API). 승인하면 역할 변경·채널 생성이 한 트랜잭션으로 일어나고, 그 회원의 세션이 지워진다. 1일.

**선행**: #5, #6

## Acceptance Criteria
- [ ] Given 대기 신청 3개, When 운영자가 대기 목록을 조회하면, Then 신청 시각이 오래된 순으로 닉네임·이메일·신청 시각이 나온다
- [ ] Given 대기 신청, When 운영자가 승인하면, Then 신청은 `승인`, 회원 역할은 `STREAMER`가 되고, 이름이 닉네임이고 소개가 빈 채널이 하나 생긴다
- [ ] Given 로그인해 있는 신청 회원, When 승인되면, Then 그 회원의 기존 쿠키로 내 정보를 조회할 때 401이고, 다시 로그인하면 역할이 `STREAMER`다
- [ ] Given 대기 신청, When 운영자가 거절하면, Then 신청은 `거절`이고 회원 역할은 `MEMBER` 그대로다
- [ ] Given 이미 승인·거절된 신청, When 다시 승인·거절하면, Then 409다
- [ ] Given 대기 신청, When 승인 요청 2개가 동시에 오면, Then 채널은 하나만 생긴다
- [ ] Given 승인 중 채널 생성이 실패하면, When 트랜잭션이 끝나면, Then 신청은 `대기`, 역할은 `MEMBER` 그대로다
- [ ] Given 운영자가 아닌 회원, When 대기 목록·승인·거절을 요청하면, Then 403이다

PRD: docs/result/prd/channel.md

---

## #8 채널 페이지를 보고 스트리머가 채널 정보를 고친다

누구나 채널 페이지(이름·소개·방송 상태)를 본다. 스트리머는 스튜디오에서 채널 이름·소개를 고친다. 이 이슈에서는 방송 상태가 늘 `오프라인`이다(#11에서 바뀐다). 반나절.

**선행**: #7

## Acceptance Criteria
- [ ] Given 채널, When 비로그인 시청자가 채널 페이지를 보면, Then 채널 이름·소개·`오프라인`이 보인다
- [ ] Given 없는 채널 ID, When 조회하면, Then 404다
- [ ] Given 채널 주인인 스트리머, When 이름을 2자·20자로, 소개를 0자·200자로 바꾸면, Then 바뀌고, 이름 1자·21자나 소개 201자면 400이다
- [ ] Given 다른 스트리머의 채널, When 고치려 하면, Then 403이다

PRD: docs/result/prd/channel.md

---

## #9 스튜디오에서 스트림 키를 발급하고 OBS 설정을 본다

스트리머가 스튜디오에서 스트림 키를 발급·재발급한다. 키는 해시와 앞 4자리만 저장한다(채널 C1). OBS에 넣을 값과 키프레임 안내를 보여 준다. 이 이슈는 송출 연결 끊기를 하지 않는다(#10). 반나절.

**선행**: #7

## Acceptance Criteria
- [ ] Given 키가 없는 스트리머, When 발급하면, Then 응답에 전체 키가 있고, DB에는 키의 SHA-256 해시와 앞 4자리만 있다
- [ ] Given 키가 있는 스트리머, When 스튜디오에서 키를 조회하면, Then 앞 4자리만 오고 전체 키는 응답 어디에도 없다
- [ ] Given 키가 있는 스트리머, When 재발급하면, Then 새 전체 키가 응답에 있고, 저장된 해시가 새 키의 해시로 바뀐다
- [ ] Given 발급된 키, When 길이와 문자를 보면, Then 32바이트 난수를 URL에 안전한 문자로 만든 것이다
- [ ] Given 스튜디오, When OBS 안내를 보면, Then 서버 `rtmp://{서버}/live`, 스트림 키 칸에 넣을 값 `{채널ID}?key={키}`, 키프레임 간격 1~2초 안내가 있다
- [ ] Given 스트리머가 아닌 회원·비로그인, When 키를 발급·조회하면, Then 403·401이다

PRD: docs/result/prd/channel.md

---

## #10 키가 맞을 때만 송출되고, 재발급하면 이전 송출이 끊긴다

MediaMTX가 송출 시작 때 Spring 내부 엔드포인트로 키를 확인한다. 같은 채널 두 번째 송출을 거부하고(`overridePublisher: false`), 재발급하면 MediaMTX API로 그 채널 송출을 끊는다. nginx는 `/internal/`을 넘기지 않는다. 1일.

**선행**: #9

## Acceptance Criteria
- [ ] Given 채널 7과 그 키, When MediaMTX가 `action: publish`, `path: live/7`, `query: key={키}`로 확인을 요청하면, Then 200이다
- [ ] Given 같은 요청, When 키가 다르거나·없거나·채널이 없거나·경로가 `live/{숫자}`가 아니면, Then 401이다
- [ ] Given 키를 재발급한 스트리머, When 저장을 마치면, Then 그 다음에 MediaMTX API로 `live/{채널ID}`의 송출 연결을 끊는다(순서: 저장 → 끊기)
- [ ] Given 송출 중인 연결이 없거나 MediaMTX API가 실패하면, When 재발급하면, Then 재발급은 성공한다
- [ ] Given 로컬 compose, When ffmpeg로 맞는 키 송출 → 키 재발급하면, Then 송출이 끊기고 이전 키로 다시 붙으면 거부된다(확인 결과를 PR에 남긴다)
- [ ] Given 로컬 compose에서 채널이 송출 중, When 같은 채널로 두 번째 송출을 하면, Then 거부되고 첫 송출은 그대로다(확인 결과를 PR에 남긴다)
- [ ] Given nginx, When 바깥에서 `/internal/` 경로를 요청하면, Then Spring에 닿지 않는다(404)

PRD: docs/result/prd/channel.md

---

## #11 송출이 시작·종료되면 채널이 방송 중·오프라인이 된다

MediaMTX 훅(`runOnAvailable`·`runOnUnavailable`)으로 방송 시작·종료를 받고, 1분마다 MediaMTX API와 대조한다(채널 C2). MediaMTX 이미지를 `-ffmpeg`로 바꾼다. 채널 페이지 상태가 실제로 바뀐다. 1일.

**선행**: #10

## Acceptance Criteria
- [ ] Given 오프라인 채널 7, When `live/7` 시작 알림이 오면, Then 시작 시각이 있는 진행 중 방송이 생기고 채널 페이지 상태가 `방송 중`이다
- [ ] Given 같은 시작 알림, When 두 번 오면, Then 진행 중 방송은 하나다
- [ ] Given 진행 중 방송, When `live/7` 종료 알림이 오면, Then 방송에 종료 시각이 찍히고 채널은 `오프라인`이다
- [ ] Given `live/`가 아닌 경로(`720/7` 등)의 알림, When 오면, Then 아무것도 바뀌지 않는다
- [ ] Given MediaMTX에는 송출 중인데 DB에 진행 중 방송이 없음, When 대조하면, Then 방송이 시작된다
- [ ] Given DB에는 진행 중인데 MediaMTX에 송출이 없음, When 대조하면, Then 방송이 종료된다
- [ ] Given 대조가 두 서버에서 동시에 돌면, When 같은 채널을 시작 처리하면, Then 진행 중 방송은 하나다(DB 제약)
- [ ] Given 로컬 compose, When ffmpeg로 송출을 시작했다 끊으면, Then 채널 페이지 상태가 몇 초 안에 `방송 중` → `오프라인`으로 바뀐다(확인 결과를 PR에 남긴다)

PRD: docs/result/prd/channel.md

---

## #12 채널 페이지에서 방송을 본다

채널 페이지에 hls.js 플레이어를 붙인다. 방송 중이면 재생하고, 오프라인이면 오프라인 표시, 보는 중에 끝나면 종료 문구를 보여 준다. 프론트 화면 상태 로직이 처음 생기므로 Vitest를 넣는다. 1일.

**선행**: #8, #11

## Acceptance Criteria
- [ ] Given 방송 중인 채널, When 비로그인 시청자가 채널 페이지를 열면, Then 플레이어가 `/hls/live/{채널ID}/index.m3u8`을 재생하고 방송 제목이 보인다
- [ ] Given 오프라인 채널, When 채널 페이지를 열면, Then 플레이어 대신 오프라인 표시가 보인다
- [ ] Given 시청 중, When 방송이 끝나면, Then 플레이어 자리에 "방송이 종료되었습니다"가 보인다
- [ ] Given 채널 페이지 상태 로직, When 방송 상태가 `방송 중`·`오프라인`·`종료됨`으로 바뀌면, Then 각각 맞는 화면을 고른다(Vitest)

PRD: docs/result/prd/channel.md

---

## #13 스튜디오에서 방송 제목을 정하고 연결 상태를 본다

스트리머가 방송 제목을 미리 정하거나 방송 중에 바꾸고, 지금 송출이 들어오는지 본다. 반나절.

**선행**: #11

## Acceptance Criteria
- [ ] Given 스트리머, When 제목을 1자·50자로 정하면, Then 저장되고, 0자(공백만 포함)·51자면 400이다
- [ ] Given 제목을 정한 적 없는 채널 `하늘`, When 채널 페이지를 보면, Then 방송 제목은 `하늘의 방송`이다
- [ ] Given 방송 중인 채널, When 스트리머가 제목을 바꾸면, Then 채널 페이지를 다시 조회할 때 새 제목이 보인다
- [ ] Given 진행 중 방송이 있는/없는 채널, When 스튜디오 연결 상태를 보면, Then `송출 중`/`송출 없음`이다

PRD: docs/result/prd/channel.md

---

## #14 데모 방송 3개가 뜬다

준비 스크립트가 공개 API로 가입 → 신청 → 운영자 승인 → 키 발급을 밟아 데모 스트리머를 만들고, 운영자 API로 데모 표시를 붙인다(채널 C3). 시뮬레이터(FFmpeg 컨테이너)가 영상 파일을 반복 송출한다. 1일.

**선행**: #9, #12

## Acceptance Criteria
- [ ] Given 비어 있는 DB와 운영자 계정, When 준비 스크립트를 3개로 돌리면, Then 데모 스트리머·채널 3개가 생기고 키가 git 제외된 시뮬레이터 설정 파일에 적힌다
- [ ] Given 준비가 끝난 상태, When 시뮬레이터를 띄우면, Then 데모 채널 3개 모두 `방송 중`이고 채널 페이지에서 재생된다
- [ ] Given 데모 채널, When 채널 페이지를 보면, Then "데모 채널" 표시가 보인다
- [ ] Given 운영자가 아닌 회원, When 데모 표시를 붙이려 하면, Then 403이다
- [ ] Given 돌고 있는 데모, When 준비 스크립트를 다시 돌리면, Then 키가 재발급되고 시뮬레이터가 새 키로 다시 송출해 3개 모두 다시 `방송 중`이 된다
- [ ] Given 데모 영상 파일, When 출처를 보면, Then 직접 만들었거나 녹화한 것이거나 CC BY 영상이며 README에 출처가 적혀 있다

PRD: docs/result/prd/channel.md


---

## #26 MediaMTX API는 Spring만 부를 수 있다

> #1~#14 뒤에 더한 이슈(2026-11-21). #10 보안 점검 🟡 1을 사용자가 별도 이슈로 정했다. GitHub 번호는 PR과 같은 순번을 써서 #26이다.

MediaMTX API(내부 :9997)가 인증 없이 도커 내부망 전체에 열려 있는 것(#10 보안 점검 🟡 1)을 막는다. `authHTTPExclude`에서 `api`를 빼 API 호출도 Spring 키 확인 엔드포인트가 판단하게 하고, Spring의 MediaMTX 클라이언트는 환경변수의 내부 비밀번호를 Basic 인증으로 싣는다. 채널 PRD "키 확인 연동"(API 호출은 인증에서 뺀다)을 바꾸므로 PRD 표도 고친다. 네트워크 분리로는 막을 수 없다 — nginx가 HLS(:8888) 때문에 mediamtx와 같은 망에 있어야 한다. 반나절.

**선행**: #10

## Acceptance Criteria
- [ ] Given 설정된 내부 비밀번호, When MediaMTX가 `action: api`와 그 사용자·비밀번호로 확인을 요청하면, Then 200이다
- [ ] Given 같은 요청, When 비밀번호가 다르거나·비었거나·내부 비밀번호가 설정되지 않았으면, Then 401이다
- [ ] Given 재발급(끊기)·1분 대조, When Spring이 MediaMTX API를 부르면, Then 내부 비밀번호를 Basic 인증으로 싣는다
- [ ] Given 로컬 compose, When 내부망의 다른 컨테이너에서 자격 없이 `/v3/rtmpconns/list`를 부르면, Then 401이다(확인 결과를 PR에 남긴다)
- [ ] Given 로컬 compose, When 송출 중 키를 재발급하고 1분 대조가 돌면, Then 송출 끊기와 대조가 그대로 동작한다(확인 결과를 PR에 남긴다)
- [ ] Given 키 확인 요청 처리, When 로그·응답을 보면, Then 내부 비밀번호가 남지 않는다

PRD: docs/result/prd/channel.md

---

## #29 시청자가 몰려도 채널 조회는 nginx에서 1초 캐시로 답한다

> #12 보안 점검 🟡(비로그인 시청자의 폴링 부하)를 사용자가 별도 이슈로 정했다(2026-11-21). 규모가 작아도 미리 대비한다. 본문·AC는 GitHub 이슈와 같다.

#12에서 방송 중인 채널을 보는 시청자는 5초마다 채널 API(`GET /api/channels/{id}`)를 다시 묻는다. 지금은 이 요청이 모두 Spring·Oracle까지 간다. 공개 응답이고 5초 폴링이라 1초 늦게 반영돼도 되므로, nginx에서 채널 조회를 1초 캐시한다. k6로 캐시 전 기준선을 먼저 재고, 같은 조건으로 다시 재서 비교한다. 반나절.

Redis 캐시는 넣지 않는다. nginx 뒤에서는 채널당 초당 1건 이하만 받아 효과가 없다. 사용자마다 다른 응답이나 무거운 목록 조회처럼 nginx가 캐시할 수 없는 곳이 측정으로 드러나면 그때 다룬다.

**선행**: #12

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 목표 부하: 방송 중 채널 5개를 시청자 1,000명이 보는 상황 = 채널 조회 200 req/s(시청자당 5초에 1번). 인기 채널 하나가 60%, 나머지 넷이 10%씩
- 로컬 compose(서버와 같은 컨테이너 자원 제한), nginx(`localhost:8080`)를 거쳐서
- 목표 부하에서 **p95 ≤ 200ms, 오류율 < 0.1%** (k6 `thresholds`로 박는다)
- 포화 지점: 50 → 100 → 200 → 400 → 800 → 1600 req/s 계단(단계당 30초)에서 처리량·p50/p95/p99·오류율과 컨테이너 CPU를 남긴다

## Acceptance Criteria
- [ ] Given 같은 채널 조회가 1초 안에 다시 오면, When nginx를 거치면, Then Spring에 다시 묻지 않고 캐시에서 답한다
- [ ] Given 캐시된 지 1초가 지나면, When 다시 조회하면, Then Spring에 다시 물어 새 값(제목·방송 상태)을 준다
- [ ] Given 캐시가 빈 채널에 동시에 여러 요청이 오면, When nginx를 거치면, Then Spring에는 한 번만 간다
- [ ] Given query string만 다른 같은 채널 조회, When nginx를 거치면, Then 같은 캐시로 답한다(query를 바꿔 캐시를 우회할 수 없다)
- [ ] Given 채널 조회가 아닌 API(`/api/studio/**`, `/api/members/me` 등)·쓰기 요청·오류 응답, When nginx를 거치면, Then 캐시하지 않는다
- [ ] Given k6 시청자 폴링 시나리오, When 캐시 전후를 같은 조건으로 재면, Then 시나리오·도구 버전·대상 커밋·데이터 규모·원시 결과·자원 지표가 저장소에 남고, 캐시 후 목표 부하에서 합격 기준을 넘는다

PRD: docs/result/prd/channel.md

---

## #31 공개 API는 IP당 요청 수를 제한한다

> #29 보안 점검 🟡(캐시 우회)를 사용자가 정리했다(2026-11-21): 캐시 오염은 #29 뒤 정규식으로 막고, 우회 전체는 이 이슈의 요청 수 제한으로 막는다. 본문·AC는 GitHub 이슈와 같다.

#29의 nginx 캐시는 **같은 채널을 반복해 묻는 요청**만 줄인다. 키가 매번 다른 요청은 그대로 Spring·Oracle까지 간다 — 없는 채널 id(404는 담지 않는다), `/api/channels/021` 같은 앞자리 0 변형(#29 보안 점검 🟡, 캐시 오염은 정규식으로 막았지만 Spring까지는 간다), 캐시 밖의 공개 API. 클라이언트 하나가 이런 요청을 몰아 보내면 #29에서 잰 포화 지점(캐시 없이 약 1,400~1,500 req/s, api CPU 한도) 근처에서 정상 시청자까지 느려진다. nginx `limit_req`로 IP당 요청 수를 제한한다. #29처럼 기준선을 먼저 재고 같은 조건으로 다시 잰다. 1일.

**선행**: #29

## 이 이슈에서 정할 것 (측정 전에 이슈에 적고 바꾸지 않는다)

- 한도 값(초당 요청 수·버스트)과 근거 — 정상 시청자는 채널당 5초에 한 번 묻고(#12), 학교·회사처럼 한 IP(NAT) 뒤에 시청자 여럿이 있을 수 있다
- 셀 범위 — 공개 API 전체인지 캐시를 지나친 요청만인지, 캐시 HIT를 세는지
- 로그인 시도 제한(#3, `MEMBER_LOGIN_BLOCKED` 429)과 겹치지 않게 하는 방법
- 합격 기준 — 남용 시나리오(한 IP가 키를 바꿔 가며 초당 수천 건)와 정상 시청자 부하를 함께 걸었을 때 정상 시청자의 p95·오류율 상한

## Acceptance Criteria
- [ ] Given 한 IP가 한도를 넘게 공개 API를 부르면, When nginx를 거치면, Then 넘친 요청은 429이고 Spring에는 가지 않는다
- [ ] Given 한도 안의 요청(한 IP 뒤 시청자 여럿의 5초 폴링 포함), When nginx를 거치면, Then 모두 정상 응답이다
- [ ] Given 서로 다른 IP, When 한 IP가 한도를 넘으면, Then 다른 IP의 요청은 영향받지 않는다
- [ ] Given 서버의 edge(Caddy)를 거친 요청, When IP를 셀 때, Then edge 대역에서 온 `X-Forwarded-For`의 실제 사용자 IP로 센다(그 밖의 출처가 보낸 `X-Forwarded-For`는 믿지 않는다)
- [ ] Given 429 응답, When 프론트가 받으면, Then 오류 본문(`code`·`message`)을 읽어 "잠시 후 다시 시도" 문구를 보인다
- [ ] Given k6 남용 시나리오와 정상 시청자 부하, When 제한 전후를 같은 조건으로 재면, Then 시나리오·도구 버전·대상 커밋·원시 결과·자원 지표가 저장소에 남고, 제한 뒤 정상 시청자가 합격 기준을 넘는다

PRD: docs/result/prd/channel.md

---

## #35 스튜디오에 처음 들어갈 때 약관에 동의한다

> 2026-11-26 사용자 요청으로 추가했다(화면 벤치마킹 중 스튜디오 약관 동의 팝업). 본문·AC는 GitHub 이슈와 같다.

스트리머가 스튜디오를 처음 열 때 약관 동의 팝업을 띄운다. 동의 기록은 서버(DB)에 남기고, 동의하기 전에는 서버가 스튜디오 API를 막는다. 1일.

**선행**: #13

## 이 이슈에서 정한 것

- 약관 항목: [필수] 스튜디오 이용약관(`STUDIO_TERMS`, 버전 1), [필수] 콘텐츠 가이드라인(`CONTENT_GUIDELINE`, 버전 1). 클립 제작허용 안내는 넣지 않는다(클립 기능을 하지 않는다)
- 저장: 새 테이블 `STUDIO_TERMS_AGREEMENT`(회원·약관 코드·약관 버전·동의 시각), 마이그레이션 V8. 버전을 같이 남겨 약관을 바꾸면 버전만 올려 다시 동의받을 수 있게 한다
- API: `GET /api/studio/terms`(동의 여부), `POST /api/studio/terms-agreement`(동의). 나머지 `/api/studio/**`는 동의 전 403(`STUDIO_TERMS_NOT_AGREED`)
- 영향: 기존 스튜디오 통합 테스트와 `demo/setup.mjs`에 "먼저 동의" 단계가 들어간다. MediaMTX 키 검증(내부 API)은 그대로
- "자세히 보기": 약관 전문을 보인다. 다른 서비스 약관을 옮기지 않고 이 서비스 기능으로 직접 썼다(포트폴리오용 예시, 법적 효력 없음을 밝힌다. 2026-11-26 사용자 결정)
- 운영자는 헤더에 스튜디오 버튼이 보이지만(편의상) 동의 여부 조회부터 403이라, 팝업 없이 기존 "스트리머만 쓸 수 있습니다" 화면으로 간다

## Acceptance Criteria
- [ ] Given 약관에 동의하지 않은 스트리머, When 동의 여부를 물으면, Then `agreed: false`다
- [ ] Given 스트리머, When 필수 약관 두 개에 동의하면, Then 204이고 이후 동의 여부는 `agreed: true`다
- [ ] Given 필수 약관이 하나라도 빠진 요청, When 동의하면, Then 400이고 아무것도 저장되지 않는다
- [ ] Given 이미 동의한 스트리머, When 다시 동의하면, Then 204이고 기록은 늘지 않는다
- [ ] Given 동의하지 않은 스트리머, When 스튜디오 API(내 채널 조회·제목 변경·키 발급·키 조회)를 부르면, Then 403(`STUDIO_TERMS_NOT_AGREED`)이고, 동의한 뒤에는 지금처럼 동작한다
- [ ] Given 회원·운영자, When 동의 API를 부르면, Then 403이다(스튜디오는 스트리머만)
- [ ] Given 동의하지 않은 스트리머, When 헤더 "스튜디오"·내 채널 "방송하기·채널 관리"를 누르거나 `/studio`로 바로 들어오면, Then 약관 동의 팝업이 뜨고, 필수 두 개를 체크해야 "스튜디오 가입"이 눌린다
- [ ] Given 팝업, When "모두 동의하기"를 누르면 전부 체크·해제되고, "취소"·X는 스튜디오로 가지 않고 닫는다
- [ ] Given 동의한 스트리머, When 스튜디오 버튼을 누르면, Then 팝업 없이 스튜디오로 간다
- [ ] Given 데모 설정 스크립트, When 데모 채널의 키를 발급하기 전에, Then 약관에 먼저 동의한다

PRD: docs/result/prd/channel.md

---

## #113 스튜디오에서 방송 카테고리를 고르고, 채널 페이지와 방송 목록에서 본다

> 2026-12-04 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

스튜디오 > 방송하기의 카테고리 칸은 지금 입력만 받고 저장하지 않는다. 정해 둔 카테고리 목록에서 하나를 골라 채널에 저장하고, 채널 페이지와 메인 인기 LIVE 카드에 카테고리 이름을 보인다. 1일. **자율 루프.**

**선행**: #13(스튜디오 방송 제목 저장), #41(방송 목록). 둘 다 머지됨

## 분류 근거

- 돈·포인트, 한 번만 처리, 동시에 바꾸거나 세는 값이 없다
- 시청자가 몰리는 경로(채널 조회, 방송 목록)의 응답에 필드가 하나 늘지만, 기존 쿼리에 조인을 더해 같이 읽으므로 요청당 DB 왕복 수, nginx 캐시 키, 읽는 저장소가 그대로다. Redis 시청자 판(PRD viewer V2)은 건드리지 않는다
- 새 권한 경계가 없다: 저장은 기존 `/api/studio/**` 규칙(스트리머·운영자, 약관 동의)을 그대로 쓰고, 목록 조회는 `/api/broadcasts`처럼 로그인 없이 읽는다

## 건드리는 것

- 마이그레이션 V16: 새 테이블 `category`(`id`, `name` 유일, `sort_order`) + seed 52개, `channel.category_id`(NULL 허용, `category` 참조)
- 새 엔드포인트: `GET /api/categories`, `PUT /api/studio/category`
- 응답 변경: `ChannelResponse`(채널 조회, 내 채널, 채널 정보·제목 수정 응답), `BroadcastListItem`(방송 목록)에 `category` 추가
- 백엔드: `ChannelMapper.xml`(채널 조회), `BroadcastMapper.xml`(`findLiveRows`·`findLiveRowsByStart`), `BroadcastListRow`·`BroadcastListService`, `ChannelService`·`ChannelController`, `SecurityConfig`(`GET /api/categories` 공개), `ErrorCode`(`CATEGORY_NOT_FOUND`), 새 `category` 조회 코드
- 프론트: `StudioBroadcastPage`(카테고리 칸), `ChannelPage`, `LiveCard`, API 함수·타입
- Redis 키: 없음

## 이 이슈에서 정한 것

- **채널에 둔다**: 방송 제목(`channel.title`, V6)과 같은 자리. 버린 대안: `broadcast`에 두기 — `broadcast` 행은 송출이 시작돼야 생겨서 방송 전에 고를 수 없고, 지난 방송의 카테고리를 보는 화면도 없다
- **목록은 테이블 + 마이그레이션 seed**: 버린 대안: 프론트 상수나 Java enum — 저장값을 서버가 검증해야 하고(없는 ID 거절), 카테고리별 목록을 나중에 만들 때 조인할 테이블이 필요하다. 추가·수정 화면은 만들지 않는다(바꿀 때는 새 마이그레이션)
- **이름은 기존 쿼리에 `LEFT JOIN category`로 같이 읽는다**: 따로 조회하지 않는다. `LEFT`여야 카테고리 없는 채널의 방송이 목록에서 빠지지 않는다
- **API**
  - `GET /api/categories` → `[{id, name}]`, `sort_order` 순. 로그인 없이 읽는다
  - `PUT /api/studio/category` `{categoryId}` → 로그인한 스트리머 본인 채널에 저장하고 `ChannelResponse`를 준다(제목 저장 `PUT /api/studio/title`과 같은 모양). `categoryId: null`이면 지운다. 없는 ID면 400 `CATEGORY_NOT_FOUND`
  - 채널 응답·방송 목록 한 줄에 `category: {id, name} | null`
- **화면**
  - 방송하기 카테고리 칸: 목록을 처음 한 번 읽어 화면에서 거른다(52개라 서버 검색 없음). 이름에 입력한 글자가 들어 있으면 후보로 보인다(대소문자 무시). 입력이 비어 있으면 전체를 `sort_order` 순으로 보인다. 후보를 고르면 바로 저장하고, 칸에는 고른 이름과 X가 보인다. X를 누르면 지운다(`null` 저장). 처음 열 때는 내 채널의 카테고리로 채운다
  - 채널 페이지 방송 제목 옆, 메인 인기 LIVE 카드에 카테고리 이름. 없으면 그 자리에 아무것도 보이지 않는다
  - 이미지는 넣지 않는다(게임 아트 저작권)

## 하지 않는 것

- 카테고리별 방송 목록·필터, 카테고리별 시청자 수 합계, 메인 "이런 카테고리는 어때요?"·사이드바 "인기 카테고리" 실데이터 연결 — 시청자 순위 판(PRD viewer V2)에 카테고리 축이 생겨 기획 대상이다
- 전체 방송 화면(`LivesPage`, 아직 예시 데이터), 팔로잉·시청 기록 화면에 카테고리 표시
- 게임 이미지·게임사·장르 태그, 카테고리 추가·수정 화면

## seed 목록 (sort_order 순, 52개)

게임(42): 리그 오브 레전드, 배틀그라운드, 발로란트, FC 온라인, 리니지 클래식, 오버워치, 서든어택, 전략적 팀 전투, 메이플스토리, 로블록스, 카운터 스트라이크 2, 도타 2, 러스트, 팀 포트리스 2, 레인보우 식스 시즈, 콜 오브 듀티, 사이버펑크 2077, 레드 데드 리뎀션 2, GTA 5, 슬레이 더 스파이어 2, 에이펙스 레전드, 마블 라이벌즈, 데드 바이 데이라이트, 워 썬더, 지오메트리 대시, 워프레임, VRChat, 아크 레이더스, 마인크래프트, 로스트아크, 던전앤파이터, 스타크래프트, 이터널 리턴, 철권 8, 스트리트 파이터 6, 원신, 엘든 링, 몬스터 헌터 와일즈, 패스 오브 엑자일 2, 하스스톤, 포트나이트, 레전드 오브 룬테라

게임이 아닌 카테고리(10): 저스트 채팅, 음악, 먹방, 그림, ASMR, 운동, 여행, 공부, 스포츠 시청, 기타

고른 기준: 국내 PC방 점유율 상위, Steam 동시접속 상위, 국내 방송에서 자주 보이는 게임

## 자율 루프를 멈추는 조건

- 위 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해진다
- 카테고리 이름을 읽으려고 채널 조회·방송 목록에 쿼리가 하나 더 생기거나, `ViewerCounter`·`ViewerSnapshot`·nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(응답에 `category` 필드가 더해지는 것은 제외)

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria
- [ ] Given 마이그레이션 적용 후, When 로그인 없이 `GET /api/categories`, Then 52개가 `sort_order` 순으로 `{id, name}`으로 온다
- [ ] Given 스트리머, When `PUT /api/studio/category`에 "리그 오브 레전드"의 id를 보내면, Then 200이고 이후 `GET /api/studio/channel`의 `category.name`이 "리그 오브 레전드"다
- [ ] Given 카테고리를 정한 채널, When `{categoryId: null}`로 저장하면, Then 이후 채널 응답의 `category`가 `null`이다
- [ ] Given 없는 categoryId, When 저장하면, Then 400 `CATEGORY_NOT_FOUND`이고 저장된 카테고리는 그대로다
- [ ] Given 로그인하지 않음, When `PUT /api/studio/category`, Then 401이다
- [ ] Given 일반 회원(스트리머 아님), When `PUT /api/studio/category`, Then 403이다
- [ ] Given 스트리머 A·B, When A가 카테고리를 저장하면, Then B 채널의 카테고리는 그대로다
- [ ] Given 카테고리를 정한 채널과 정하지 않은 채널, When `GET /api/channels/{id}`, Then 앞의 것은 `category: {id, name}`, 뒤의 것은 `category: null`이다
- [ ] Given 방송 중인 채널 둘 중 하나만 카테고리가 있음, When `GET /api/broadcasts`, Then 두 방송이 모두 오고 카테고리 있는 쪽만 `category.name`이 있다. 시청자 판이 있을 때와 판이 없어 시작 순으로 주는 경우 모두 같다
- [ ] Given 데이터가 있는 docker compose DB, When 앱을 띄워 V16이 적용되면, Then 실패하지 않고 기존 채널 조회의 `category`는 `null`이다(수동 확인)
- [ ] Given 방송하기 화면, When 카테고리 칸에 "리그"를 입력하면, Then "리그 오브 레전드"가 후보에 보이고, 고르면 저장되어 새로고침 뒤에도 칸에 그 이름이 보인다
- [ ] Given 카테고리를 고른 칸, When X를 누르면, Then 카테고리가 지워지고 칸이 빈다
- [ ] Given 카테고리를 정한 방송 중인 채널, Then 채널 페이지 방송 제목 옆과 메인 인기 LIVE 카드에 카테고리 이름이 보이고, 정하지 않은 채널은 그 자리에 아무것도 보이지 않는다

PRD: docs/result/prd/channel.md

---

## #115 스튜디오 방송하기에서 태그를 저장하고 채널·방송 목록에 보여 준다

> 2026-12-04 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다. #61(카테고리·태그 검토)은 카테고리를 #113, 태그를 #115로 옮기고 닫았다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

스튜디오 > 방송하기의 태그 칸은 지금 입력만 받고 저장하지 않는다. 태그를 최대 5개 적어 채널에 저장하고, 채널 페이지와 메인 인기 LIVE 카드에 등록 순서대로 보인다. 1일. **자율 루프.**

**선행**: #113(카테고리). 같은 응답(`ChannelResponse`·`BroadcastListItem`)과 같은 화면 파일(`StudioBroadcastPage`·`ChannelPage`·`HomePage`·`LiveCard`)을 고친다. #113이 머지되기 전이면 `feat/channel/issue-113`에서 브랜치를 딴다

## 분류 근거

- 돈·포인트, 한 번만 처리, 동시에 바꾸거나 세는 값이 없다. 같은 스트리머가 동시에 두 번 저장하면 나중에 커밋한 목록이 남는다(방송 제목과 같다)
- 시청자가 몰리는 경로(채널 조회, 방송 목록)의 응답에 필드가 하나 늘지만, 태그는 기존 SELECT 안에서 같이 읽는다. 요청당 DB 왕복 수, nginx 캐시 키, 읽는 저장소가 그대로다. Redis 시청자 판(PRD viewer V2)은 건드리지 않는다
- 새 권한 경계가 없다: 저장은 기존 `/api/studio/**` 규칙(스트리머·운영자, 약관 동의)을 그대로 쓴다

## 건드리는 것

- 마이그레이션 V17(#113의 V16 다음): 새 테이블 `channel_tag`(`channel_id` → `channel` 참조, `sort_order`, `name` `VARCHAR2(15 CHAR)`). 기본 키 (`channel_id`, `sort_order`), 유일 인덱스 (`channel_id`, `LOWER(name)`). 기존 테이블은 바꾸지 않는다
- 새 엔드포인트: `PUT /api/studio/tags`
- 응답 변경: `ChannelResponse`(채널 조회, 내 채널, 채널 정보·제목·카테고리 수정 응답), `BroadcastListItem`(방송 목록)에 `tags` 추가
- 백엔드: `ChannelMapper.xml`(`columns`, 태그 지우기·넣기), `ChannelMapper`, `Channel`, `BroadcastMapper.xml`(`findLiveRows`·`findLiveRowsByStart`), `BroadcastListRow`·`BroadcastListService`, `ChannelService`·`ChannelController`, 새 `UpdateTagsRequest`, `ErrorCode`(`TAG_DUPLICATED`)
- 프론트: `StudioBroadcastPage`(태그 칸), `ChannelPage`, `HomePage`(목록 항목 → 카드 값), `LiveCard`(빈 배열이면 태그 목록을 그리지 않는다), `api/channels.ts`·`api/broadcasts.ts`(타입·저장 함수)
- Redis 키, nginx 설정, `SecurityConfig`: 바꾸지 않는다

## 이 이슈에서 정한 것

- **채널에 둔다**: 방송 제목·카테고리와 같은 자리. 버린 대안: `broadcast`에 두기 — 송출이 시작돼야 행이 생겨 방송 전에 정할 수 없다
- **별도 테이블 `channel_tag`**: 버린 대안: `channel`에 쉼표로 이은 열 하나 — 전체 방송의 태그 검색(#52)에서 태그 하나를 인덱스로 찾을 수 없다(`LIKE '%롤%'`로 훑어야 하고 "롤"이 "롤토체스"에도 걸린다)
- **기존 SELECT 안에서 같이 읽는다**: 채널 조회의 `columns`와 방송 목록 두 쿼리에 스칼라 서브쿼리로 태그를 `sort_order` 순으로 모아(예: `LISTAGG(name, ',') WITHIN GROUP (ORDER BY sort_order)`) 서비스가 배열로 나눈다. 쉼표는 태그에 들어갈 수 없는 글자라 구분자로 쓴다. 버린 대안 1: 태그를 따로 조회 — 요청당 DB 왕복이 하나 늘어 기획 조건 3에 걸린다. 버린 대안 2: `LEFT JOIN channel_tag` — 방송 하나가 태그 수만큼 행이 되어 시작순 목록의 `OFFSET/FETCH`가 방송이 아니라 행을 센다
- **규칙**: 채널당 0~5개. 태그 하나는 `^[가-힣A-Za-z0-9]{1,15}$`(완성형 한글·영문·숫자 1~15자). 자모만 쓴 태그(`ㅋㅋ`)·공백·특수문자·이모지는 거절한다. 대소문자만 다른 태그는 같은 태그로 본다. 버린 대안: 앞뒤 공백을 서버가 떼고 받기 — 화면에서 고칠 수 있는 입력을 서버가 바꿔 저장하면 보낸 값과 저장값이 달라진다
- **검증과 실패 응답**: 개수·글자 규칙·`tags` 누락은 `@Valid`로 400 `INVALID_INPUT`, 메시지는 처음 걸린 필드의 메시지(`UpdateTitleRequest`와 같은 방식). 메시지: 개수 "태그는 5개까지 넣을 수 있습니다", 글자 "태그는 공백·특수문자 없이 15자까지 입력할 수 있습니다", 누락 "태그 목록을 보내 주세요". 대소문자 무시 중복은 애너테이션으로 못 막아 서비스에서 400 `TAG_DUPLICATED`("같은 태그가 있습니다"). 버린 대안: 중복을 조용히 하나로 합치기 — 보낸 목록과 저장된 목록이 달라진다
- **지우기는 `[]`로만**: `tags`가 없거나 `null`이면 400이다. 버린 대안: `null`을 빈 목록으로 읽기 — #113 리뷰에서 빈 값이 지우기로 읽혀 저장값이 사라진 결함과 같은 자리다
- **API**: `PUT /api/studio/tags` `{tags: string[]}` → 로그인한 스트리머 본인 채널의 태그를 한 트랜잭션에서 지우고 순서대로 넣는다. 응답은 `ChannelResponse`(`PUT /api/studio/title`·`/category`와 같은 모양)
- **응답**: `ChannelResponse`·`BroadcastListItem`에 `tags: string[]`(등록 순서). 없으면 `[]`(`null` 아님)
- **화면**
  - 방송하기: 처음 열 때 내 채널의 태그를 칩으로 채운다. Enter나 추가 버튼으로 기존 태그 뒤에 붙인 목록을 바로 저장하고, 응답의 `tags`로 칩을 다시 그린다. 칩의 X는 그 태그를 뺀 목록을 저장한다. 5개가 차면 입력 칸과 추가 버튼을 막는다
  - 화면은 서버와 같은 규칙(글자·중복)을 먼저 검사해, 어긋나면 저장 요청을 보내지 않고 칸 아래에 이유를 보인다. 서버가 거절하면 칩은 그대로 두고 응답 `message`를 칸 아래에 보인다. 규칙 검사는 순수 함수로 뺀다
  - 채널 페이지는 방송 제목 줄 바로 아래 줄에 태그를 등록 순서대로 보인다(카테고리는 #113대로 제목 옆). 메인 인기 LIVE 카드는 `LiveCard`에 이미 있는 태그 줄에 보인다. 없으면 그 자리에 아무것도 보이지 않는다(빈 줄도 남기지 않는다)
  - 방송이 끝나도 태그는 남아 다음 방송에 그대로 쓰인다(방송 제목과 같다). 방송 중이 아닐 때 채널 페이지는 다음 방송의 제목과 태그를 보인다

## 하지 않는 것

- 전체 방송의 태그 검색(#52), 태그 눌러서 모아 보기 — 방송 목록의 순위 판(PRD viewer V2)이 전역 하나라 태그로 거르면 기획 조건 3이다. 검색 방식(일치·앞부분 일치)과 그에 맞는 인덱스(`LOWER(name)`이 앞에 오는 인덱스)는 #52에서 정한다
- 인기 태그·추천 태그
- 태그 순서 바꾸기(끌어 옮기기). 바꾸려면 지우고 다시 넣는다
- 전체 방송 화면(`LivesPage`, 아직 예시 데이터)과 팔로잉·시청 기록 화면에 태그 표시

## 자율 루프를 멈추는 조건

- 위 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해진다
- 태그를 읽으려고 채널 조회·방송 목록에 쿼리가 하나 더 생기거나, `ViewerCounter`·`ViewerSnapshot`·nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(응답에 `tags` 필드가 더해지는 것은 제외)

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria

저장 API
- [ ] Given 스트리머, When `PUT /api/studio/tags`에 `["솔로", "롤", "랭크"]`를 보내면, Then 이후 `GET /api/studio/channel`의 `tags`가 `["솔로", "롤", "랭크"]`다
- [ ] Given 태그 `["롤"]`인 채널, When `["랭크"]`를 저장하면, Then 이후 `tags`가 `["랭크"]`다(덧붙지 않고 바뀐다)
- [ ] Given 태그가 있는 채널, When `[]`를 저장하면, Then 이후 `tags`가 `[]`다
- [ ] Given 스트리머, When 15자 태그 5개를 저장하면, Then 200이고 이후 `tags`에 5개가 모두 있다
- [ ] Given 스트리머, When 태그 6개를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When 16자 태그를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `"롤 랭크"`(공백 포함)를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `"#롤"`(특수문자)을 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 태그가 있는 채널, When `{"tags": null}`을 보내면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `["LoL", "lol"]`을 저장하면, Then 400 `TAG_DUPLICATED`이다
- [ ] Given 태그 `["롤"]`인 채널, When `["LoL", "lol"]` 저장이 거절되면, Then 이후 `tags`는 `["롤"]` 그대로다
- [ ] Given 로그인하지 않음, When `PUT /api/studio/tags`, Then 401이다
- [ ] Given 일반 회원(스트리머 아님), When `PUT /api/studio/tags`, Then 403이다
- [ ] Given 스트리머 A·B, When A가 태그를 저장하면, Then B 채널의 `tags`는 그대로다

조회 응답
- [ ] Given 태그가 있는 채널과 없는 채널, When `GET /api/channels/{id}`, Then 앞의 것은 등록 순서의 `tags`, 뒤의 것은 `tags: []`다
- [ ] Given 시청자 판이 있고 방송 중인 채널 둘 중 하나만 태그 3개, When `GET /api/broadcasts`, Then 두 방송이 한 번씩 오고 태그 있는 쪽만 `tags`가 등록 순서로 차 있다
- [ ] Given 판이 없어 시작 순으로 주는 경우, 방송 중인 채널 둘 중 하나만 태그 3개, When `GET /api/broadcasts`, Then 두 방송이 한 번씩 오고 태그 있는 쪽만 `tags`가 등록 순서로 차 있다
- [ ] Given 데이터가 있는 docker compose DB, When 앱을 띄워 V17이 적용되면, Then 실패하지 않고 기존 채널 조회의 `tags`는 `[]`다(수동 확인)

방송하기 화면
- [ ] Given 내 채널의 태그가 `["롤", "랭크"]`, When 방송하기를 열면, Then 칩이 "롤", "랭크" 순서로 보인다
- [ ] Given 칩 `["롤"]`, When 태그 칸에 "랭크"를 입력하고 Enter를 누르면, Then `["롤", "랭크"]`로 저장 요청을 보낸다
- [ ] Given 칩 `["롤", "랭크"]`, When "롤" 칩의 X를 누르면, Then `["랭크"]`로 저장 요청을 보낸다
- [ ] Given 칩 5개, Then 태그 입력 칸과 추가 버튼이 막혀 있다
- [ ] Given 방송하기 화면, When "롤 랭크"를 입력하고 추가를 누르면, Then 저장 요청을 보내지 않는다
- [ ] Given 방송하기 화면, When "롤 랭크"를 입력하고 추가를 누르면, Then 칸 아래에 공백·특수문자를 쓸 수 없다는 이유가 보인다
- [ ] Given 칩 `["LoL"]`, When "lol"을 입력하고 추가를 누르면, Then 칸 아래에 같은 태그가 있다는 이유가 보인다
- [ ] Given 서버가 태그 저장을 400으로 거절함, When "랭크"를 추가하면, Then 칩은 저장 전 그대로다
- [ ] Given 서버가 태그 저장을 400으로 거절함, When "랭크"를 추가하면, Then 칸 아래에 응답의 `message`가 보인다

표시
- [ ] Given 태그 `["롤", "랭크"]`인 채널, When 채널 페이지를 열면, Then 방송 제목 아래 줄에 "롤", "랭크"가 그 순서로 보인다
- [ ] Given 태그가 없는 채널, When 채널 페이지를 열면, Then 태그 목록이 보이지 않는다
- [ ] Given 방송 목록에 태그 있는 방송과 없는 방송, When 메인을 열면, Then 태그 있는 방송 카드에만 태그가 등록 순서로 보인다

PRD: docs/result/prd/channel.md

---

## #116 메인 방송 카드에 방송 화면 썸네일이 보이고 5분마다 바뀐다

> 2026-12-04 사용자 요청으로 추가했다(기획 — PRD channel C4·C5). 본문·AC는 GitHub 이슈와 같다. #51(정할 것이 남아 있던 썸네일 이슈)은 이 이슈로 다시 열고 닫았다. 썸네일 직접 업로드는 #117(backlog)이다.

방송 중인 화면에서 썸네일을 자동으로 뽑아 메인 인기 LIVE 카드에 보인다. 방송 시작 직후 한 장, 그 뒤 5분마다 바꾸고, 방송이 끝나면 지운다(확정 사양 5절, PRD channel C4·C5). 마지막에 배포 전 구조 확인으로 상한과 장당 비용을 잰다. 1일 + 측정 30분. **승인 루프.**

생성만 하면 화면에 보이는 것이 없고, 표시만 하면 보일 이미지가 없어서 둘을 나누지 않는다.

**선행**: #11(방송 시작·종료), #14(데모 방송), #41(메인 방송 목록). 모두 머지됨

### 측정 설계

- 단계: 배포 전 구조 확인
- 검증할 결정: ADR-C4 썸네일 회차의 상한(동시 4개·회차당 20개)과 회차 잠금 만료
- 결과별 행동: 통과 → 기록 후 닫음 / 동시 실행이 4개를 넘거나 회차가 60초를 넘음 → 구조 결함이므로 이 이슈 안에서 고치고 같은 조건으로 1번 다시 잰 뒤 닫음 / 1,000개 환산 한 바퀴가 5분을 넘음 → 환산값과 원인을 기록하고 `ADR 변경: 없음` backlog 이슈 하나("배포 후 재측정") 후 닫음 / 판정 불가 → 원인과 얻지 못한 값 기록 후 닫음
- 시간 상한: 30분(스택 기동·스모크·재시도 포함 누적). 45분을 넘으면 중단

## 건드리는 것

- Redis 키: `thumbnail:round:lock`(회차 잠금, `SET NX` + 소유자 토큰 + 60초 만료)
- 테이블·마이그레이션: 없음
- 엔드포인트: 없음. 방송 목록 응답도 그대로다
- 새 정적 주소: nginx `/thumbnails/live/{채널ID}.jpg`
- 백엔드: `com.livestream.broadcast`에 썸네일 회차(스케줄러·대상 고르기·ffmpeg 호출)와 파일 쓰기·삭제를 한곳에 모은 클래스, `BroadcastService`(`end`에서 삭제, `reconcile`에서 방송 중이 아닌 채널의 파일 삭제), `backend/Dockerfile`(ffmpeg 설치, 썸네일 폴더 소유자)
- 인프라: `compose.yml`(볼륨 `thumbnails` — api-1·api-2 읽기·쓰기, nginx 읽기 전용), `infra/nginx/nginx.conf`(`/thumbnails/live/` location)
- 프론트: `LiveCard`(썸네일 이미지, 못 불러오면 기본 그림), `HomePage`(카드에 채널 ID 넘기기)
- 측정: `perf/thumbnail-run.sh`(load-test 스킬 `templates/pre-deploy-run.sh`에서 복사), `perf/issue-116/`

## 이 이슈에서 정한 것

PRD channel C4·C5를 그대로 따른다. 숫자만 다시 적는다.

- 회차 간격 10초(`fixedDelay`), 회차당 최대 20개, 동시 뽑기 최대 4개, 한 장 제한 시간 10초, 잠금 만료 60초(최악의 회차 50초보다 길다)
- 대상: 파일이 없거나 이번 방송 시작 시각보다 오래된 방송(시작 시각 순) → 만든 지 5분 이상 지난 방송(오래된 순)
- 뽑기: `rtmp://mediamtx:1935/live/{채널ID}`에서 1장, 가로 640px JPEG. 임시 파일에 쓰고 같은 폴더 안에서 원자적으로 이동
- 회차마다 로그 한 줄: 대상 수·성공·실패·걸린 시간(ms). 측정이 이 줄을 읽는다
- nginx: `^/thumbnails/live/[1-9][0-9]*\.jpg$`만 내주고 `Cache-Control: no-cache`. 요청 수 제한(`api_per_ip`)은 걸지 않는다 — Spring·DB에 닿지 않는 정적 파일이다

## 하지 않는 것

- 썸네일 직접 업로드(backlog), 크기 여러 개, 보고 있는 화면에서 썸네일 저절로 바꾸기
- 전체 방송(`LivesPage`, 예시 데이터)·팔로잉·시청 기록 화면의 썸네일
- 방송 목록 API에 썸네일 필드 추가
- 썸네일 전용 컨테이너(C4의 다시 여는 조건)

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 1초마다 센 api 두 컨테이너의 ffmpeg 프로세스 수 합계가 한 번도 4를 넘지 않는다
- 모든 회차의 걸린 시간이 60,000ms 이하다

## 측정 방법

- k6를 쓰지 않는다. 값이 요청에서 나오지 않는다(CLAUDE.md 부하 측정 규칙). 실행기는 시작할 때 `perf-guard preflight --stage pre-deploy`로 선언한다
- 송출: 데모 방송 3개 + 측정용 채널 20개(`node --env-file=.env demo/setup.mjs`의 개수 인자로 준비). 1080p 30fps 6Mbps, 키프레임 2초, 움직이는 테스트 영상 30초를 한 번 만들어 `-c copy`로 반복 송출한다(데모 시뮬레이터와 같은 방식)
- 스모크 1번: 데모 3개로 회차 1번, 세 채널의 썸네일이 200인지 본다
- 목표 1번: 23개를 10분 돌린다. 회차 로그, 1초마다 ffmpeg 수, `docker stats`(api·mediamtx CPU·메모리)를 모은다. 장당 CPU는 api 컨테이너 안에서 `time`으로 5장을 따로 잰다
- `perf/issue-116/README.md`에 조건, 결과표, 합격 기준 판정, 1,000개 환산(초당 장 수, 한 바퀴 시간, CPU), 결과별 행동의 해당 줄, 한계(한 PC에서 송출과 앱이 CPU를 나눠 씀)를 적는다

## 자율 루프를 멈추는 조건

승인 루프라 해당 없음. 위 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해지거나, 방송 목록 쿼리·`ViewerCounter`·nginx의 `/api/` 설정을 고쳐야 하면 멈추고 다시 분류한다.

## Acceptance Criteria
- [ ] Given 썸네일 파일이 없는 진행 중 방송 A와 만든 지 6분 된 방송 B, When 회차 대상을 고르면, Then A가 B보다 앞에 온다
- [ ] Given 썸네일을 만든 지 4분 59초 된 방송, When 회차 대상을 고르면, Then 그 방송은 대상에 없다
- [ ] Given 썸네일을 만든 지 5분 된 방송, When 회차 대상을 고르면, Then 그 방송이 대상에 있다
- [ ] Given 이번 방송 시작 1분 전에 만든 썸네일 파일이 남은 방송 A와 만든 지 6분 된 방송 B, When 회차 대상을 고르면, Then A가 B보다 앞에 온다(파일이 없는 방송으로 본다)
- [ ] Given 썸네일이 필요한 진행 중 방송 25개, When 회차가 한 번 돌면, Then 20개만 뽑는다
- [ ] Given 한 장에 3초 걸리는 가짜 뽑기와 대상 20개, When 회차가 돌면, Then 동시에 도는 뽑기가 4개를 넘지 않는다
- [ ] Given 다른 서버가 회차 잠금을 잡고 있다, When 이 서버의 회차가 돌면, Then 아무 방송도 뽑지 않는다
- [ ] Given 이 서버의 잠금이 만료되고 다른 서버가 새로 잠금을 잡았다, When 이 서버의 회차가 끝나면, Then 다른 서버의 잠금은 그대로 남는다
- [ ] Given 채널 21의 방송, When 뽑기 명령을 만들면, Then 입력 주소는 `rtmp://mediamtx:1935/live/21`이다(HLS로 읽으면 시청자 수에 잡힌다)
- [ ] Given 10초 안에 끝나지 않는 뽑기, When 제한 시간이 지나면, Then 그 프로세스가 끝나고 그 방송은 실패로 센다
- [ ] Given 이전 썸네일이 있는 방송, When 뽑기가 실패하면, Then 이전 파일이 내용 그대로 남고 폴더에 임시 파일이 남지 않는다
- [ ] Given 같은 회차의 방송 셋 중 하나의 뽑기가 실패한다, When 회차가 끝나면, Then 나머지 둘의 썸네일은 새 내용으로 바뀐다
- [ ] Given 썸네일이 있는 방송, When 종료 알림(`/internal/mediamtx/unavailable`)을 받으면, Then 그 채널의 썸네일 파일이 지워진다
- [ ] Given 방송 중인 채널과 방송 중이 아닌 채널에 썸네일 파일이 하나씩 있다, When 1분 대조가 돌면, Then 방송 중이 아닌 채널의 파일만 지워진다
- [ ] Given nginx와 볼륨의 `live/21.jpg`, When `/thumbnails/live/21.jpg`를 요청하면, Then 200이고 `Cache-Control: no-cache`가 붙는다
- [ ] Given nginx, When `/thumbnails/live/021.jpg`·`/thumbnails/live/.21.jpg.tmp`·`/thumbnails/` 를 요청하면, Then 모두 404다
- [ ] Given 메인 인기 LIVE의 채널 21 방송, When 카드를 그리면, Then 썸네일 이미지 주소가 `/thumbnails/live/21.jpg`다
- [ ] Given 썸네일 이미지를 불러오지 못한 카드(404), When 오류가 나면, Then 기본 썸네일 그림이 보인다
- [ ] Given `docker compose --profile demo up --build`로 데모 방송 3개가 뜬다, When 송출 시작 뒤 30초가 지나면, Then :8000의 세 채널 `/thumbnails/live/{채널ID}.jpg`가 모두 200이다(수동 확인)
- [ ] Given 썸네일이 있는 데모 방송 하나, When 그 송출을 멈추고 1분이 지나면, Then :8000의 그 채널 썸네일 주소가 404다(수동 확인)
- [ ] Given 측정 설계가 승인됐다, When 정한 조건(데모 3개 + 1080p 20개, 10분)으로 잰다, Then 결과와 "결과별 행동"의 해당 줄이 `perf/issue-116/README.md`에 기록된다

PRD: docs/result/prd/channel.md

---

## #120 라이브 분석에서 기간 안의 방송 수·방송 시간·방송 목록·후원을 본다

> 2026-12-05 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

스튜디오 > 분석 > 라이브 분석(`/studio/analytics/live`)은 숫자가 모두 0이고, 조회·다운로드 버튼은 모양만 있다. 고른 기간 안에 시작한 방송의 수, 방송 시간, 방송별 목록(시작·종료·길이·후원)과 후원 합계를 보이고, 목록을 CSV로 내려받는다. 시청 지표 칸(재생수·시청자수 등)은 저장된 값이 없어 이번에 채우지 않고 화면에 그대로 둔다. 1일. **자율 루프.**

**선행**: #11(방송 시작·종료 기록), #73(후원). 둘 다 머지됨. #55를 이 이슈로 대신한다.

## 분류 근거

- 돈·포인트를 바꾸지 않는다. 후원은 이미 쌓인 `donation`을 읽기만 한다. 한 번만 처리돼야 하는 요청이 없다
- 동시에 바꾸거나 세는 값이 없다. 합계는 요청마다 DB 행에서 계산한다
- 스트리머 한 명이 자기 스튜디오에서 여는 화면이라 시청자 수에 비례해 불리는 경로(채널 조회, 방송 목록, 채팅 전달, 집계 회차)가 아니다. 그 경로의 쿼리·캐시 키·읽는 저장소는 그대로다. Redis와 `ViewerCounter`·`ViewerSnapshot`은 건드리지 않는다
- PRD 기술 결정(C1~C5, viewer V1·V2)을 바꾸지 않는다. PRD channel "하지 않을 것"의 "지난 방송 목록·방송 통계" 줄은 이 이슈 범위에 맞게 고친다(2026-12-05 사용자 결정). 시청자 지표를 남기지 않는다는 PRD viewer 결정은 그대로다
- 새 권한 경계가 없다: 기존 `/api/studio/**` 규칙(스트리머·운영자, 약관 동의)을 그대로 쓰고, 로그인한 회원의 채널만 읽는다

## 건드리는 것

- 마이그레이션 V18: 색인 `idx_broadcast_channel_started` ON `broadcast(channel_id, started_at)`. 테이블·열은 바꾸지 않는다. 색인은 index-measurement 절차를 따른다(마이그레이션을 쓰기 전에 색인 없는 실행 계획을 `DBMS_XPLAN`으로 남기고, 만든 뒤 같은 쿼리의 계획과 비교한다)
- 새 엔드포인트: `GET /api/studio/analytics/live?from=YYYY-MM-DD&to=YYYY-MM-DD`
- 백엔드: `BroadcastMapper.java`·`BroadcastMapper.xml`(기간 안 방송과 방송별 후원 집계 SELECT 하나), 새 `StudioLiveAnalyticsController`·`StudioLiveAnalyticsService`, 응답 record(`LiveAnalyticsResponse`·`LiveAnalyticsBroadcast`), 기간 검증(`HistoryPeriod`처럼 한국 날짜를 UTC 시각으로 바꾸는 작은 record)
- 프론트: `StudioLiveAnalyticsPage.tsx`, `StudioAnalytics.tsx`(`AnalyticsHeader`에 조회·다운로드 동작을 넘길 수 있게, 표가 행을 그릴 수 있게), `analyticsRange.ts`(기간 상한 함수), 새 `api/liveAnalytics.ts`, 새 CSV 만드는 순수 함수
- 고치지 않는 것: `StudioVideoAnalyticsPage.tsx`(조회·다운로드는 지금처럼 모양만), `SecurityConfig`, nginx 설정
- Redis 키: 없음

## 이 이슈에서 정한 것

- **기간은 한국 시간 날짜, 시작 시각이 기간 안인 방송을 센다**: `from` 00:00(KST) 이상, `to` 다음 날 00:00(KST) 미만. `started_at`은 UTC로 저장돼 있어 경계를 UTC로 바꿔 비교한다(`HistoryPeriod`와 같다). 버린 대안: 기간과 겹치는 방송을 모두 세기 — 하루를 넘긴 방송이 두 기간에 모두 잡혀 기간별 합계를 더하면 실제 방송 시간보다 커진다
- **진행 중인 방송도 센다**: 길이는 지금까지 흐른 시간(서버 현재 시각 − 시작)이고 `endedAt`은 `null`이다. 버린 대안: 끝난 방송만 세기 — 방송 중에 열면 이번 방송이 목록에서 빠진다
- **기간 상한 90일(시작일·종료일 포함)**: `analyticsRange.ts`에는 상한이 없다(기본 기간은 오늘 포함 31일, 종료일은 오늘까지, 시작일 ≤ 종료일만 막는다). 목록을 나눠 받지 않고 한 번에 주므로 행 수의 상한을 기간으로 둔다. 화면은 종료일에서 89일 전까지만 시작일로 고르게 하고, 서버도 400으로 막는다. 버린 대안: 목록을 20개씩 나눠 받기 — 합계와 CSV를 만들려면 결국 전부 받아야 하고, 페이지 상태가 화면에 하나 더 생긴다
- **입력 검증**: `from`·`to`가 없거나 날짜 모양이 아니거나, `from > to`이거나, 91일 이상이면 400 `INVALID_INPUT`. 미래 날짜는 막지 않는다(그 기간에 시작한 방송이 없을 뿐이다)
- **SELECT 한 번으로 읽는다**: `broadcast b LEFT JOIN donation d ON d.broadcast_id = b.id`를 방송별로 묶어 건수(`COUNT(d.id)`)와 합계(`NVL(SUM(d.amount), 0)`)를 같이 읽는다. 정렬은 `started_at DESC, id DESC`. 방송 수·방송 시간·후원 합계는 서비스가 행을 더해 만든다. 버린 대안: 합계를 따로 묻는 SQL — 같은 행을 두 번 읽고 두 쿼리 사이에 후원이 들어오면 합계와 목록이 어긋난다
- **색인은 `broadcast(channel_id, started_at)`**: 지금 `broadcast`에는 진행 중 방송용 함수 색인(`uk_broadcast_live_channel`)뿐이라 채널의 지난 방송을 찾으려면 표 전체를 읽는다. 이 색인이 외래 키 `channel_id`의 색인도 겸한다. 후원은 기존 `idx_donation_broadcast`로 방송마다 찾는다. 버린 대안: `(channel_id, started_at, ended_at)` 커버링 색인 — 행 수가 기간으로 묶여 있어 표 접근을 줄이는 이득이 작다
- **응답**:
  `{ broadcastCount, totalSeconds, donationCount, donationPoints, broadcasts: [{ broadcastId, startedAt, endedAt, durationSeconds, donationCount, donationPoints }] }`. 시각은 받은 후원 내역(`ReceivedDonationItem`)처럼 시간대가 붙은 ISO 문자열, 길이는 초(내림)
- **후원 단위는 포인트**: 수익 관리(`StudioDonationsPage`)와 같다. 지금 화면의 "원"을 "포인트"로 바꾼다
- **조회 버튼**: 화면을 처음 열면 기본 기간으로 한 번 읽는다. 그 뒤에는 기간을 바꾸고 조회를 눌러야 다시 읽는다. 버린 대안: 날짜를 바꿀 때마다 읽기 — 시작일·종료일을 차례로 고치는 동안 중간 기간으로 요청이 간다
- **다운로드(CSV)는 화면에서 만든다**: 마지막으로 받은 응답으로 만든다. 열은 시작, 종료, 길이, 후원 건수, 후원 합계(포인트). 진행 중이면 종료 칸에 "진행 중". 엑셀이 한글을 읽도록 UTF-8 BOM을 붙인다. 파일 이름 `live-analytics_{from}_{to}.csv`. 값이 날짜와 숫자뿐이라 수식 주입(`=`로 시작하는 칸)이 생기지 않는다. 응답을 받기 전에는 버튼을 막고, 0건이면 머리줄만 있는 파일이다. 버린 대안: 서버 CSV 엔드포인트 — 같은 데이터에 엔드포인트와 응답 모양이 하나씩 더 는다
- **화면 칸**
  - 숫자 칸: "진행한 라이브"(개), "라이브 시간"(`HH:MM:SS`, 시간은 두 자리를 넘을 수 있다), "후원"(이름 옆 "총 N건", 값은 포인트 합계)을 채운다
  - 표: "영상" 칸에는 썸네일 자리를 비우고 시작~종료 일시와 길이를 글로 보인다. 지난 방송의 영상이 없어서다(다시보기 #59). "후원" 칸에는 건수와 포인트 합계를 보인다. 시각은 브라우저 시간대로 보인다
  - 채우지 않는 칸: 숫자 칸의 재생수·시청자수·시청 시간·최대 동시 시청자·평균 동시 시청자·평균 시청 지속률·채팅 참여자와 표의 같은 이름 칸은 화면 구조를 그대로 둔다. 숫자 칸은 지금 모양 그대로이고, 표의 행에서는 "-"로 보인다
  - 기간 안에 방송이 없으면 표에 "라이브 방송이 없습니다."

## 하지 않는 것

- 시청 지표 값 채우기: 재생수, 시청자수, 시청 시간, 최대·평균 동시 시청자, 평균 시청 지속률, 채팅 참여자. 동시 시청자·채팅 참여자는 방송 중에만 Redis에 있고(#111) 끝난 방송의 지표는 남기지 않는다(PRD viewer "하지 않을 것" "시청자 수 기록·그래프, 끝난 방송의 지표"). 남기려면 PRD viewer 결정과 집계 회차를 바꿔야 해서 기획(P4) 대상이다. 시청자수(고유 인원)·지속률은 비로그인 시청자를 구분할 값이 없어(IP 저장 안 함, viewer V1) 그 결정도 함께 다시 봐야 한다
- 방송별 제목: 방송 기록에 제목을 남기지 않는다(PRD channel 작은 결정 "방송 제목")
- 동영상 분석(`StudioVideoAnalyticsPage`) — 다시보기 #59
- 기간별 그래프, 지난 기간과 비교
- 배포 후 측정

## 자율 루프를 멈추는 조건

- 위 "건드리는 것"에 없는 테이블·열·Redis 키·엔드포인트가 필요해진다
- 채널 조회·방송 목록의 쿼리, `ViewerCounter`·`ViewerSnapshot`, nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria

조회 API
- [ ] Given 기간 안에 시작해 끝난 방송 2개(1시간, 30분)와 첫 방송의 후원 2건(1,000·2,000포인트), When 스트리머가 그 기간으로 `GET /api/studio/analytics/live`, Then `broadcastCount` 2, `totalSeconds` 5400, `donationCount` 2, `donationPoints` 3000이다
- [ ] Given 같은 데이터, When 조회하면, Then `broadcasts`가 시작 시각 최근 순으로 2개이고 각 행의 `durationSeconds`·`donationCount`·`donationPoints`가 그 방송의 값이다(후원 없는 방송은 0, 0)
- [ ] Given 진행 중인 방송, When 조회하면, Then 그 행의 `endedAt`이 `null`이고 `durationSeconds`가 시작부터 지금까지의 초이며 `totalSeconds`에도 더해진다
- [ ] Given `from` 00:00:00(KST)에 시작한 방송, When 그 날짜를 `from`으로 조회하면, Then 목록에 있다
- [ ] Given `from` 전날 23:59:59(KST)에 시작해 기간 안에 끝난 방송, When 조회하면, Then 목록에 없다
- [ ] Given `to` 다음 날 00:00:00(KST)에 시작한 방송, When 조회하면, Then 목록에 없다
- [ ] Given 기간 안에 방송이 없음, When 조회하면, Then 200이고 합계가 모두 0, `broadcasts`가 `[]`다
- [ ] Given 시작일·종료일 포함 90일, When 조회하면, Then 200이다
- [ ] Given 시작일·종료일 포함 91일, When 조회하면, Then 400 `INVALID_INPUT`이다
- [ ] Given `from`이 `to`보다 늦음, When 조회하면, Then 400 `INVALID_INPUT`이다
- [ ] Given `from`이 없거나 `2026-13-01`처럼 날짜가 아님, When 조회하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 로그인하지 않음, When 조회하면, Then 401이다
- [ ] Given 일반 회원(스트리머 아님), When 조회하면, Then 403이다
- [ ] Given 스트리머 A·B가 같은 기간에 방송하고 후원을 받음, When A가 조회하면, Then B의 방송과 후원이 섞이지 않는다
- [ ] Given 데이터가 있는 docker compose DB, When 앱을 띄워 V18이 적용되면, Then 실패하지 않는다(수동 확인)

화면
- [ ] Given 라이브 분석 화면, When 처음 열면, Then 기본 기간(오늘 포함 31일)으로 한 번 요청하고 "진행한 라이브"·"라이브 시간"·"후원(총 N건, 포인트 합계)" 칸에 응답 값이 보인다
- [ ] Given 응답에 방송 2개, Then 표에 2행이 보이고, "영상" 칸에 시작~종료 일시와 길이, "후원" 칸에 건수와 포인트 합계, 나머지 칸에 "-"가 보인다
- [ ] Given 진행 중인 방송 행, Then 종료 자리에 "진행 중"이 보인다
- [ ] Given 기간을 바꿈, When 조회를 누르기 전, Then 새 요청을 보내지 않는다
- [ ] Given 기간을 바꿈, When 조회를 누르면, Then 바꾼 기간으로 요청한다
- [ ] Given 종료일, Then 시작일은 종료일 89일 전보다 앞을 고를 수 없다
- [ ] Given 응답을 받은 화면, When 다운로드를 누르면, Then 머리줄(시작, 종료, 길이, 후원 건수, 후원 합계)과 방송마다 한 줄이 있는 CSV가 만들어진다
- [ ] Given 기간 안에 방송 없음, Then 표에 "라이브 방송이 없습니다."가 보인다
- [ ] Given 라이브 분석 화면, Then 재생수·시청자수·시청 시간·최대 동시 시청자·평균 동시 시청자·평균 시청 지속률·채팅 참여자 칸과 표의 같은 이름 칸이 그대로 있다
- [ ] Given 동영상 분석 화면, When 조회를 누르면, Then 요청을 보내지 않는다(지금과 같다)

PRD: docs/result/prd/channel.md (하지 않을 것 "지난 방송의 시청자 지표·영상"), docs/result/prd/viewer.md (하지 않을 것 "시청자 수 기록·그래프, 끝난 방송의 지표")

---

## #122 채널 관리에서 소셜 링크를 등록하고 채널 페이지에 보여 준다

> 2026-12-05 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

내 채널 > 채널 관리(`/me/manage`)의 "링크 추가"는 모양만 있다. 소셜 링크(유튜브·인스타그램 등 주소)를 최대 5개 저장하고, 채널 페이지에 등록 순서대로 보인다. 1일. **자율 루프.**

**선행**: #8(채널 정보 수정), #115(태그 — 같은 저장·읽기 방식, 같은 `ChannelMapper.xml`·`ChannelResponse`·`ChannelPage`). 둘 다 머지됨

## 분류 근거

- 돈·포인트, 한 번만 처리, 동시에 바꾸거나 세는 값이 없다. 같은 스트리머가 동시에 두 번 저장하면 나중에 커밋한 목록이 남는다(태그와 같다)
- 시청자 수에 비례해 불리는 경로 중 채널 조회의 응답에 필드가 하나 늘지만, 링크는 기존 SELECT 안의 스칼라 서브쿼리로 같이 읽는다. 요청당 DB 왕복 수, nginx 캐시 키(`$uri`), 읽는 저장소가 그대로다. 방송 목록(`BroadcastListItem`)과 Redis는 건드리지 않는다
- PRD 기술 결정을 바꾸지 않는다. 장치(Redis 키, 잠금, 집계 회차, nginx 캐시, Lua)에 덧붙이지 않는다
- 새 권한 경계가 없다: 저장은 기존 `/api/studio/**` 규칙(스트리머·운영자, 약관 동의)을 그대로 쓰고 로그인한 회원의 채널에만 쓴다. 읽기는 기존 채널 조회와 같다

## 건드리는 것

- 마이그레이션 V20: 새 테이블 `channel_link`(`channel_id` → `channel` 참조, `sort_order`, `url` `VARCHAR2(300)`). 기본 키 (`channel_id`, `sort_order`). 기존 테이블은 바꾸지 않는다
- 새 엔드포인트: `PUT /api/studio/links`
- 응답 변경: `ChannelResponse`(채널 조회, 내 채널, 채널 정보·제목·카테고리·태그 수정 응답)에 `links` 추가
- 백엔드: `ChannelMapper.xml`(`columns`에 링크 서브쿼리, 링크 지우기·넣기), `ChannelMapper`, `Channel`, `ChannelResponse`, `ChannelService`·`ChannelController`, 새 `UpdateLinksRequest`
- 프론트: `ChannelManagePage.tsx`(+ `.module.css`, "소셜 링크" 줄), `ChannelPage.tsx`(+ `.module.css`), `api/channels.ts`(타입·저장 함수), 주소 규칙 검사 순수 함수
- Redis 키, nginx 설정, `SecurityConfig`, `BroadcastMapper.xml`: 바꾸지 않는다

## 이 이슈에서 정한 것

- **별도 테이블 `channel_link`**: 태그(`channel_tag`, #115)와 같은 모양. 버린 대안: `channel`에 열 하나(구분자로 이은 문자열) — 저장값 하나의 길이 상한을 열 크기로 관리해야 하고, 태그와 읽기·쓰기 방식이 갈린다
- **기존 SELECT 안에서 같이 읽는다**: `columns`에 `(SELECT LISTAGG(l.url, ' ') WITHIN GROUP (ORDER BY l.sort_order) FROM channel_link l WHERE l.channel_id = c.id)`를 더하고 `Channel`이 공백으로 나눠 배열로 만든다(태그의 `tags_csv`와 같은 방식). 버린 대안: 링크를 따로 조회 — 채널 조회의 요청당 DB 왕복이 하나 늘어 기획 조건 3에 걸린다. 버린 대안: `LEFT JOIN channel_link` — 채널 한 행이 링크 수만큼 행이 된다
- **구분자는 공백(` `)**: 아래 주소 규칙이 공백을 받지 않으므로(RFC 3986도 주소에 공백을 허용하지 않고 `%20`으로 쓴다) 저장된 어떤 주소에도 공백이 없어 나누기가 한 가지로만 된다. 버린 대안: 쉼표 — 주소의 쿼리·경로에 쉼표가 들어갈 수 있다(`?a=1,2`). 버린 대안: 줄바꿈 `CHR(10)` — 공백과 같은 이유로 쓸 수 있지만 SQL·로그에서 읽기 어렵다
- **주소 규칙**: 소문자 `http://` 또는 `https://`로 시작하고, 그 뒤에 호스트가 1자 이상(`/`·`?`·`#`이 아닌 글자) 있으며, 전체가 공백·제어문자 없는 ASCII 출력 글자(0x21~0x7E)로 된 300자 이하. `javascript:`·`data:` 같은 주소를 막아 링크를 눌러도 스크립트가 돌지 않게 한다
  - **ASCII만 받는 이유**: `LISTAGG` 결과는 `VARCHAR2` 4,000바이트를 넘으면 오류(ORA-01489)가 나고, 그러면 채널 조회 자체가 실패한다. ASCII만이면 5 × 300 + 구분자 4 = 1,504바이트로 한도 안이다. 버린 대안: 한글 주소 그대로 받기 — 글자당 최대 4바이트라 길이 상한을 190자 안쪽으로 줄여야 한다. 한글 주소는 퍼센트 인코딩해 넣는다(화면 안내 문구로 알린다)
- **개수와 지우기**: 채널당 0~5개. 지우기는 `[]`로만 한다. `links`가 없거나 `null`이면 400(태그 #115와 같다). 같은 주소를 두 번 넣는 것은 막지 않는다
- **검증과 실패 응답**: 모두 `@Valid`로 400 `INVALID_INPUT`, 메시지는 처음 걸린 필드의 메시지(`UpdateTagsRequest`와 같은 방식). 개수 "링크는 5개까지 넣을 수 있습니다", 주소 "링크는 http:// 또는 https://로 시작하는 300자 이하 주소만 넣을 수 있습니다", 누락 "링크 목록을 보내 주세요". 서버는 앞뒤 공백을 떼지 않는다(보낸 값과 저장값이 같아야 한다)
- **API**: `PUT /api/studio/links` `{links: string[]}` → 로그인한 스트리머 본인 채널의 링크를 한 트랜잭션에서 지우고 순서대로 넣는다. 태그처럼 채널 행을 먼저 잠근다. 응답은 `ChannelResponse`
- **응답**: `ChannelResponse.links: string[]`(등록 순서). 없으면 `[]`(`null` 아님)
- **채널 관리 화면**
  - "링크 추가"를 누르면 주소 입력 칸과 추가 버튼이 나온다. 추가하면 기존 링크 뒤에 붙인 목록을 바로 저장하고 응답의 `links`로 목록을 다시 그린다. 각 링크 옆 X는 그 링크를 뺀 목록을 저장한다(태그 #115와 같다)
  - 페이지 위·아래의 "저장" 버튼(이름·소개)과 따로 저장한다. 버린 대안: "저장" 버튼에 묶기 — 요청 두 개(`PUT /api/channels/{id}`, `PUT /api/studio/links`) 중 하나만 성공하는 경우를 화면이 다뤄야 한다
  - 5개가 차면 "링크 추가"를 막는다
  - 화면은 서버와 같은 주소 규칙을 먼저 검사해, 어긋나면 저장 요청을 보내지 않고 칸 아래에 이유를 보인다. 서버가 거절하면 목록은 그대로 두고 응답 `message`를 보인다. 입력의 앞뒤 공백은 화면이 떼고 검사한다
- **채널 페이지에서 보이는 자리**: 채널 소개 바로 아래 줄(소개가 없으면 그 자리). 등록 순서로, 글은 주소의 호스트 이름(앞의 `www.`는 뗀다, 예: `youtube.com`), 링크는 원래 주소다. 새 탭으로 열고 `rel="noopener noreferrer"`를 붙인다. 링크가 없으면 그 줄을 그리지 않는다. 버린 대안: 스트리머 이름 줄(아바타·팔로워 수 옆) — 팔로우·더 보기 버튼과 한 줄에 놓여 좁은 화면에서 밀린다

## 하지 않는 것

- 링크 표시 이름 직접 입력, 사이트별 아이콘(브랜드 로고)
- 링크 순서 바꾸기(끌어 옮기기). 바꾸려면 지우고 다시 넣는다
- 주소가 실제로 열리는지 확인, 링크 클릭 수
- 메인 방송 카드·방송 목록·스튜디오 방송하기에 링크 보이기
- 배포 후 측정

## 자율 루프를 멈추는 조건

- 위 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해진다
- 링크를 읽으려고 채널 조회에 쿼리가 하나 더 생기거나, 방송 목록 쿼리·`ViewerCounter`·`ViewerSnapshot`·nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(응답에 `links` 필드가 더해지는 것은 제외)

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria

저장 API
- [ ] Given 스트리머, When `PUT /api/studio/links`에 `["https://youtube.com/@a", "https://instagram.com/a"]`를 보내면, Then 200이고 이후 `GET /api/studio/channel`의 `links`가 그 순서 그대로다
- [ ] Given 링크 `["https://a.com"]`인 채널, When `["https://b.com"]`을 저장하면, Then 이후 `links`가 `["https://b.com"]`이다(덧붙지 않고 바뀐다)
- [ ] Given 링크가 있는 채널, When `[]`를 저장하면, Then 이후 `links`가 `[]`다
- [ ] Given 스트리머, When 쉼표가 든 주소 `https://a.com/?q=1,2`를 저장하면, Then 이후 `links`에 그 주소가 하나로 그대로 있다
- [ ] Given 스트리머, When 300자 주소 5개를 저장하면, Then 200이고 이후 채널 조회의 `links`에 5개가 모두 있다
- [ ] Given 스트리머, When 링크 6개를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When 301자 주소를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `javascript:alert(1)`을 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `ftp://a.com`을 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When `https://`(호스트 없음)를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When 공백이 든 `https://a.com/b c`를 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 스트리머, When 한글이 든 `https://a.com/한글`을 저장하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 링크가 있는 채널, When `{"links": null}`을 보내면, Then 400 `INVALID_INPUT`이고 저장된 링크는 그대로다
- [ ] Given 로그인하지 않음, When `PUT /api/studio/links`, Then 401이다
- [ ] Given 일반 회원(스트리머 아님), When `PUT /api/studio/links`, Then 403이다
- [ ] Given 스트리머 A·B, When A가 링크를 저장하면, Then B 채널의 `links`는 그대로다

조회 응답
- [ ] Given 링크가 있는 채널과 없는 채널, When 로그인 없이 `GET /api/channels/{id}`, Then 앞의 것은 등록 순서의 `links`, 뒤의 것은 `links: []`다
- [ ] Given 링크·태그·카테고리가 모두 있는 채널, When 채널 조회, Then `links`·`tags`·`category`가 모두 맞게 온다
- [ ] Given 데이터가 있는 docker compose DB, When 앱을 띄워 V20이 적용되면, Then 실패하지 않고 기존 채널 조회의 `links`는 `[]`다(수동 확인)

채널 관리 화면
- [ ] Given 내 채널의 링크가 2개, When 채널 관리를 열면, Then 소셜 링크 줄에 두 주소가 등록 순서로 보인다
- [ ] Given 링크 1개, When 주소를 입력하고 추가를 누르면, Then 기존 링크 뒤에 붙인 2개 목록으로 저장 요청을 보낸다
- [ ] Given 링크 2개, When 첫 링크의 X를 누르면, Then 두 번째 링크만 담아 저장 요청을 보낸다
- [ ] Given 링크 5개, Then "링크 추가"가 막혀 있다
- [ ] Given 채널 관리 화면, When `youtube.com/a`(http 없음)를 입력하고 추가를 누르면, Then 저장 요청을 보내지 않고 칸 아래에 이유가 보인다
- [ ] Given 서버가 링크 저장을 400으로 거절함, When 추가를 누르면, Then 목록은 저장 전 그대로이고 칸 아래에 응답의 `message`가 보인다
- [ ] Given 링크를 추가함, Then 이름·소개 입력 칸의 값과 "저장" 버튼 상태는 그대로다

채널 페이지
- [ ] Given 링크 `["https://www.youtube.com/@a", "https://instagram.com/a"]`인 채널, When 채널 페이지를 열면, Then 채널 소개 아래에 "youtube.com", "instagram.com"이 그 순서로 보이고 각각 원래 주소로 새 탭에서 열리는 링크다
- [ ] Given 링크가 없는 채널, When 채널 페이지를 열면, Then 링크 줄이 보이지 않는다

PRD: docs/result/prd/channel.md

---

# 이슈 목록 — 시청자 활동·방송 목록 (viewer)

> 상태: **확정, GitHub 등록 완료** (2026-11-26) — #37~#42, 라벨 `viewer`. #107은 2026-12-03에 더했다(V1 세는 규칙 변경). #111은 2026-12-03에 #53·#54를 합쳐 더했다(스튜디오 지표).
> 근거: `docs/result/spec-fixed.md` 7절·9절(방송 목록), `docs/result/prd/viewer.md`(V1·V2), `docs/spikes/infra-validation.md` 4절
> 번호는 GitHub 번호와 같다(마지막 이슈·PR이 #36).

| # | 제목 | 도메인 | 선행 | 크기 |
| --- | --- | --- | --- | --- |
| 37 | 채널을 팔로우하고 채널 페이지에서 팔로워 수를 본다 | viewer | #12 | 1일 |
| 38 | 팔로잉 화면에서 팔로우한 채널을 방송 중 먼저 본다 | viewer | #37 | 반나절 |
| 39 | 채널 페이지에서 동시 시청자 수를 본다 | viewer | #11, #12 | 1일 |
| 40 | 한 곳(IP)에서 시청을 많이 열어도 5개까지만 센다 | viewer | #39 | 반나절 |
| 41 | 메인 화면에서 방송 중 목록을 시청자 수 순으로 본다 | viewer | #39 | 1일 |
| 42 | 시청자 수 집계와 방송 목록을 규모별로 잰다 | viewer | #40, #41 | 반나절 |
| 107 | 시청자 수는 영상을 받아 가는 세션만 센다 | viewer | #40, #41 | 1일 |
| 111 | 스튜디오 방송하기에서 송출 상태와 동시·최고·평균 시청자·채팅 참여자를 본다 | viewer | #107, #67 | 1일 |
| 121 | 스튜디오에서 팔로워 목록을 최근 팔로우 순으로 보고 닉네임으로 찾는다 | viewer | #37, #38 | 1일 |
| 123 | 방송이 끝날 때 최고·평균 동시 시청자와 채팅 참여자를 남겨 라이브 분석에 보인다 | viewer | #111, #120 | 1일 |

---

## #37 채널을 팔로우하고 채널 페이지에서 팔로워 수를 본다

회원이 채널 페이지에서 팔로우·팔로우 취소를 하고, 채널의 팔로워 수를 본다. 지금 모양만 있는 팔로우 버튼과 "팔로워 0명"을 실제로 동작하게 한다. 1일.

**선행**: #12

## 이 이슈에서 정한 것

- 저장: 새 테이블 `follow(member_id, channel_id, created_at)`, 기본 키(member_id, channel_id), `channel_id` 색인, 회원·채널 외래 키. `channel.follower_count`(기본 0) 열 추가. 마이그레이션 V9 하나로
- 팔로워 수: 팔로우가 실제로 새로 들어갔을 때만 `follower_count = follower_count + 1`, 취소가 실제로 지웠을 때만 `- 1`을 같은 트랜잭션에서 한다(읽고 더해 쓰지 않는다)
- API: `PUT /api/channels/{id}/follow`(팔로우), `DELETE` 같은 주소(취소) — 둘 다 멱등, 204. `GET /api/channels/{id}/follow` → `{following}`. 자기 채널 400(`CANNOT_FOLLOW_OWN_CHANNEL`), 없는 채널 404(`CHANNEL_NOT_FOUND`), 비로그인 401
- 채널 조회(`GET /api/channels/{id}`) 응답에 `followerCount`. 내가 팔로우했는지는 넣지 않는다(nginx가 `$uri`로 1초 캐시한다 — 넣으면 남의 값이 보인다)
- 화면: 팔로우 버튼은 "팔로우"/"팔로잉"으로 바뀐다. 내 채널에서는 버튼이 없다. 비로그인이 누르면 로그인 화면. 채널 조회가 1초 캐시라, 응답 뒤 팔로워 수는 화면에서 바로 고쳐 보인다
- 동시성: 숫자 열 방어를 넣기 전에 동시 팔로우로 숫자가 어긋나는 것을 먼저 재현해 기록한다(`defect-repro`)

## Acceptance Criteria
- [ ] Given 다른 채널을 팔로우하지 않은 회원, When 팔로우하면, Then 204이고 팔로우 여부는 `following: true`, 채널 조회의 `followerCount`가 1 늘어난다
- [ ] Given 이미 팔로우한 회원, When 다시 팔로우하면, Then 204이고 `followerCount`는 그대로, `follow` 행은 하나다
- [ ] Given 팔로우한 회원, When 팔로우를 취소하면, Then 204이고 `following: false`, `followerCount`가 1 줄어든다
- [ ] Given 팔로우하지 않은 회원, When 취소하면, Then 204이고 `followerCount`는 그대로다(0 아래로 내려가지 않는다)
- [ ] Given 스트리머, When 자기 채널을 팔로우하면, Then 400(`CANNOT_FOLLOW_OWN_CHANNEL`)이고 아무것도 저장되지 않는다
- [ ] Given 없는 채널, When 팔로우하면, Then 404(`CHANNEL_NOT_FOUND`)다
- [ ] Given 비로그인, When 팔로우·취소·팔로우 여부 API를 부르면, Then 401이다
- [ ] Given 회원 20명이 같은 채널을 동시에 팔로우하고 그중 10명이 동시에 취소하면, Then `followerCount`는 `follow` 행 수(10)와 같다
- [ ] Given 한 회원이 같은 채널에 팔로우·취소를 동시에 여러 번 보내면, Then 끝난 뒤 `followerCount`는 그 채널의 `follow` 행 수와 같다
- [ ] Given 채널 페이지, When 회원이 "팔로우"를 누르면, Then 버튼이 "팔로잉"이 되고 "팔로워 N명"이 1 늘어나며, 다시 누르면 되돌아간다
- [ ] Given 내 채널 페이지, Then 팔로우 버튼이 없다
- [ ] Given 비로그인, When 채널 페이지에서 "팔로우"를 누르면, Then 로그인 화면으로 간다

PRD: docs/result/prd/viewer.md

---

## #38 팔로잉 화면에서 팔로우한 채널을 방송 중 먼저 본다

사이드바 "팔로잉"을 누르면 내가 팔로우한 채널 목록 화면이 열린다. 방송 중인 채널이 먼저, 그다음 오프라인 채널. 반나절.

**선행**: #37

## 이 이슈에서 정한 것

- API: `GET /api/me/following?offset=` → `{items: [{channelId, name, live, title}], hasMore}`. 20개씩. 내 것만 본다(다른 회원을 고르는 값이 없다)
- 순서: 방송 중 먼저, 각 묶음 안에서는 팔로우한 시각 최근 순. SQL 한 번(진행 중 여부는 `ChannelMapper.xml`의 `EXISTS` 식 그대로)
- 화면: `/following`. 사이드바 "팔로잉"(지금 모양만)이 이 화면으로 간다. 비로그인은 로그인 화면으로. "더 보기"로 20개씩 이어 붙인다

## Acceptance Criteria
- [ ] Given X·Y·Z 순서로 팔로우했고 Y만 방송 중, When 팔로잉을 보면, Then Y, Z, X 순이다
- [ ] Given 21개 채널을 팔로우, When 처음 보면, Then 20개와 `hasMore: true`, 다음 요청(`offset=20`)에서 1개와 `hasMore: false`다
- [ ] Given 팔로우한 채널이 없음, When 팔로잉 화면을 열면, Then "팔로우한 채널이 없습니다"가 보인다
- [ ] Given 비로그인, When 팔로잉 API를 부르면, Then 401이고, 사이드바 "팔로잉"을 누르면 로그인 화면으로 간다
- [ ] Given 팔로잉 화면, When 채널을 누르면, Then 그 채널 페이지로 간다. 방송 중인 채널에는 방송 중 표시와 방송 제목이 보인다

PRD: docs/result/prd/viewer.md

---

## #39 채널 페이지에서 동시 시청자 수를 본다

MediaMTX 시청 세션을 5초마다 모아 채널별 동시 시청자 수를 세고, 채널 페이지(방송 화면)에 보여 준다. 1일.

**선행**: #11, #12

## 이 이슈에서 정한 것

- 집계: Spring이 5초마다 `GET /v3/hlssessions/list`를 마지막 페이지까지 읽어 `live/{채널ID}`별 세션 수를 센다. 진행 중 방송이 없는 경로는 버린다. 세션에서는 `path`·`remoteAddr`만 읽고, 주소는 저장·로그하지 않는다
- 서버 2대: Redis 잠금(`SET NX`, 4초 만료)을 잡은 서버만 그 회차를 센다
- 판(스냅샷): 회차마다 `viewers:{판}:count`(방송ID → 수)를 쓰고, 다 쓴 다음 `viewers:current`를 새 판 번호로 바꾼다. 판은 2분 뒤 만료. 진행 중 방송은 0명이어도 넣는다
- 채널 조회 응답에 `viewerCount`: 지금 판의 값. 방송 중이 아니거나 판이 없으면 0
- MediaMTX 호출이 실패하면 그 회차는 건너뛰고(이전 판 유지) 실패만 남긴다. 회차마다 걸린 시간을 로그로 남긴다
- 화면: 방송 중이면 "N명 시청 중". 채널 조회를 이미 폴링하므로 그 값으로 갱신한다
- 테스트 설정은 주기 작업을 끈다(`app.scheduling.enabled=false`) — 집계 함수를 직접 부른다

## Acceptance Criteria
- [ ] Given 방송 중 채널 A에 세션 3개, B에 1개, 방송 중이 아닌 경로 C에 2개, When 집계하면, Then 판에 A=3, B=1이고 C는 없다
- [ ] Given 방송 중이고 세션이 없는 채널 D, When 집계하면, Then 판에 D=0이다
- [ ] Given 세션 목록이 여러 페이지, When 집계하면, Then 모든 페이지의 세션을 센다
- [ ] Given 집계가 끝남, When 채널 A를 조회하면, Then `viewerCount`가 3이다. 방송 중이 아닌 채널은 0이다
- [ ] Given 집계 객체 두 개(서버 2대)가 같은 회차에 동시에 돌면, Then MediaMTX 세션 목록은 한 번만 읽힌다
- [ ] Given 잠금을 잡은 쪽이 멈춰 잠금이 만료됨, When 다음 회차, Then 다른 쪽이 집계한다
- [ ] Given MediaMTX 호출이 실패, When 집계하면, Then 예외가 밖으로 나가지 않고 이전 판의 값이 그대로 보인다
- [ ] Given 판이 2분 넘게 새로 만들어지지 않음, When 채널을 조회하면, Then `viewerCount`는 0이다
- [ ] Given 방송 중인 채널 페이지, Then "N명 시청 중"이 보이고, 오프라인이면 보이지 않는다
- [ ] Given 로컬 도커에서 실제 시청, When 방송 화면을 열면 10초 안에 1 늘고, 닫으면 1분 안에 1 준다(수동 확인, 시각을 기록한다)

PRD: docs/result/prd/viewer.md

---

## #40 한 곳(IP)에서 시청을 많이 열어도 5개까지만 센다

시청자 수 부풀리기를 막는다. 같은 IP에서 같은 방송을 보는 세션은 5개까지만 센다. 그러려면 MediaMTX가 nginx 뒤에서도 진짜 시청자 주소를 봐야 한다. 반나절.

**선행**: #39

## 이 이슈에서 정한 것

- nginx `/hls/`가 `X-Forwarded-For`를 넘긴다(앞단 `real_ip` 설정으로 고친 진짜 주소)
- MediaMTX `hlsTrustedProxies`에 nginx가 있는 도커 대역을 넣는다(1.21.4에 있는 설정 — 바이너리에서 확인했다)
- 집계: (IP, 경로)마다 최대 5세션. 한도는 설정값(`app.viewer.max-sessions-per-ip`, 기본 5)
- 지금(설정 전)은 모든 세션이 nginx 내부 주소로 보인다(스파이크 4절). 설정 뒤 진짜 주소가 보이는지를 먼저 확인하고, 안 보이면 이 이슈를 멈추고 이유를 남긴다

## Acceptance Criteria
- [ ] Given 같은 IP의 세션 8개와 다른 IP의 세션 2개가 채널 A에, When 집계하면, Then A=7이다
- [ ] Given 같은 IP가 A에 5개, B에 5개, When 집계하면, Then A=5, B=5다(경로마다 센다)
- [ ] Given 로컬 도커에서 nginx를 거쳐 시청, When 세션 목록을 보면, Then `remoteAddr`가 nginx 내부 주소가 아니라 요청한 쪽 주소다(수동 확인, 결과를 기록한다)
- [ ] Given 집계, Then 로그·Redis 어디에도 시청자 IP가 남지 않는다

PRD: docs/result/prd/viewer.md

---

## #41 메인 화면에서 방송 중 목록을 시청자 수 순으로 본다

메인 화면에 지금 방송 중인 방송을 시청자 수가 많은 순으로 20개씩 보여 준다. 순위는 #39의 집계가 판마다 만든다. 1일.

**선행**: #39

## 이 이슈에서 정한 것

- 판에 순위를 더한다: `viewers:{판}:rank`(순위 집합 — 값 `{역순 시작 시각}:{방송ID}`, 점수 시청자 수). `count`와 `rank`를 다 쓴 다음 `viewers:current`를 바꾼다
- API: `GET /api/broadcasts?snapshot=&offset=` → `{snapshot, items: [{broadcastId, channelId, channelName, title, viewerCount, startedAt}], hasMore}`. 첫 요청은 지금 판, "더 보기"는 같은 판. 20개의 제목·채널 이름은 DB에서 한 번에 읽고 끝난 방송은 거른다
- 판이 만료된 `snapshot`으로 물으면 지금 판의 첫 묶음을 준다(화면은 목록을 새로 그린다)
- 집계가 멈춤(지금 판이 없거나 2분 넘음): DB의 진행 중 방송을 시작 순으로, `viewerCount` 없이, `snapshot: null`
- nginx: `snapshot` 없는 첫 묶음 요청만 1초 캐시(회원마다 다른 값이 없다)
- 화면: 메인(`/`)에 카드 목록 — 썸네일 자리(기본 이미지, 썸네일은 아직 없다), 방송 제목, 채널 이름, 시청자 수. 카드를 누르면 채널 페이지. "더 보기"로 이어 붙인다

## Acceptance Criteria
- [ ] Given 방송 세 개의 시청자 9, 5, 5(5명인 X가 Y보다 먼저 시작), When 목록을 보면, Then 9명, X, Y 순이다
- [ ] Given 시청자 0명인 방송, When 목록을 보면, Then 목록에 있다(맨 뒤)
- [ ] Given 방송 25개, When 처음 보면, Then 20개와 `hasMore: true`와 판 번호, 같은 판으로 다음 묶음에서 5개와 `hasMore: false`다
- [ ] Given 첫 묶음을 받은 뒤 새 판에서 순위가 바뀜, When 같은 판으로 다음 묶음을 받으면, Then 두 묶음 사이에 겹치거나 빠진 방송이 없다
- [ ] Given 판에는 있지만 그 뒤 끝난 방송, When 목록을 보면, Then 그 방송은 빠진다
- [ ] Given 만료된 판 번호, When 다음 묶음을 물으면, Then 지금 판의 첫 묶음과 새 판 번호가 온다
- [ ] Given 집계가 멈춰 판이 2분 넘음, When 목록을 보면, Then 진행 중 방송이 시작 순으로 오고 `viewerCount`가 없다
- [ ] Given 메인 화면, Then 카드마다 기본 썸네일·방송 제목·채널 이름·시청자 수가 보이고, 누르면 채널 페이지로 간다
- [ ] Given 방송 중인 방송이 없음, When 메인 화면을 열면, Then "지금 방송 중인 채널이 없습니다"가 보인다
- [ ] Given nginx, When `snapshot` 없는 목록을 1초 안에 두 번 요청하면, Then 두 번째는 캐시에서 온다(`X-Cache-Status: HIT`). `snapshot`이 있는 요청은 캐시하지 않는다

PRD: docs/result/prd/viewer.md

---

## #42 시청자 수 집계와 방송 목록을 규모별로 잰다

로컬 한 PC에서 PRD viewer V1·V2의 집계와 Redis 판 구조를 확인한다. 진행 중 방송 1,000개와 가짜 MediaMTX 시청 세션 10,000개를 준비하고, 앱 스케줄러를 약 3분 돌려 두 인스턴스의 집계 로그와 Redis 메모리를 수집한다.

목록 API p95는 로컬 절대 지연의 신뢰도가 낮고 첫 묶음이 nginx 캐시를 거치므로 배포 후 재측정으로 옮긴다.

**선행**: #40, #41

### 측정 설계

- 단계: 배포 전 구조 확인
- 검증할 결정: viewer V1의 주기 집계와 V2의 Redis 판 저장
- 결과별 행동: 통과는 기록 후 종료, 집계 초과는 집계 주기 연장을 다음 조치로 기록, 메모리 초과는 판 수·키별 크기와 원인을 기록, 판정 불가는 원인과 얻지 못한 값을 기록하고 종료
- 시간 상한: 30분(스택 기동 포함), 누적 45분을 넘으면 중단

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 집계 1회: 방송 1,000개·시청 세션 10,000개에서 5,000ms 이하
- Redis 메모리: 살아 있는 판 전체(최대 약 24판)의 `rank`·`count` 키 합계 10,000,000바이트 이하

## Acceptance Criteria
- [ ] 정상 스케줄러를 약 3분 돌리는 동안 두 앱 인스턴스의 모든 집계 회차에서 방송 수·세션 수·`elapsedMs`를 수집하고 합격 기준과 비교한다.
- [ ] 판이 쌓이면 살아 있는 판 수, `rank`·`count` 키별 `MEMORY USAGE`와 합계를 기록하고 합격 기준과 비교한다. Redis `used_memory`도 참고값으로 기록한다.
- [ ] 시나리오, 도구 버전, 대상 커밋, 원시 자료와 결과 판정을 `perf/issue-42/`에 남긴다. 기준 초과나 판정 불가의 원인을 기록한다.

## 측정과 종료

- 회원·채널·진행 중 방송은 각각 1,000개씩 스택당 한 번 적재한다. 가짜 MediaMTX는 세션 10,000개를 100건씩 100페이지로 제공하고 방송 1,000개를 `available`로 응답한다.
- 단일 실행기가 적재, 대기, 로그·메모리 수집과 판정표 출력을 수행하며 `perf-guard lint`를 통과해야 한다. 기동을 포함한 시간 예산은 30분이다. 누적 45분을 넘으면 남은 측정을 멈추고 원인과 얻지 못한 값을 적는다.
- `perf/issue-42/README.md` 한 쪽에 목적, 환경, 조건, 결과표, 측정 유효성·제품 기준·AC 충족 판정, 해당 결과에 따른 행동, 한계를 적는다.
- 두 기준을 통과하면 결과를 남기고 이슈를 닫는다. 집계가 기준을 넘으면 관측값과 원인 근거, 다음 조치인 집계 주기 늘리기(PRD viewer V1)를 적고 닫는다. 메모리가 기준을 넘으면 판 수·키별 크기·원인을 적고 닫는다. 판정 불가면 도구·환경 문제의 원인을 적고 닫는다.
- 후속 이슈가 필요하면 본문 첫 줄에 `ADR 변경: 없음`을 쓰고 `backlog` 라벨을 붙인다. 빌드 순서 문서의 「배포 후 재측정」에만 기록한다.

PRD: docs/result/prd/viewer.md

---

## #107 시청자 수는 영상을 받아 가는 세션만 센다

MediaMTX 시청 세션 수 대신, 지난 집계보다 `outboundBytes`가 늘어난 세션만 센다. 새로고침하면 한 사람이 잠깐 2명으로 세지고 나간 사람이 35~40초 뒤에야 빠지던 것을 고친다. 하트비트는 쓰지 않는다(서버 요청이 시청자 수에 비례하지 않게). 1일.

**선행**: #40, #41

## 먼저 확인할 것 (구현 전, 결과를 이슈에 남긴다)

- 로컬 도커에서 방송 화면을 열어 두고 세션 목록을 4초 간격으로 여러 번 읽어, 보고 있는 세션의 `outboundBytes`가 매번 늘어나는지 본다. `infra/mediamtx/mediamtx.yml`은 `hlsVariant: lowLatency`이고 조각·부분 길이는 기본값이다(그 값은 확인 안 함). 집계 간격이 4~5초이므로 이 구간마다 늘어야 한다. 늘지 않는 구간이 있으면 이슈를 멈추고 이유를 남긴다
- 일시정지한 탭의 `outboundBytes`가 늘어나는지 본다. 지금 플레이어(`LivePlayer.tsx`)는 `video.pause()`만 부르고 hls.js 로딩은 멈추지 않는다. 늘면 일시정지 때 `hls.stopLoad()`, 다시 재생할 때 `hls.startLoad()`를 부르게 한다(이 이슈 범위)

## 이 이슈에서 정한 것

- 세는 규칙: 지난 집계 때 저장한 그 세션의 `outboundBytes`보다 지금 값이 크면 센다. 지난 값이 없는 세션(처음 보는 세션)도 센다. 같으면 세지 않는다
- 지난 값: Redis 해시 `viewers:bytes`(세션 id → `outboundBytes`). 회차마다 이번 목록의 세션을 전부(늘지 않은 세션 포함) 임시 키 `viewers:bytes:{판}`에 쓰고 `RENAME`으로 바꾼다. 세션이 하나도 없으면 `viewers:bytes`를 지운다. 만료 2분(판과 같다). 키 이름은 `ViewerSnapshot` 한 곳에 둔다
- `viewers:bytes`가 없으면(첫 회차, 집계가 2분 넘게 멈춘 뒤) 모든 세션을 처음 보는 세션으로 센다
- 순서: 늘어난 세션만 고른 **다음** (IP, 경로)마다 최대 5세션(#40 한도 `app.viewer.max-sessions-per-ip` 그대로)
- `MediaMtxClient.HlsSession`은 `id`·`path`·`remoteAddr`·`outboundBytes`만 읽는다. 주소는 저장·로그하지 않는다. `viewers:bytes`에는 세션 id와 바이트 수만 넣는다
- MediaMTX 호출이 실패한 회차는 지금처럼 판도 `viewers:bytes`도 쓰지 않는다. 다음 회차는 마지막으로 성공한 회차의 값과 비교한다

## Acceptance Criteria
- [ ] Given 지난 집계에 세션 s1(바이트 1,000)이 있었고 지금 s1은 1,000 그대로, 같은 IP에 새 세션 s2가 생김(새로고침 — 이전 세션이 남은 채 새 세션 생성), When 집계하면, Then 그 채널은 1명이다
- [ ] Given 지난 집계에 있던 세션의 바이트가 이번에 늘지 않음(나간 시청자), When 집계하면, Then 그 세션은 세지 않는다 — 나간 뒤 바이트가 늘지 않은 첫 집계(10초 안)에서 빠진다
- [ ] Given 바이트가 늘어난 세션과 처음 보는 세션, When 집계하면, Then 둘 다 센다
- [ ] Given 집계 객체 두 개(서버 2대)가 회차를 번갈아 맡음, When 같은 세션 목록 흐름으로 집계하면, Then 매 회차 결과가 한 대가 계속 센 것과 같다(지난 값을 Redis에서 이어받는다)
- [ ] Given 지난 집계에 있었고 이번 목록에서 사라진 세션, When 집계하면, Then `viewers:bytes`에 남지 않는다
- [ ] Given `viewers:bytes`가 없음, When 집계하면, Then 모든 세션을 처음 보는 세션으로 센다
- [ ] Given MediaMTX 호출이 한 회차 실패, When 다음 회차에 바이트가 늘어난 세션으로 집계하면, Then 그 세션을 센다(0으로 떨어지지 않는다)
- [ ] Given 채널 A에 같은 IP의 바이트가 늘어난 세션 6개와 늘지 않은 세션 3개, When 집계하면, Then A=5다(늘어난 세션만 고른 다음 IP당 5)
- [ ] Given 집계, Then 로그·Redis 어디에도 시청자 IP가 남지 않는다
- [ ] Given 로컬 도커에서 실제 시청, When 방송 화면을 새로고침하면 10초 안에 1명으로 돌아오고, 닫으면 10초 안에 1 준다(수동 확인, 시각을 기록한다)
- [ ] Given 로컬 도커에서 실제 시청, When 일시정지하면 10초 안에 1 줄고, 다시 재생하면 10초 안에 다시 센다(수동 확인, 결과를 기록한다)

PRD: docs/result/prd/viewer.md (V1, 2026-12-03 변경)

---

## #111 스튜디오 방송하기에서 송출 상태와 동시·최고·평균 시청자·채팅 참여자를 본다

스튜디오 > 방송하기의 스트림 상태(방송 시간·해상도·비트레이트)와 실시간 통계(동시·최고·평균 동시 시청자, 채팅 참여자)를 실제 값으로 채운다. 지금은 모두 `-`로 고정돼 있다. #53·#54를 합친 이슈다. 1일. **자율 루프.**

**선행**: #107(같은 집계 코드 `ViewerCounter`·`ViewerSnapshot`·`MediaMtxClient`를 고친다. 머지됨), #67(스튜디오 채팅)

## 먼저 확인한 것

- MediaMTX 1.21.4 `GET /v3/paths/list`(로컬 데모 방송 3개, 2026-12-03): `tracks2[].codecProps`에 영상 `width`·`height`(1280·720)가 있고, 경로마다 누적 `inboundBytes`가 있다. **FPS는 응답 어디에도 없다** → FPS 칸은 이 이슈에서 다루지 않고 `-`로 둔다

## 이 이슈에서 정한 것

- **API 하나**: `GET /api/studio/broadcast/stats` → 방송 중이면 `{startedAt, width, height, bitrateKbps, viewers, peakViewers, averageViewers, chatParticipants}`, 오프라인이면 `null`. 아직 한 번도 집계되지 않은 값은 `null`(칸에 `-`). 방송하기 화면이 5초마다 다시 읽는다(후원수 #79와 같은 주기)
- **방송 시간**: `broadcast.started_at`을 내려 주고 화면이 1초마다 `HH:MM:SS`로 센다
- **해상도·비트레이트는 3초 집계 회차에서 읽는다**: `ViewerCounter.aggregate()`가 시청 세션 목록과 함께 `/v3/paths/list`를 한 번 더 부른다. 스튜디오 화면은 Redis만 읽고 MediaMTX를 부르지 않는다(화면을 여러 개 띄워도 MediaMTX 호출 수는 그대로). 비트레이트 = (이번 `inboundBytes` − 지난 회차 `inboundBytes`) × 8 ÷ 두 회차 사이 시간, kbps 정수. 지난 값이 없으면 `null`. 경로 목록 호출이 실패하면 시청자 수 집계는 그대로 하고 해상도·비트레이트만 지난 값을 둔다
- **최고·평균 동시 시청자도 같은 회차에서 쌓는다**: 판 공개(`write`)가 성공한 회차에만 방송마다 `peak = max(peak, 이번 수)`, `sum += 이번 수`, `samples += 1`. 평균 = `sum ÷ samples` 반올림 정수. 방송 시작 뒤 0명이던 회차도 평균에 들어간다
- **저장**: Redis 해시 `broadcast:stats:{방송ID}`(`peak`·`sum`·`samples`·`width`·`height`·`inboundBytes`·`sampledAt`·`bitrateKbps`). 회차마다 만료 24시간을 다시 건다. 방송이 끝나도 DB에 남기지 않는다(지난 방송 지표를 보는 화면이 없다). 키 이름은 `ViewerSnapshot` 한 곳에 둔다
- **채팅 참여자** = 이번 방송에서 메시지를 한 번이라도 보낸 회원 수(스트리머 포함). 보내기 Lua 스크립트가 통과한 메시지마다 Redis 집합 `chat:participants:{채널ID}`에 회원 ID를 `SADD`, 수는 `SCARD`. 방송 시작·종료 때 `chat:live:{채널ID}`와 함께 지운다(`BroadcastService`)
- 동시 시청자는 지금 판의 값(`ViewerCountReader`) 그대로

## Acceptance Criteria
- [ ] Given 방송 중인 내 채널, When stats를 읽으면, Then `startedAt`이 진행 중 방송의 시작 시각이다
- [ ] Given 오프라인, When stats를 읽으면, Then `null`이고 화면의 모든 칸이 `-`다
- [ ] Given 경로 목록의 영상 트랙이 1280×720, When 집계 후 읽으면, Then `width=1280`, `height=720`이다
- [ ] Given 두 회차 사이(3초)에 `inboundBytes`가 750,000 늘어남, When 읽으면, Then `bitrateKbps=2000`이다
- [ ] Given 첫 회차라 지난 `inboundBytes`가 없음, When 읽으면, Then `bitrateKbps`는 `null`이다
- [ ] Given 경로 목록 호출만 실패한 회차, When 집계하면, Then 시청자 수는 갱신되고 해상도·비트레이트는 지난 값 그대로다
- [ ] Given 회차별 시청자 수 3, 7, 5, When 읽으면, Then `viewers=5`, `peakViewers=7`, `averageViewers=5`다
- [ ] Given 판 공개에 실패한 회차(잠금을 놓침), When 집계하면, Then 최고·평균에 반영하지 않는다
- [ ] Given 회원 A가 메시지 3개, 회원 B가 1개를 보냄, When 읽으면, Then `chatParticipants=2`다
- [ ] Given 지난 방송에서 채팅한 회원, When 새 방송이 시작되면, Then `chatParticipants`가 0부터 센다
- [ ] Given 다른 사람의 채널, Then 자기 채널 값만 읽는다(스튜디오 API, 로그인한 스트리머 본인)
- [ ] Given 방송하기 화면에서 정보 보기를 켬, When 집계가 바뀌면, Then 5초 안에 칸 값이 바뀌고 방송 시간은 1초마다 오른다. FPS 칸은 `-` 그대로다

PRD: docs/result/prd/viewer.md, docs/result/prd/channel.md

---

## #121 스튜디오에서 팔로워 목록을 최근 팔로우 순으로 보고 닉네임으로 찾는다

> 2026-12-05 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

스튜디오 > 시청자 관리 > 팔로워(`/studio/viewers/followers`)는 팔로워 수만 실제 값이고, 목록과 닉네임 검색은 "팔로워 목록은 준비 중입니다"로 비어 있다. 내 채널 팔로워의 닉네임과 팔로우한 날짜를 최근 팔로우 순으로 20개씩 보고, 닉네임 일부로 찾는다. 1일. **자율 루프.**

**선행**: #37(팔로우), #38(팔로잉 목록 — 같은 페이지 방식). 둘 다 머지됨. #56을 이 이슈로 대신한다.

## 분류 근거

- 돈·포인트, 한 번만 처리, 동시에 바꾸거나 세는 값이 없다. 팔로우·팔로워 수 규칙(#37)은 그대로이고 읽기만 더한다
- 스트리머 한 명이 자기 스튜디오에서 여는 화면이라 시청자 수에 비례해 불리는 경로(채널 조회, 방송 목록, 채팅 전달, 집계 회차)가 아니다. 그 경로의 쿼리·캐시 키·읽는 저장소는 그대로다
- PRD viewer "하지 않을 것"의 "내 채널의 팔로워 목록 — 수만 보인다"를 "스트리머는 자기 채널 팔로워의 닉네임·팔로우 날짜를 본다"로 바꾼다(2026-12-05 사용자 결정). 기술 결정 V1·V2와 작은 결정(팔로우 저장·팔로워 수)은 바꾸지 않는다
- 새 권한 경계가 없다: 기존 `/api/studio/**` 규칙(스트리머·운영자, 약관 동의)을 그대로 쓰고, 로그인한 회원의 채널 팔로워만 읽는다. 응답에는 닉네임과 팔로우 날짜만 담고 회원 ID·이메일은 담지 않는다

## 건드리는 것

- 마이그레이션 V19: 색인 `idx_follow_channel_created` ON `follow(channel_id, created_at, member_id)`를 만들고, 앞 열이 같은 기존 `idx_follow_channel(channel_id)`를 지운다. 테이블·열은 바꾸지 않는다. 색인 추가·삭제는 index-measurement 절차를 따른다(마이그레이션을 쓰기 전에 지금 색인으로 목록 쿼리의 실행 계획을 `DBMS_XPLAN`으로 남기고, 바꾼 뒤 같은 쿼리의 계획과 비교한다)
- 새 엔드포인트: `GET /api/studio/followers?offset=0&nickname=`
- 백엔드: `FollowMapper.java`·`FollowMapper.xml`(팔로워 목록 SELECT), `FollowService`, 새 `StudioFollowerController`(또는 `FollowController`에 메서드 하나), 응답 record(`FollowerItem`·`FollowersResponse`), 내 채널 ID는 기존 `ChannelMapper.findByMemberId`로 찾는다
- 프론트: `StudioFollowersPage.tsx`, `api/follows.ts`(타입·조회 함수), 표 행을 그리는 데 필요하면 `StudioAnalytics.tsx`의 `EmptyTable` 대신 이 화면의 표
- Redis 키, nginx 설정, `SecurityConfig`: 바꾸지 않는다

## 이 이슈에서 정한 것

- **페이지: 오프셋, 20개씩**: 21개를 물어 20개를 돌려주고 21번째가 있으면 `hasMore: true`(팔로잉 목록 #38과 같다). `offset`이 음수면 400 `INVALID_INPUT`. 화면은 "더 보기"로 받은 개수를 `offset`으로 보낸다. 버린 대안: 커서(마지막 `created_at`·`member_id`) — 깊은 페이지가 빨라지지만 #38과 방식이 갈리고, 스트리머 한 명이 넘겨 보는 화면이라 깊은 페이지가 드물다
- **정렬: 팔로우 최근 순, 같은 시각이면 `member_id` 큰 순**: 오프셋으로 나눠 읽어도 순서가 매번 같아야 겹치거나 빠지지 않는다(#38과 같은 이유). 버린 대안: 닉네임 순 — 화면이 "팔로우 등록일"을 보이고, 새 팔로워를 먼저 보는 것이 이 화면의 쓰임이다
- **색인 `(channel_id, created_at, member_id)`**: 정렬 열까지 색인에 넣어 정렬 없이 색인 순서로 21개에서 멈춘다(`idx_donation_channel (channel_id, created_at, id)`와 같은 모양). 기존 `idx_follow_channel(channel_id)`는 새 색인의 앞 열과 같아 지운다. 외래 키 색인 역할은 새 색인이 맡는다. 버린 대안: `(channel_id, created_at)`만 — 같은 시각 팔로우의 순서를 정하려고 행을 더 읽는다. 버린 대안: 기존 색인을 남기기 — 팔로우·취소마다 같은 앞 열의 색인 두 개를 고친다
- **닉네임 검색: 부분 일치, 대소문자 무시**: `INSTR(LOWER(m.nickname), LOWER(#{nickname})) > 0`. `LIKE`가 아니라서 `%`·`_`를 이스케이프하지 않아도 된다(닉네임 규칙상 들어갈 수 없는 글자이기도 하다). 버린 대안: 앞부분 일치 — `member` 닉네임 유일 색인에서 출발할 수 있지만 닉네임 중간 글자로는 찾지 못한다. 부분 일치는 그 채널의 팔로워 행을 색인 순서로 훑으며 닉네임을 걸러서 비용이 그 채널 팔로워 수에 비례한다. 다시 볼 조건: 팔로워가 많은 채널에서 검색이 느리면 앞부분 일치로 바꿔 닉네임 색인에서 출발한다
- **검색어 규칙**: 화면이 앞뒤 공백을 떼고 보낸다. 없거나 빈 문자열이면 전체 목록이다. 12자(닉네임 최대 길이)를 넘으면 400 `INVALID_INPUT`. 검색 결과에도 같은 정렬·페이지 규칙을 쓴다
- **응답**: `{ items: [{ nickname, followedAt }], hasMore }`. 닉네임은 지금 닉네임(팔로우할 때의 닉네임이 아니다). `followedAt`은 시간대가 붙은 ISO 문자열(`ReceivedDonationItem`과 같다)
- **화면**
  - 표 칸: 닉네임, 팔로우 등록일(`YYYY.MM.DD`), 기간. "액션" 칸은 뺀다
  - 기간: 팔로우 등록일부터 오늘까지 날짜 수를 화면에서 계산해 "N일"로 보인다(등록일이 오늘이면 "1일"). 브라우저 날짜 기준
  - 검색: 검색 버튼이나 Enter로 요청한다. 입력할 때마다 요청하지 않는다. 검색하면 목록을 처음(`offset=0`)부터 다시 받는다
  - 빈 목록: 팔로워가 0명이면 지금처럼 "아직은 고요합니다..", 검색 결과가 없으면 "검색 결과가 없습니다."
  - 팔로워 수 줄(`followerCount`)은 지금처럼 채널 응답에서 읽는다

## 하지 않는 것

- "액션" 칸(차단, 강제 팔로우 취소 등). 화면에서 칸을 뺀다
- 닉네임 외의 검색(팔로우 날짜 범위 등), 정렬 바꾸기
- 팔로워 목록 내려받기
- 남의 채널 팔로워 목록 보기, 채널 페이지에 팔로워 목록 보이기
- 배포 후 측정

## 자율 루프를 멈추는 조건

- 위 "건드리는 것"에 없는 테이블·열·Redis 키·엔드포인트가 필요해진다
- 팔로우·취소(`FollowService.follow`·`unfollow`), 팔로워 수, 채널 조회 쿼리, nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria

조회 API
- [ ] Given 내 채널을 회원 3명이 서로 다른 시각에 팔로우함, When 스트리머가 `GET /api/studio/followers`, Then `items`가 팔로우 최근 순으로 3개이고 각각 `nickname`·`followedAt`이 있다
- [ ] Given 같은 `created_at`으로 팔로우한 두 회원, When 조회하면, Then `member_id`가 큰 회원이 먼저 온다
- [ ] Given 팔로워 21명, When `offset=0`, Then 20명과 `hasMore: true`다
- [ ] Given 팔로워 21명, When `offset=20`, Then 1명과 `hasMore: false`이고 첫 묶음과 겹치지 않는다
- [ ] Given 팔로워 20명, When `offset=0`, Then 20명과 `hasMore: false`다
- [ ] Given `offset=-1`, When 조회하면, Then 400 `INVALID_INPUT`이다
- [ ] Given 팔로워 "솔로랭크", "랭커", "Rank1", When `nickname=랭`, Then "솔로랭크"·"랭커"만 온다
- [ ] Given 팔로워 "Rank1", When `nickname=rank`, Then "Rank1"이 온다(대소문자 무시)
- [ ] Given 검색어 12자, When 조회하면, Then 200이다
- [ ] Given 검색어 13자, When 조회하면, Then 400 `INVALID_INPUT`이다
- [ ] Given `nickname=`(빈 값), When 조회하면, Then 전체 목록이 온다
- [ ] Given 팔로워가 없는 채널, When 조회하면, Then `items: []`, `hasMore: false`다
- [ ] Given 팔로우한 뒤 닉네임을 바꾼 회원, When 조회하면, Then 바꾼 닉네임이 보인다
- [ ] Given 응답, Then 항목에 `nickname`·`followedAt` 말고 회원 ID·이메일이 없다
- [ ] Given 로그인하지 않음, When 조회하면, Then 401이다
- [ ] Given 일반 회원(스트리머 아님), When 조회하면, Then 403이다
- [ ] Given 스트리머 A·B와 B만 팔로우한 회원, When A가 조회하면, Then 그 회원이 A의 목록에 없다
- [ ] Given 데이터가 있는 docker compose DB, When 앱을 띄워 V19가 적용되면, Then 실패하지 않고 팔로우·취소와 팔로워 수가 그대로 동작한다(수동 확인)

화면
- [ ] Given 팔로워가 있는 채널, When 팔로워 화면을 열면, Then 표에 닉네임·팔로우 등록일·기간 칸이 있고 "액션" 칸이 없다
- [ ] Given 오늘 팔로우한 회원, Then 기간 칸에 "1일"이 보인다
- [ ] Given `hasMore: true`, When "더 보기"를 누르면, Then 받은 개수를 `offset`으로 다음 묶음을 요청해 아래에 붙인다
- [ ] Given 닉네임 칸에 " 랭 "을 입력함, When 검색을 누르면, Then `nickname=랭`, `offset=0`으로 요청한다
- [ ] Given 닉네임 칸에 입력 중, When 검색을 누르기 전, Then 요청을 보내지 않는다
- [ ] Given 검색 결과가 없음, Then "검색 결과가 없습니다."가 보인다
- [ ] Given 팔로워가 0명, Then "아직은 고요합니다.."가 보인다

PRD: docs/result/prd/viewer.md (작은 결정 "팔로우 저장", 하지 않을 것 "내 채널의 팔로워 목록")

---

## #123 방송이 끝날 때 최고·평균 동시 시청자와 채팅 참여자를 남겨 라이브 분석에 보인다

> 2026-12-05 사용자 요청으로 추가했다(가벼운 이슈, CLAUDE.md "새 기능" 기준). 본문·AC는 GitHub 이슈와 같다.

경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)

방송하기 화면(#111)이 방송 중에 보이는 최고·평균 동시 시청자와 채팅 참여자 수는 Redis에만 있고, 방송이 끝나면 남지 않는다. 방송이 끝날 때 이 세 값을 그 방송의 `broadcast` 행에 한 번 저장하고, 라이브 분석(#120)의 최대·평균 동시 시청자, 시청 시간, 채팅 참여자 칸을 채운다. 1일. **승인 루프.**

**선행**: #111(방송 지표, 머지됨), #120(라이브 분석 조회·화면, 아직 머지 전). #120이 머지되기 전이면 `feat/channel/issue-120`에서 브랜치를 딴다

## 분류 근거

- 돈·포인트, 한 번만 처리돼야 하는 요청이 없다
- 동시에 바꾸거나 세는 규칙을 새로 만들지 않는다. 값은 #111이 이미 쌓는 것(`broadcast:stats:{방송ID}`의 `peak`·`sum`·`samples`, `chat:participants:{채널ID}`)을 읽기만 한다. 서버 2대가 같은 방송을 동시에 끝내도 기존 조건부 UPDATE(`ended_at IS NULL`) 한 문장에 같이 써서 한 번만 들어간다
- 시청자 수에 비례해 불리는 경로(채널 조회, 방송 목록, 채팅 전달, 3초 집계 회차)는 그대로다. 바뀌는 곳은 방송 종료 처리(방송 하나에 한 번)와 스튜디오 라이브 분석(스트리머 한 명)이다. 집계 회차의 Redis 키·왕복·만료는 바꾸지 않는다
- PRD viewer "하지 않을 것"의 "시청자 수 기록·그래프, 끝난 방송의 지표" 줄을 이 범위에 맞게 고친다(2026-12-05 사용자 결정). 기술 결정 V1·V2는 그대로다
- **루프가 `승인`인 이유**: 방송 종료 처리(`BroadcastService.end`)는 MediaMTX 훅과 1분 대조가 같이 쓰는 함수(PRD channel C2)이고, PRD viewer V1이 정한 Redis 지표 키를 새 자리에서 읽는다. PRD가 정한 장치에 덧붙이는 일이라 사람이 게이트를 본다

## 건드리는 것

- 마이그레이션 V21(#120 V18, #121 V19, #122 V20 다음): `broadcast`에 `peak_viewers`, `average_viewers`, `chat_participants`(모두 `NUMBER`, NULL 허용) 추가. 기존 행은 NULL로 남는다(기본값 없음, 값을 채우지 않는다)
- 엔드포인트: 새 것 없음. `GET /api/studio/analytics/live`(#120) 응답에 필드 추가
- Redis 키: 새 것 없음. 기존 `broadcast:stats:{방송ID}`, `chat:live:{채널ID}`, `chat:participants:{채널ID}`를 종료 처리에서 읽는다(쓰기·만료는 바꾸지 않는다)
- 백엔드: `BroadcastService`(`end`), `BroadcastMapper.java`·`BroadcastMapper.xml`(`endLive`가 지표를 같이 쓰게, #120의 분석 SELECT에 세 열 추가), `ViewerSnapshot`(방송 ID로 `peak`·`sum`·`samples`를 읽는 메서드 — 기존 `readStats`와 같은 계산), #120의 `StudioLiveAnalyticsService`·응답 record
- 프론트: `StudioLiveAnalyticsPage.tsx`(숫자 칸·표 칸), #120의 CSV 함수, `api/liveAnalytics.ts`(타입)
- 고치지 않는 것: `ViewerCounter`, `ViewerSnapshot`의 `PUBLISH`·`READ_STATS` 스크립트, `ChatService`의 보내기 스크립트, `StudioBroadcastPage`, nginx 설정

## 이 이슈에서 정한 것

- **종료할 때 한 번 저장한다**: `end(channelId)`가 진행 중 방송 ID를 찾고, 그 방송의 지표와 채팅 참여자 수를 Redis에서 읽은 뒤, `UPDATE broadcast SET ended_at = SYSTIMESTAMP, peak_viewers = …, average_viewers = …, chat_participants = … WHERE id = #{broadcastId} AND ended_at IS NULL`로 끝낸다. 버린 대안: 3초 회차마다 DB에 쓰기 — 집계 회차에 진행 중 방송 수만큼 DB 쓰기가 생겨 기획 조건 3이다
- **`broadcast` 열로 둔다**: 방송 한 번에 값 한 벌이다. 버린 대안: 별도 테이블 `broadcast_stats` — 1:1이라 조인만 늘고, 분석 SELECT가 `broadcast`를 이미 읽는다
- **채팅 참여자는 채팅을 닫기 전에 읽는다**: `chat:participants:{채널ID}`는 종료 처리의 `END_CHAT`이 지운다. 그래서 `endLive` 전에 `SCARD`로 읽는다. `chat:live:{채널ID}` 값이 이 방송 ID일 때만 읽고, 다르면(Redis를 비운 뒤 등) NULL로 둔다. 버린 대안: 참여자 키를 방송 ID로 바꾸기 — 채팅 보내기 스크립트(채팅 전달 경로)를 고쳐야 한다
- **평균은 #111과 같은 계산**: `round(sum / samples)`(`ViewerSnapshot.readStats`와 같다). 최고는 `peak`. 지표 해시가 없으면(이 기능 전에 시작한 방송, Redis를 비운 뒤) 세 값 중 그 값만 NULL이다
- **시청 시간은 저장하지 않고 계산한다**: 방송 하나의 시청 시간 = 평균 동시 시청자 × 방송 길이(초). 근삿값이다. 버린 대안: `sum × 3초` — 회차 간격이 실행 시간·건너뛴 회차로 3초가 아니다
- **서버 2대·중복 종료**: 훅과 1분 대조가 같은 방송을 같이 끝내면 둘 다 값을 읽지만 `ended_at IS NULL` 조건으로 한쪽 UPDATE만 반영된다. 종료와 마지막 회차가 겹쳐 마지막 몇 초가 빠질 수 있다(무시한다)
- **분석 응답(#120에 더함)**
  - 방송 행: `peakViewers`, `averageViewers`, `watchSeconds`, `chatParticipants`. 값이 없거나 진행 중인 방송이면 `null`
  - 합계: `peakViewers`(값 있는 방송 중 최고), `averageViewers`(값 있는 방송의 시청 시간 합 ÷ 그 방송들의 길이 합, 반올림), `watchSeconds`(합), `chatParticipants`(방송별 참여자 수의 합 — 두 방송에 참여한 회원은 두 번 센다). 값 있는 방송이 없으면 `null`
- **화면(#120 화면에 더함)**
  - 숫자 칸: "시청 시간"(`HH:MM:SS`), "최대 동시 시청자", "평균 동시 시청자", "채팅 참여자"를 채운다. 합계가 `null`이면 "-". "채팅 참여자"의 괄호 비율은 총 시청자를 셀 수 없어 "-"로 둔다
  - 표: "최대 동시 시청자", "평균 동시 시청자", "총 시청 시간", "채팅 참여" 칸을 채운다. `null`이면 "-"
  - CSV에 최대 동시 시청자, 평균 동시 시청자, 시청 시간, 채팅 참여자 열을 더한다(`null`은 빈 칸)
  - 재생수·시청자수·평균 시청 지속률·평균 시청 지속 시간 칸은 #120대로 둔다

## 하지 않는 것

- 재생수, 시청자수(고유 인원), 평균 시청 지속률·지속 시간, 채팅 참여 비율 — 사람을 구분할 값이 없어(PRD viewer V1, IP 저장 안 함) 집계 회차에 새 세는 규칙이 필요하다. 기획 대상
- 진행 중인 방송의 지표를 분석 화면에 보이기(방송하기 화면 #111에서 본다)
- 이 기능 전에 끝난 방송의 값 채우기
- 회차별 시청자 수 기록·그래프
- 배포 후 측정

## 자율 루프를 멈추는 조건

(승인 루프지만 같은 기준으로 멈춘다)

- 위 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해진다
- `ViewerCounter`, 집계 회차의 Redis 스크립트·만료, 채팅 보내기 스크립트, 채널 조회·방송 목록 쿼리, nginx 설정을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(분석 응답에 필드가 더해지는 것은 제외)

ac-verifier·code-reviewer는 이 "건드리는 것"과 실제 diff를 대조한다.

## Acceptance Criteria

종료 처리
- [ ] Given 진행 중 방송의 지표 해시 `peak=12, sum=30, samples=4`와 참여자 3명, When 종료 훅이 오면, Then 그 방송 행에 `peak_viewers` 12, `average_viewers` 8, `chat_participants` 3이 저장된다
- [ ] Given 같은 상태, When 훅 없이 1분 대조가 방송을 끝내면, Then 같은 값이 저장된다
- [ ] Given 지표 해시가 없는 진행 중 방송, When 끝나면, Then 방송은 끝나고 `peak_viewers`·`average_viewers`가 NULL이다
- [ ] Given `chat:live:{채널ID}` 값이 다른 방송 ID, When 끝나면, Then `chat_participants`가 NULL이고 방송은 끝난다
- [ ] Given 종료 처리 뒤, Then `chat:participants:{채널ID}`는 지금처럼 지워져 있다
- [ ] Given 같은 방송에 종료 훅이 두 번 옴, When 두 번째 처리가 끝나면, Then 첫 번째에 저장한 값이 그대로다
- [ ] Given 서버 2대가 같은 방송을 동시에 끝냄, Then `ended_at`과 지표가 한 번만 쓰이고 예외가 나지 않는다
- [ ] Given 같은 채널이 끝난 뒤 다시 방송함, When 두 번째 방송이 끝나면, Then 첫 방송의 저장값은 그대로다
- [ ] Given 데이터가 있는 docker compose DB, When V21이 적용되면, Then 실패하지 않고 기존 방송 행의 세 열은 NULL이다(수동 확인)

분석 API
- [ ] Given 기간 안에 끝난 방송 2개(1시간·평균 10명·최고 15명·참여자 4명, 30분·평균 4명·최고 6명·참여자 2명), When 조회하면, Then 합계 `peakViewers` 15, `watchSeconds` 43200, `averageViewers` 8, `chatParticipants` 6이다
- [ ] Given 같은 데이터, Then 각 방송 행에 그 방송의 `peakViewers`·`averageViewers`·`watchSeconds`·`chatParticipants`가 있다
- [ ] Given 지표가 NULL인 방송과 값 있는 방송, When 조회하면, Then NULL인 방송 행의 지표는 `null`이고 합계는 값 있는 방송만으로 낸다
- [ ] Given 기간 안의 방송이 모두 지표 NULL이거나 진행 중, When 조회하면, Then 합계 지표 네 개가 `null`이다
- [ ] Given 스트리머 A·B, When A가 조회하면, Then B 방송의 지표가 합계에 섞이지 않는다
- [ ] Given 로그인하지 않음 / 일반 회원, When 조회하면, Then 401 / 403이다(#120과 같다)

화면
- [ ] Given 지표 합계가 있는 응답, Then "시청 시간"·"최대 동시 시청자"·"평균 동시 시청자"·"채팅 참여자" 칸에 값이 보이고, 채팅 참여자의 비율 자리는 "-"다
- [ ] Given 합계 지표가 `null`, Then 그 네 칸이 "-"다
- [ ] Given 지표가 있는 방송 행과 `null`인 행, Then 앞 행의 최대·평균 동시 시청자·총 시청 시간·채팅 참여 칸에 값이, 뒤 행에는 "-"가 보인다
- [ ] Given 다운로드를 누름, Then CSV에 최대 동시 시청자·평균 동시 시청자·시청 시간·채팅 참여자 열이 있고 `null`은 빈 칸이다
- [ ] Given 라이브 분석 화면, Then 재생수·시청자수·평균 시청 지속률 칸과 표의 재생수·총 시청자·평균 시청 지속 시간 칸은 #120과 같다

PRD: docs/result/prd/viewer.md (하지 않을 것 "시청자 수 기록·그래프, 끝난 방송의 지표", V1 지표 키), docs/result/prd/channel.md (C2 방송 종료)

---

# 헤더에서 방송과 채널을 검색한다 (#50)

> 상태: GitHub 등록 완료. #50은 묶음으로 두고 #146·#147이 모두 닫히면 닫는다.

| 순서 | 이슈 | 선행 | 도메인 | 루프 |
| --- | --- | --- | --- | --- |
| 62 | #146 헤더에서 이름으로 오프라인 채널까지 찾는다 | #8, #11, #37 | viewer | 자율 |
| 63 | #147 검색 결과에서 방송 중인 방송을 시청자 수 순으로 본다 | #146, #41 | viewer | 승인 |

#146은 기존 공개 채널 정보와 팔로워 수를 읽는다. #147은 V2의 순위 판(같은 회차의 방송 순위와 시청자 수)에 일괄 조회를 추가한다. 둘은 같은 검색 결과 화면과 공개 경로 설정을 고치므로 순서대로 진행한다.

## #146 헤더에서 이름으로 오프라인 채널까지 찾는다

비로그인 시청자도 헤더에서 채널 이름 일부를 제출해 채널을 찾고 해당 페이지로 이동한다.
한 화면의 채널 묶음과 공개 조회 API까지 다룬다. 방송 묶음은 다음 이슈에서 붙인다.

**선행**: #8, #11, #37

## 건드리는 것
- 저장 구조: 변경 없음. 기존 채널 이름·팔로워 수와 진행 중 방송 여부를 읽는다.
- API: 공개 `GET /api/search/channels?q=...&offset=0` → `{items: [{channelId, name, followerCount, live}], hasMore}`. offset은 건너뛸 건수이며 기본값은 0이다.
- 고칠 기존 파일: `SecurityConfig.java`, `ChannelMapper.java`, `ChannelMapper.xml`, `StreamerApplicationReviewIntegrationTest.java` (익명 `ChannelMapper`의 `searchChannels` 실제 매퍼 위임만), `Header.tsx`, `Header.module.css`, `Header.test.tsx`, `router.tsx`. 새 결과 화면은 `SearchPage.tsx`, 조회는 `api/search.ts`에 둔다.

## 이 이슈에서 정한 것
- 헤더 안내 문구는 지원하는 검색 대상만 표시한다. 결과 주소는 `/search?q=...`로 두고 URL에 검색어를 인코딩한다. (기획 판단)
- 결과 주소에 직접 진입해도 q가 없거나 길이가 틀리면 API를 호출하지 않고 같은 2~30자 안내를 표시한다. (기획 판단)
- V3의 LOWER와 INSTR로 이름만 검색한다. 한 번에 21건을 읽어 20건을 반환한다. 채널별 개별 조회는 하지 않는다.

## 자율 루프를 멈추는 조건
- 위 목록 밖의 저장 구조·API·기존 파일 변경이 필요하다.
- 기존 채널 상세 조회 SQL·응답, 방송 목록, 시청자 집계, Redis 키, nginx 캐시 또는 공개 검색 GET 이외의 권한을 바꿔야 한다.
- 기존 테스트의 기대값을 바꿔야 한다.

## Acceptance Criteria
- [ ] Given 비로그인 시청자, When 헤더에 `  rank  `를 입력하고 Enter 또는 검색 버튼으로 제출하면, Then 입력 중에는 요청하지 않고 `/search?q=rank`에서 첫 채널 묶음을 조회한다.
- [ ] Given 768px 미만 화면, When 검색 아이콘을 눌러 입력창을 열고 검색하면, Then 넓은 화면과 같은 결과 화면으로 이동한다.
- [ ] Given 앞뒤 공백 제거 후 빈 값·1자·31자, When 제출하면, Then 이동과 요청 없이 2~30자 안내가 보인다. API는 누락·같은 잘못된 값·음수 offset에 400 `INVALID_INPUT`, 2자·30자에 200을 준다.
- [ ] Given 오프라인 ‘MyRank’와 방송 제목만 ‘Rank’인 ‘게임방’, When `rank`로 찾으면, Then ‘MyRank’만 보이며 이름·팔로워 수·오프라인 상태가 표시된다.
- [ ] Given ‘가나다방’, ‘가%_방’, When `나다`와 `%_`로 각각 찾으면, Then 첫 검색은 전자만, 둘째는 후자만 반환한다.
- [ ] Given 일치 채널 21개, When 첫 조회 후 더 보기를 누르면, Then 팔로워 수 내림차순·동률 ID 오름차순으로 20건 뒤에 offset 20의 1건이 붙고 더 보기가 사라진다.
- [ ] Given 채널 결과, When 한 건을 누르면, Then `/channels/{channelId}`로 이동한다.
- [ ] Given 결과가 있는 화면, When 일치하지 않는 새 검색어를 제출하면, Then offset 0부터 다시 조회하고 이전 결과 없이 빈 결과 안내가 보인다.
- [ ] Given 첫 조회 또는 더 보기 실패, When 재시도를 누르면, Then 기존 항목을 유지하고 같은 검색어와 offset으로 다시 조회한다.

PRD: docs/result/prd/viewer.md

---

## #147 검색 결과에서 방송 중인 방송을 시청자 수 순으로 본다

채널 결과 위에 진행 중 방송을 메인과 같은 카드로 보여 준다.
검색한 방송의 순위와 독립적인 더 보기를 다루며 집계 쓰기와 메인 목록은 유지한다.

**선행**: #146, #41

## 건드리는 것
- 저장 구조: 변경 없음. 기존 `viewers:current`와 판별 `rank`·`count`를 읽는다. 검색어별 키는 만들지 않는다.
- API: 공개 `GET /api/search/broadcasts?q=...&cursor=...` → `{snapshot, items, hasMore, nextCursor}`. 항목은 `BroadcastListItem`과 같다.
- 고칠 기존 파일: `SecurityConfig.java`, `ViewerSnapshot.java`, `BroadcastMapper.java`, `BroadcastMapper.xml`, #146의 `SearchPage.tsx`·스타일·테스트와 `api/search.ts`, `Header.tsx`. 기존 `LiveCard`를 재사용한다.

## 이 이슈에서 정한 것
- 첫 요청은 cursor(다음 묶음을 읽기 위한 위치 값)를 생략한다. 서버가 같은 판 번호와 20번째 후보의 시청자 수·V2 순위 집합 값을 nextCursor로 넘긴다. 판이 없으면 판 번호는 null이고 시작 시각·방송 ID를 위치로 쓴다. 끝이면 nextCursor는 null이다. 잘못된 형식은 400 `INVALID_INPUT`이다. (기획 판단)
- V3의 일치 후보를 V4 순서로 정렬한다. 상세 조회 전에 21번째 후보 유무로 hasMore를 정한다. 응답의 snapshot이 바뀌면 방송 묶음만 교체한다.
- 판 번호만 있고 순위와 시청자 수가 모두 없으면 V2처럼 살아 있는 판이 없는 것으로 본다. 직후 시작한 방송도 DB 시작 순으로 표시한다. 순위가 남았는데 시청자 수 키 전체가 없거나 일괄 조회 도중 판이 만료되면 방송 묶음만 실패로 처리한다. 같은 요청에서 DB를 다시 읽지 않고 사용자가 재시도할 때 판을 다시 고른다. (기획 판단)
- 빈 결과 안내는 각 묶음에서 독립적으로 표시한다. 누적 항목과 다음 페이지가 모두 없는 묶음에만 보인다. (기획 판단)
- 헤더 안내 문구에 방송을 포함한다. 카테고리·태그·동영상 검색은 범위 밖이다.

## Acceptance Criteria
- [ ] Given 비로그인 시청자, When #146과 같은 검색어 검증을 통과해 검색하면, Then 방송 중이 채널 위에 나타나고 메인과 같은 카드를 누르면 해당 채널로 이동한다. 누락·공백·1자·31자는 API에서 400 `INVALID_INPUT`이다.
- [ ] Given 제목만·채널 이름만·둘 다 일치하는 방송과 종료된 방송, When 대소문자를 바꿔 검색하면, Then 진행 중인 세 방송이 각각 한 번만 나온다. 제목 미설정 방송은 ‘의 방송’으로도 찾을 수 있다.
- [ ] Given 전역 21위만 일치하거나 일치가 없음, When 검색하면, Then 각각 첫 화면에 1건 또는 빈 안내가 보인다. 방송 DB 조회는 각각 후보·상세 2회 또는 후보 1회다.
- [ ] Given 같은 판에 동률과 0명 방송이 있고 판 생성 뒤 새 방송이 시작됨, When 조회하면, Then 후보의 시청자 수를 일괄 조회해 0명까지 V2와 같은 순서로 표시하고 새 방송은 제외한다.
- [ ] Given 일치 방송 21개와 첫 20건을 받은 뒤 갱신된 현재 판, When 원래 판이 살아 있을 때 더 보면, Then 같은 판의 마지막 1건만 붙고 채널을 다시 읽지 않는다. 채널 더 보기도 방송을 다시 읽지 않는다.
- [ ] Given 후보 21개 중 앞 20개가 상세 조회 전에 종료됨, When 첫 페이지를 받으면, Then 추가 DB 조회나 빈 결과 안내 없이 더 보기가 남고 다음 요청으로 21번째 방송을 본다.
- [ ] Given 요청한 판이 만료됨, When 더 보면, Then 현재 판의 첫 페이지로 방송만 교체한다. 살아 있는 판이 없으면 시작 시각·ID 오름차순으로 시청자 수 없이 표시한다.
- [ ] Given 판 없이 일치 방송 21개, When 더 보면, Then 마지막 시작 시각·ID 다음 1건만 붙는다. 더 보기 전에 판이 생겼다면 그 판의 첫 페이지로 교체한다.
- [ ] Given Redis 연결 실패 또는 시간 초과, When 방송 더 보기를 재시도하면, Then 기존 두 묶음을 유지하고 같은 방송 위치만 다시 요청한다.
- [ ] Given 두 묶음에서 더 본 상태, When 새 검색어를 제출하면, Then 두 위치를 초기화하고 이전 응답이 늦게 도착해도 새 결과만 표시한다.

PRD: docs/result/prd/viewer.md

---

# #52 헤더 태그 검색과 전체 방송 필터·정렬

> 상태: GitHub 등록 완료. #150·#151은 #52의 하위 이슈다. #146·#147의 한 글자 거절 규칙은 #150부터 한 글자 허용으로 바뀐다.

## #150 헤더에서 태그로 방송을 찾고 전체 방송에서 카테고리와 태그로 거른다

비로그인 시청자도 헤더에서 한 글자 태그를 찾고 전체 방송에서 여러 태그로 좁혀 본다. 시청자순 한 가지로 끝까지 탐색한다. 승인 루프 — 공개 조회 경로를 추가하고 V4의 검색 조건과 판 단위 조회를 확장한다.

**선행**: #113, #115, #147

## 건드리는 것
- 저장 구조: 없음. 기존 채널 카테고리·태그와 V2 판을 읽는다.
- API: 공개 GET `/api/search/channels`·`/api/search/broadcasts` 검색 조건 변경, GET `/api/broadcasts/explore` 추가. V5의 `categoryId`, `tag`, `cursor`, `sort=VIEWERS_DESC`를 받는다.
- 고칠 기존 파일: `ChannelSearchService.java`, `BroadcastSearchService.java`, `BroadcastMapper.java`·XML, `SecurityConfig.java`, `api/search.ts`, `api/broadcasts.ts`, `LivesPage.tsx`, `LiveCard.tsx`, 관련 스타일과 테스트(헤더·검색 결과 포함).

## Acceptance Criteria
- [ ] Given 비로그인 시청자, When 헤더에 앞뒤 공백을 뺀 1자 또는 30자를 제출하면, Then 두 검색 API가 조회된다. 공백뿐이거나 31자면 화면은 요청을 막고 1~30자를 안내하며 두 API는 누락·공백·31자에 400 `INVALID_INPUT`을 준다.
- [ ] Given 제목·채널 이름에 ‘롤’이 포함되거나 태그가 ‘롤’인 방송, When ‘롤’을 검색하면, Then 여러 조건에 맞아도 한 번만 나오고 ‘롤토체스’ 태그만 맞는 방송은 빠진다. 채널 묶음은 이름으로만 찾는다. 영문 태그 ‘LoL’은 ‘lol’로 찾는다.
- [ ] Given 헤더 태그만 일치한 후보, When 상세 조회 전에 해당 태그를 제거하면, Then 그 방송은 빠진다. 제목도 일치했다면 한 번 남는다.
- [ ] Given 전체 방송 첫 진입, When 카테고리를 하나 선택했다가 전체로 돌리면, Then 선택 중에는 해당 카테고리만 보이고 전체에서는 미지정도 보인다. 필터 없는 시청자순은 기존 목록 API를 쓴다. 카테고리 조회만 실패하면 방송과 태그 필터를 쓰며 카테고리만 재시도할 수 있다.
- [ ] Given 게임 카테고리, When ‘롤’을 입력해 Enter를 누르고 카드 태그 ‘솔랭’을 누르면, Then 채널 이동 없이 게임 중 두 태그 모두 있는 방송만 나온다. 하나씩 해제하면 남은 조건만 적용되고 카드 본문은 채널로 이동한다.
- [ ] Given 태그 선택, When 공백을 뗀 1~15자 한글·영문·숫자 태그를 5개까지 추가하면, Then 대소문자 중복은 한 번만 센다. 빈 값·특수문자·16자·서로 다른 6개는 화면에서 선택을 보존하고 이유를 알리며 API는 400 `INVALID_INPUT`을 준다.
- [ ] Given 같은 판의 전역 21위만 필터와 일치하거나 일치가 없음, When 조회하면, Then 각각 첫 화면에 한 건 또는 빈 안내가 보인다. DB 조회는 각각 2회·1회이며 일치 후보의 시청자 수는 한 번에 읽는다.
- [ ] Given 일치 후보 21개 중 앞 20개가 상세 조회 전에 종료되거나 태그가 바뀌어 제외됨, When 더 보면, Then 빈 안내 없이 20번째 후보 다음의 한 건만 붙고 더 보기는 사라진다. 첫 요청에 상세 보충 조회는 없다.
- [ ] Given 필터 결과를 더 보는 중, When 카테고리나 태그를 바꾸면, Then 새 조건의 첫 20개부터 보이고 이전 응답은 무시한다. 조회 실패는 재시도를 제공하고 더 보기 실패는 기존 카드와 커서를 보존한다.
- [ ] Given `explore`, When 필터 없는 시청자순(정렬 생략 포함), 단일 매개변수 반복, 잘못된 카테고리 값·커서 형식·다른 조건의 커서·지원하지 않는 정렬을 요청하면, Then 각각 400 `INVALID_INPUT`이다. 존재하지 않는 양의 카테고리 ID는 200과 빈 목록이다.

PRD: docs/result/prd/viewer.md

---

## #151 전체 방송을 시청자순·시청자역순·최신순으로 본다

필터 유무에 관계없이 정렬을 고르고 같은 순서로 더 본다. 승인 루프 — V5의 순위 비교와 다음 페이지 경계를 확장한다.

**선행**: #150

## 건드리는 것
- 저장 구조: 없음. V2 판을 읽고 V5 A로 정렬한다.
- API: GET `/api/broadcasts/explore`의 `sort`에 `VIEWERS_ASC`와 `LATEST` 추가.
- 고칠 기존 파일: #150의 조건 조회 서비스·컨트롤러·커서 처리와 테스트, `api/broadcasts.ts`, `LivesPage.tsx`·스타일·테스트.

## Acceptance Criteria
- [ ] Given 시작 순서가 A(3명)·B(0명)·C(3명)인 방송, When 시청자순·시청자역순·최신순을 차례로 고르면, Then 각각 A-C-B, B-A-C, C-B-A다. 첫 진입은 시청자순이다.
- [ ] Given 시작 시각과 인원이 모두 같은 방송 21개, When 세 정렬로 필터 결과를 각각 더 보면, Then V2 동점 순서로 20개와 1개가 중복·누락 없이 보인다.
- [ ] Given 카테고리와 태그를 적용한 21개와 조건 밖의 최신 방송, When 최신순 또는 시청자역순으로 바꾸면, Then 조건을 유지하고 일치한 21개 전체에서 앞 20개를 고른다. 이전 요청의 늦은 응답은 무시한다.
- [ ] Given 필터 없는 역순·최신순, When 페이지를 요청하면, Then 조건 조회 API로 후보·상세를 최대 두 번의 DB 조회로 읽는다. 필터 없는 시청자순으로 돌아오면 기존 목록 첫 페이지를 쓴다.
- [ ] Given 첫 페이지 이후 새 판에 순위 변동과 새 방송이 있음, When 이전 판이 유효할 때 더 보면, Then 이전 판에 있던 방송만 이전 순서로 이어진다. 만료 후 더 보면 새 판 첫 페이지로 교체한다.
- [ ] Given 판 없이 시작 시각이 서로 다른 방송 21개, When 세 정렬로 더 보면, Then 인원은 숨기고 두 시청자 정렬은 먼저 시작한 순, 최신순은 늦게 시작한 순으로 20개와 1개가 보인다. 판 복구 후 더 보면 첫 페이지로 교체한다.
- [ ] Given 역순·최신순으로 더 보는 중 Redis 통신 실패, When 재시도하면, Then 기존 목록을 유지하고 같은 조건과 커서로 다시 요청해 성공한 페이지를 한 번만 붙인다.

PRD: docs/result/prd/viewer.md

---

# 이슈 목록 — 채팅 (chat)

> 상태: **확정, GitHub 등록 완료** (2026-11-30) — #63~#70, 라벨 `chat`. 모두 #48(채팅 묶음 이슈)의 하위 이슈다.
> 근거: `docs/result/spec-fixed.md` 6절(2026-11-30 확정분 포함), `docs/result/prd/chat.md`(C1·C2·C3)
> 번호는 GitHub 번호와 같다(마지막 이슈가 #62).

| # | 제목 | 도메인 | 선행 | 크기 |
| --- | --- | --- | --- | --- |
| 63 | 채널 페이지에서 채팅을 읽고, 회원은 쓴다 | chat | #12 | 1일 |
| 64 | 방송 중일 때만 채팅을 쓸 수 있다 | chat | #63, #11 | 반나절 |
| 65 | 로그인이 풀리면 채팅이 읽기 전용이 되고, 바꾼 닉네임은 다음 메시지부터 보인다 | chat | #63, #4 | 반나절 |
| 66 | 한 회원이 도배하면 넘친 메시지만 막힌다 | chat | #63 | 반나절 |
| 67 | 스트리머는 스튜디오에서도 채팅하고, 스트리머 표시가 붙는다 | chat | #63, #13 | 반나절 |
| 68 | 연결이 끊겨도 다시 붙고, 느린 연결·과한 연결은 그 연결만 끊긴다 | chat | #63 | 1일 |
| 69 | 데모 방송에 채팅 봇이 말한다 | chat | #64, #14 | 반나절 |
| 70 | 채팅 전달 지연을 규모별로 잰다 | chat | #64, #65, #66, #68 | 1일 |
| 100 | nginx가 채팅 연결 2,000을 메모리·CPU 한도 안에서 받는다 | chat | #70 | 1일 |
| 101 | 브라우저가 압축을 켠 채팅 연결에서 api 메모리·CPU를 확인한다 | chat | #70, #100 | 반나절 |
| 102 | 채팅 전달을 api 쪽에서 2000×50까지 감당한다 (조건부, C2 재검토) | chat | #100 | 1일 |

---

## #63 채널 페이지에서 채팅을 읽고, 회원은 쓴다

채널 페이지의 채팅 칸(지금 모양만)을 실제로 동작하게 한다. 비로그인은 읽기만, 회원은 쓴다. Spring 2개에 나뉘어 붙어도 같은 채팅방이면 모두 받는다. 1일 — 연결·Redis 전달·화면 중 하나라도 빠지면 보여 줄 동작이 없어 더 쪼개지 않는다.

**선행**: #12

## 이 이슈에서 정한 것

- 연결 `GET /ws/chat?channelId={채널ID}`(PRD C1). `Origin`이 허용 목록(`OriginValidationFilter`와 같은 목록)에 없으면 403, 없는 채널이면 404. 로그인 세션이 없으면 읽기 전용 연결
- 화면 → 서버 `{"text": "..."}`. 서버 → 화면 `{"type":"CHAT","nickname","text","badge":null,"sentAt"}`, 오류는 보낸 연결에만 `{"type":"ERROR","code","message"}`
- 글자: 제어 문자 → 공백, 앞뒤 공백 제거, `BreakIterator`로 1~200자. 아니면 `INVALID_MESSAGE`
- 전달(PRD C2): 받은 서버는 `chat:{채널ID}`에 발행만 하고, 구독으로 돌아온 메시지를 자기 연결 전부에 쓴다. 서버별 채팅방 연결 수가 0→1이면 구독, 1→0이면 해지(채팅방별 잠금 안에서)
- 닉네임은 `member:nickname:{회원ID}`에서 읽고, 없으면 DB에서 읽어 채운다(PRD C3). 닉네임 변경 때 키를 고치는 것은 #65
- 방송 중 확인은 #64, 도배 제한은 #66이 붙인다. 이 이슈만 머지된 동안에는 오프라인 채널에도 써진다
- 화면: `useChat(channelId)` 훅이 연결·받기·보내기를 맡는다. 채팅 목록은 최근 200개만 들고 있는다. 비로그인은 입력창 대신 "로그인하고 채팅에 참여하세요"(누르면 로그인 화면). 후원 버튼은 그대로 모양만(#49)

## Acceptance Criteria
- [ ] Given 허용 목록에 없는 `Origin`, When 채팅에 연결하면, Then 403이고 연결되지 않는다
- [ ] Given 없는 채널 ID, When 연결하면, Then 404다
- [ ] Given 비로그인 연결, When 메시지를 보내면, Then 그 연결에만 `ERROR`(`LOGIN_REQUIRED`)가 오고 아무에게도 전달되지 않는다
- [ ] Given 같은 채널에 회원 A(서버 1)와 비로그인 B(서버 2)가 연결, When A가 "안녕"을 보내면, Then A와 B 모두 `type: CHAT`, A의 닉네임, `text: "안녕"`, `badge: null`을 받는다
- [ ] Given 채널 1과 채널 2에 각각 연결, When 채널 1에 보내면, Then 채널 2 연결은 아무것도 받지 않는다
- [ ] Given 회원, When `"  안\n녕  "`을 보내면, Then `"안 녕"`으로 전달된다
- [ ] Given 회원, When 공백만 보내거나 보이는 글자 201자를 보내면, Then `ERROR`(`INVALID_MESSAGE`)이고 전달되지 않는다. 👍 200개는 전달된다
- [ ] Given 한 서버에서 채널 1 연결 50개가 동시에 붙었다 떨어지기를 반복한 뒤 하나만 남음, When 다른 서버에서 채널 1에 보내면, Then 남은 연결이 받는다(구독이 빠지지 않는다)
- [ ] Given 한 서버의 채널 1 연결이 모두 떨어짐, Then 그 서버는 `chat:1`을 구독하지 않는다
- [ ] Given 비로그인으로 연 채널 페이지, Then 입력창 대신 "로그인하고 채팅에 참여하세요"가 보이고, 누르면 로그인 화면으로 간다
- [ ] Given 회원으로 연 채널 페이지, When 입력하고 Enter를 누르면, Then 입력창이 비고 채팅 목록 맨 아래에 내 메시지가 보인다

PRD: docs/result/prd/chat.md

---

## #64 방송 중일 때만 채팅을 쓸 수 있다

방송이 끝나면 보내기가 거부되고 "방송이 종료되었습니다"가 본인에게만 보인다. 연결은 끊지 않고, 같은 채널이 다시 방송하면 그 연결로 이어서 쓴다. 반나절.

**선행**: #63, #11

## 이 이슈에서 정한 것

- 방송 중 표시 키 `chat:live:{채널ID}`(PRD C3): `BroadcastService`가 방송을 시작할 때(새로 넣었든 이미 진행 중이든) 쓰고, 끝낼 때 지운다. 1분 대조(`reconcile`)가 DB 기준으로 키를 맞춘다. 그 자리에 "채팅이 읽는다" 주석
- 보내기 확인에서 키가 없으면 `ERROR`(`BROADCAST_ENDED`, "방송이 종료되었습니다")
- 화면은 `ERROR` 안내를 채팅 목록에 본인에게만 한 줄로 보인다(입력창은 그대로 둔다)

## Acceptance Criteria
- [ ] Given 오프라인 채널에 연결한 회원, When 보내면, Then 그 연결에만 `ERROR`(`BROADCAST_ENDED`, "방송이 종료되었습니다")이고 아무에게도 전달되지 않는다
- [ ] Given 방송 중 채널에 연결한 회원, When 종료 훅 뒤에 보내면, Then `BROADCAST_ENDED`이고 연결은 열려 있다
- [ ] Given 그 연결, When 같은 채널의 시작 훅이 온 뒤 보내면, Then 같은 연결로 보낸 메시지가 전달된다
- [ ] Given DB에는 진행 중 방송이 없는데 `chat:live:{채널ID}`가 남아 있음, When 대조가 돌면, Then 키가 지워진다
- [ ] Given DB에는 진행 중 방송이 있는데 키가 없음, When 대조가 돌면, Then 키가 생긴다
- [ ] Given 방송이 끝난 채널 페이지, When 회원이 보내면, Then 채팅 목록에 "방송이 종료되었습니다"가 본인에게만 보인다

PRD: docs/result/prd/chat.md

---

## #65 로그인이 풀리면 채팅이 읽기 전용이 되고, 바꾼 닉네임은 다음 메시지부터 보인다

로그아웃·비밀번호 변경으로 세션이 지워진 뒤 열려 있던 채팅 연결로 보내면 거부되고 화면이 읽기 전용이 된다. 닉네임을 바꾸면 다시 연결하지 않아도 다음 메시지부터 새 이름이다. 반나절.

**선행**: #63, #4

## 이 이슈에서 정한 것

- 보내기 확인(PRD C3)에서 연결에 붙은 세션 ID의 `spring:session:sessions:{세션ID}`가 없으면 `ERROR`(`LOGIN_REQUIRED`). 키 이름은 Spring Session 내부 규칙이라 첫 AC가 깨짐을 잡는다
- `MemberService` 닉네임 변경이 `member:nickname:{회원ID}`를 새 값으로 쓴다. 그 자리에 "채팅이 읽는다" 주석
- 화면은 `LOGIN_REQUIRED`를 받으면 입력창을 "로그인하고 채팅에 참여하세요"로 바꾼다

## Acceptance Criteria
- [ ] Given 같은 회원이 기기 A·B에서 채팅에 연결, When A에서 비밀번호를 바꾼 뒤 B 연결로 보내면, Then B에 `LOGIN_REQUIRED`이고 전달되지 않는다. A 연결로 보낸 메시지는 전달된다
- [ ] Given 회원 연결, When 그 세션으로 로그아웃한 뒤 그 연결로 보내면, Then `LOGIN_REQUIRED`다
- [ ] Given `LOGIN_REQUIRED`를 받은 채널 페이지, Then 입력창이 "로그인하고 채팅에 참여하세요"로 바뀐다
- [ ] Given 닉네임 `시청자1`로 메시지를 보낸 회원, When 닉네임을 `시청자2`로 바꾸고 같은 연결로 보내면, Then `시청자2`로 전달된다
- [ ] Given `member:nickname:{회원ID}`가 없음, When 보내면, Then DB의 닉네임으로 전달되고 키가 채워진다

PRD: docs/result/prd/chat.md

---

## #66 한 회원이 도배하면 넘친 메시지만 막힌다

한 회원은 직전 5초 안에 5개까지 보낼 수 있다(모든 채팅방 합산). 넘친 메시지는 전달되지 않고 본인에게만 "잠시 후 다시 보내 주세요"가 보인다. 반나절.

**선행**: #63

## 이 이슈에서 정한 것

- `chat:rate:{회원ID}` 정렬 집합에 보낸 시각(밀리초)을 넣는다. 보내기 확인 Lua 안에서 "5초보다 오래된 기록 지우기 → 개수 확인 → 5개 미만이면 추가"를 한 번에 한다. 키는 10초 뒤 만료(PRD 작은 결정)
- 시각은 Redis `TIME`으로 잰다(서버 2개의 시계 차이를 피한다)
- 넘치면 `ERROR`(`RATE_LIMITED`, "잠시 후 다시 보내 주세요"). 막힌 메시지는 기록에 넣지 않는다
- 방어를 넣기 전에, 같은 회원이 서버 2개로 동시에 보내 5개보다 많이 통과하는 것을 먼저 재현해 기록한다(`defect-repro`)

## Acceptance Criteria
- [ ] Given 회원이 4초 동안 5개를 보냄, When 6번째를 보내면, Then 그 연결에만 `RATE_LIMITED`("잠시 후 다시 보내 주세요")이고 전달되지 않는다
- [ ] Given 첫 메시지를 t=0초, 다섯 번째를 t=4초에 보냄, When t=5.1초에 보내면, Then 전달된다(첫 메시지가 직전 5초에서 빠졌다)
- [ ] Given t=4.0~4.9초에 5개를 보냄, When t=5.1초에 보내면, Then 막힌다(고정 구간이 아니라 직전 5초로 센다)
- [ ] Given 같은 회원이 채널 1에 3개, 채널 2에 2개를 보냄, When 어느 채널에든 6번째를 보내면, Then 막힌다
- [ ] Given 같은 회원이 서버 2개에 걸친 연결로 10개를 동시에 보내면, Then 정확히 5개만 전달된다
- [ ] Given 회원 A가 막힌 상태, When 회원 B가 보내면, Then 전달된다
- [ ] Given 채널 페이지에서 막힘, Then 채팅 목록에 "잠시 후 다시 보내 주세요"가 본인에게만 보인다

PRD: docs/result/prd/chat.md

---

## #67 스트리머는 스튜디오에서도 채팅하고, 스트리머 표시가 붙는다

스튜디오 > 방송하기의 채팅 칸(지금 모양만)이 내 채널 채팅방에 붙는다. 스트리머가 자기 채널 채팅방에 쓴 메시지에는 스트리머 표시가 붙는다. 반나절.

**선행**: #63, #13

## 이 이슈에서 정한 것

- 연결 때 채널 주인 ID를 한 번 읽어 연결에 둔다. 보낸 회원이 주인이면 `badge: "STREAMER"`(PRD C3)
- 스튜디오 채팅 칸은 `useChat`을 그대로 쓴다. 채팅 ⋮ 메뉴와 빠른 설정은 #57이라 모양만 둔다
- 표시 모양은 `docs/design.md`의 공통 부품 규칙을 따른다

## Acceptance Criteria
- [ ] Given 스트리머가 자기 채널 채팅에 연결(채널 페이지든 스튜디오든), When 보내면, Then 모든 연결이 `badge: "STREAMER"`로 받는다
- [ ] Given 스트리머가 남의 채널 채팅에 연결, When 보내면, Then `badge: null`이다
- [ ] Given 스튜디오 방송하기를 연 스트리머, When 시청자가 채널 페이지에서 보내면, Then 스튜디오 채팅 칸에 보인다
- [ ] Given 스튜디오 채팅 칸, When 스트리머가 보내면, Then 채널 페이지 채팅에 스트리머 표시와 함께 보인다
- [ ] Given 채팅 목록, Then `STREAMER` 메시지는 닉네임 옆에 스트리머 표시가 보이고, 다른 메시지에는 없다

PRD: docs/result/prd/chat.md

---

## #68 연결이 끊겨도 다시 붙고, 느린 연결·과한 연결은 그 연결만 끊긴다

공개 서버에서 연결 하나가 다른 연결을 해치지 못하게 한다. 한 IP 10개, 받는 속도가 느린 연결은 그 연결만 끊고, 끊긴 화면은 스스로 다시 붙는다. 1일 — 서버 한도와 화면 재연결이 서로를 확인하는 짝이라 나누면 끊기는 것만 있고 다시 붙는 것이 없다.

**선행**: #63

## 이 이슈에서 정한 것

- nginx `/ws`에 `limit_conn`(IP당 10). 넘으면 429(`limit_conn_status`)
- 연결마다 `ConcurrentWebSocketSessionDecorator`: 쌓임 256KB, 한 번 보내기 5초. 넘으면 그 연결만 닫는다(PRD C1)
- 받는 메시지 하나가 4KB를 넘으면 그 연결을 닫는다
- 화면 재연결: 1초부터 두 배씩, 최대 30초, 매번 0~1초를 더한다. 다시 붙으면 1초로. 끊긴 동안 채팅 칸 위에 "다시 연결하는 중…"

## Acceptance Criteria
- [ ] Given 한 IP에서 채팅 연결 10개가 열려 있음, When 11번째를 열면, Then 429이고 앞의 10개는 그대로다
- [ ] Given 같은 채팅방에 연결 둘, 그중 하나가 받기를 멈춰 보낼 것이 256KB를 넘음, Then 멈춘 연결만 닫히고 다른 연결은 그 뒤 메시지도 받는다
- [ ] Given 연결, When 4KB를 넘는 메시지를 보내면, Then 그 연결이 닫힌다
- [ ] Given 채널 페이지, When 서버가 연결을 닫으면, Then "다시 연결하는 중…"이 보이고 1~2초 뒤 다시 연결을 시도한다
- [ ] Given 다시 연결이 계속 실패, Then 시도 간격이 2·4·8·16·30·30초(각각 +0~1초)로 는다
- [ ] Given 다시 연결 성공, Then 안내가 사라지고 다음 끊김의 첫 간격은 다시 1~2초다

PRD: docs/result/prd/chat.md

---

## #69 데모 방송에 채팅 봇이 말한다

데모 채널이 방송 중이면 5초마다 봇 메시지가 채팅에 나온다. 사람 메시지와 같은 전달 경로를 탄다. 반나절.

**선행**: #64, #14

## 이 이슈에서 정한 것

- 봇은 Spring 안의 주기 작업(5초). 서버 2개 중 Redis 잠금(`SET NX` + 4초 만료)을 잡은 한 대만 돈다(`ViewerCounter`와 같은 방식)
- 데모 채널(`channel.demo`) 중 `chat:live:{채널ID}`가 있는 채널에만 보낸다. 문장은 코드 안 목록에서 고른다
- 닉네임 `채팅봇`, `badge: "BOT"`. 보내기 확인(로그인·도배 제한)을 거치지 않고 `chat:{채널ID}`에 바로 발행한다
- 화면은 `BOT` 메시지에 봇 표시를 보인다

## Acceptance Criteria
- [ ] Given 방송 중인 데모 채널, When 봇 회차가 돌면, Then 그 채팅방 연결이 `badge: "BOT"`, 닉네임 `채팅봇`, 문장 목록 중 하나를 받는다
- [ ] Given 서버 2개가 같은 Redis로 봇 회차를 동시에 돌림, Then 데모 채팅방마다 봇 메시지는 한 번만 나간다
- [ ] Given 데모가 아닌 방송 중 채널, Then 봇 메시지가 없다
- [ ] Given 오프라인 데모 채널, Then 봇 메시지가 없다
- [ ] Given 채팅 목록, Then `BOT` 메시지는 닉네임 옆에 봇 표시가 보인다

PRD: docs/result/prd/chat.md

---

## #70 채팅 전달 지연을 규모별로 잰다

PRD 작은 결정 "측정"을 실행한다. 화면은 없고, 측정 결과가 데모다(#42와 같은 방식). 1일.

**선행**: #64, #65, #66, #68

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 한 방송에 연결 500·2,000(Spring 2개에 반씩) × 초당 메시지 10·50에서 전달 지연 p95 300ms 이하(확정 사양 6절)

## 이 이슈에서 정할 것 (측정 전에 이슈에 적고 바꾸지 않는다)

- k6가 한 PC(IP 하나)에서 연결을 수천 개 여므로 nginx IP 10개 한도에 걸린다. Spring 2개에 직접 붙을지, 측정용 nginx 설정을 따로 둘지
- 초당 50개를 도배 제한(1인 5초 5개) 안에서 보내려면 보내는 회원이 50명 이상 필요하다. 테스트 회원과 세션을 만드는 방법

## Acceptance Criteria
- [ ] Given 연결 500·2,000 × 초당 메시지 10·50의 네 조합, When k6로 각각 3분 돌리면, Then 조합마다 전달 지연 p50·p95·p99, 끊긴 연결 수, Spring·Redis CPU·메모리가 기록되고 합격 기준과 비교된다
- [ ] Given 측정, Then 받는 쪽이 `sentAt`과 받은 시각의 차이로 전달 지연을 잰다(같은 PC라 시계가 같다)
- [ ] Given 측정, Then 시나리오·도구 버전·대상 커밋·원시 결과가 저장소(`perf/`)에 남고, 기준을 넘으면 원인과 다음 조치를 적는다

PRD: docs/result/prd/chat.md

---

## #100 nginx가 채팅 연결 2,000을 메모리·CPU 한도 안에서 받는다

#70 측정에서 연결 2,000일 때 nginx가 메모리 한도(64MB)와 CPU 한도(0.25코어)에 함께 묶였다. 2000×50 2회차에 워커 3개가 OOM으로 죽어 연결 528개가 끊겼고, 2000×10 p95는 292~297ms로 기준선에 붙었다. 분석: `docs/result/scenarios/issue-70.md`의 `## 원인과 다음 조치`(PR #99).

**선행**: #70

## 확인된 것 (#70 원시 결과와 설정)

- 연결당 nginx 메모리 약 23~30KiB(500 연결에서 6.2 → 21.1MiB, 2,000 연결의 쉼 구간에서 52~56MiB). 연결 2,000은 메시지가 없어도 한도까지 8~12MiB만 남는다
- 워커가 12개다. 이미지 기본 `nginx.conf`의 `worker_processes auto`가 0.25코어 컨테이너에서도 PC 코어 수(12)를 본다. `worker_connections`는 1024
- 64m 컨테이너의 `memory.swap.max`가 64MiB라 한도에 닿으면 스왑으로 밀린다. `docker stats`에는 스왑이 보이지 않는다
- 500×50과 2000×10은 nginx CPU 평균이 23%로 같은데 p95는 105ms 대 294ms다. 2000×10에서 api CPU는 평균 16%로 여유다

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 2000×50 nginx 경유: nginx OOM 0, 끊긴 연결 0, nginx 메모리 최댓값이 한도의 70% 이하
- 2000×10 nginx 경유: 전달 지연 p95 ≤ 250ms(#70: 292~297ms)

2000×50의 p95는 기록하고 #102의 착수 조건과 비교한다(api도 한도에 닿아 nginx만으로 300ms를 맞출지 알 수 없다).

**판정 규칙 (이 측정의 예외).** 조합마다 1회 잰다. p95가 기준의 85~115%(250ms 기준이면 213~287ms)면 3회까지 채우고, 3회 모두 통과해야 합격이다. 근거: #70에서 같은 조합 3회의 p95 차이가 8% 안이었다(292~297ms, 102~110ms). load-test 절차의 "합격 쪽은 반복을 줄이지 않는다"에 대한 예외이고 이 측정에만 쓴다. OOM은 #70에서 1회차에 없고 2회차에 났으므로, 1회로 판정할 수 있게 메모리 여유(한도의 70% 이하)와 스왑 0을 함께 본다.

## 이 이슈에서 정할 것

- 워커 수와 `worker_connections`. 워커를 줄이면 `worker_connections`를 같이 올려야 한다(WebSocket 하나가 연결 2개를 쓴다. 워커 1개 × 1024면 WebSocket 512개에서 막힌다). 이미지의 `NGINX_ENTRYPOINT_WORKER_PROCESSES_AUTOTUNE`은 워커 수만 바꾸므로 main `nginx.conf`를 직접 둘지 함께 정한다
- 메모리 한도 = 기저 + 연결당 실측 × 목표 연결 × 여유. 버퍼 축소(`proxy_buffer_size` 4k → 1k)는 연결당 약 6KiB만 줄고 CPU를 더 쓰므로 먼저 하지 않는다. WebSocket은 `proxy_buffers`를 쓰지 않는다
- 스왑 허용 여부(`memswap_limit`)
- CPU 한도: 위를 바꾼 뒤에도 throttling이 남을 때만 올린다

## 측정 범위와 시간 예산

- 기준선은 #70 결과를 그대로 쓴다. 그래서 지연을 재는 방식(`perf/chat-load.js`)은 바꾸지 않는다. 바꾸면 기준선을 다시 재야 한다
- 자원 표본에 nginx cgroup 지표만 더한다: `cpu.stat`(throttled), `memory.current`, `memory.stat`(anon·sock·kernel), `memory.swap.current`, `memory.events`. 어떤 변경이 효과였는지도 이 지표로 본다. 직결 진단과 하나씩 바꿔 보는 탐색 회차는 하지 않는다
- 연결당 메모리는 판정 회차의 연결 램프(20초) 동안 3초 간격 표본으로 구한다
- 계단(포화 지점)과 연결 500 조합은 다시 재지 않는다
- 스택은 한 번 띄워 유지하고, 바뀐 이미지만 다시 빌드한다
- 조건부: 판정 회차가 생성기 지연 한도(#70 도구 확인)로 멈출 때만 지연 기록을 일부 연결 표본으로 줄인다. 그때는 2000×10을 표본 방식으로 1회 재서 #70 값과 맞는지 먼저 본다
- 예상: 스택·준비 뒤 스모크 약 1.5분 + 판정 2회 약 8.5분 ≈ 10분. 반복이 붙으면 최대 약 25분

## Acceptance Criteria

- [ ] Given 판정 회차의 연결 램프, Then 연결 수별 nginx 메모리(anon·sock·kernel)와 연결당 기울기가 기록되고, 정한 메모리 한도의 근거로 적힌다
- [ ] Given 2000×50 nginx 경유, When 판정 규칙대로 돌리면, Then nginx OOMKilled와 워커 signal 9가 0이고, 끊긴 연결이 0이며, nginx 스왑 사용이 0이고, 메모리 최댓값이 한도의 70% 이하다
- [ ] Given 2000×10 nginx 경유, When 판정 규칙대로 돌리면, Then 전달 지연 p95가 250ms 이하다
- [ ] Given 위 판정 회차, Then 측정 구간에서 nginx CPU throttled 시간이 2% 이하다
- [ ] Given 측정, Then #70과 같은 조합의 p50·p95·p99·자원 비교표가 남고, 2000×50의 p95와 api CPU가 #102의 착수 조건과 비교된다

PRD: docs/result/prd/chat.md (C2) · 설정: compose.yml, infra/nginx/nginx.conf, infra/nginx/Dockerfile

---

## #101 브라우저가 압축을 켠 채팅 연결에서 api 메모리·CPU를 확인한다

#70은 k6로 쟀고, k6 스크립트는 WebSocket 압축(permessage-deflate)을 요청하지 않았다. 브라우저는 요청하고 서버는 받아들인다. api-1에 압축을 요청하는 핸드셰이크를 보내면 `Sec-WebSocket-Extensions: permessage-deflate;client_max_window_bits=15`로 답한다(2026-12-02 확인).

Tomcat은 연결마다 압축 상태를 따로 둔다. 그래서 메시지 하나를 연결 수만큼 압축하고, 연결당 zlib 상태가 약 260KiB 생긴다(추정, 확인 안 함). 1대당 1,000 연결이면 힙(최대 308MB) 밖에 수백 MB라 api 한도 512MB를 넘을 수 있다. #70 결과는 브라우저 조건의 api 메모리·CPU를 낮게 잰 것일 수 있다.

**선행**: #70, #100(자원 표본의 cgroup 지표를 api에도 쓴다)

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 압축을 요청하는 연결로 2000×10: api OOM·재시작 0, 전달 지연 p95 ≤ 300ms(사양 6절 그대로)
- 판정 규칙은 #100과 같다: 1회 재고, p95가 기준의 85~115%(255~345ms)면 3회까지 채운다

## 이 이슈에서 정할 것

- k6 2.1.0 `k6/websockets`로 압축을 요청할 수 있는지(확인 안 함). 안 되면 요청 방법
- 탐색 결과를 보고 서버가 압축을 받지 않게 할지(채팅 메시지는 200자 이하라 압축 이득이 작다), 받되 자원 한도를 조정할지. PRD chat 작은 결정에 남긴다

## 측정 범위와 시간 예산

- 압축 요청 2000×10 탐색 1회(#70 2000×10과 비교) → 결정·반영 → 판정. 계단 없음
- 예상: 스택·준비 뒤 스모크 약 1.5분 + 탐색 약 4분 + 판정 약 4분 ≈ 10분. 반복이 붙으면 최대 약 18분

## Acceptance Criteria

- [ ] Given 압축을 요청하는 연결 2000×10, When 3분 돌리면, Then api 메모리(컨테이너 anon, 힙 밖 포함)·CPU·p95가 기록되고 #70의 2000×10과 비교된다
- [ ] Given 결정이 "압축을 받지 않음"이면, When 압축을 요청하는 핸드셰이크를 보내면, Then 응답에 permessage-deflate가 없다
- [ ] Given 결정을 반영한 뒤 압축을 요청하는 2000×10, When 판정 규칙대로 돌리면, Then api OOM·재시작이 0이고 p95가 300ms 이하다

PRD: docs/result/prd/chat.md

---

## #102 채팅 전달을 api 쪽에서 2000×50까지 감당한다 (조건부, C2 재검토)

**조건부 이슈.** #100를 마친 뒤 착수 조건으로 판단한다. 조건이 안 되면 닫는다.

**착수 조건**: #100 판정 회차에서 2000×50 p95 > 300ms이고, 그때 nginx가 정리됐는데(throttled ≤ 2%, OOM 0) api CPU 평균이 70% 이상이면 시작한다.

**먼저 정할 것(사용자 결정)**: 2000×50 p95 300ms를 합격 기준으로 유지할지, "포화 지점 기록"으로 낮출지. 낮추면 이 이슈는 api 용량 표만 남기고 닫는다.

**선행**: #100

## 배경 (#70)

- 2000×50에서 api CPU 평균 60~77%, 최대 103~109%. 전송 1건당 CPU 약 12~16µs(원시 값으로 계산한 추정) → api 1대(1코어)는 초당 약 6~8만 건 전송에서 포화한다
- JVM이 1코어로 돈다(Effective CPU Count 1, SerialGC, 최대 힙 308MB). 연결별 가상 스레드도 실제로는 한 줄로 처리된다. 비용 대부분은 연결마다 피할 수 없는 프레임 쓰기라 스레드 방식만 바꿔서는 줄지 않는다
- PRD C2의 다시 여는 조건 "한 방에 연결이 수만 개라 한 서버의 쓰기가 밀리면"은 1대당 1,000에서 이미 밀린다는 뜻이 될 수 있다. 조건 숫자를 실측 용량으로 고친다

## 이 이슈에서 정할 것

- api 대수 늘리기(코드 변경 없음, C2가 이미 지원) / 묶음 전송(한 프레임에 메시지 여러 개, 형식·프론트 변경) / api cpus 올리기 — C2를 다시 열어 비교한다
- GC 종류(SerialGC 유지 여부)

## 측정

- api 3대로 2000×50 1회: 대수에 비례해 처리량이 늘어나는지 확인
- 메시지당 팬아웃 소요 시간과 GC 로그

## Acceptance Criteria

- [ ] Given 착수 조건 충족, Then C2를 다시 열어 선택지 비교와 결정이 PRD chat에 남는다
- [ ] Given 결정을 반영한 2000×50, When #100의 판정 규칙대로 돌리면, Then p95가 300ms 이하이고 api CPU 평균이 60% 이하다
- [ ] Given 측정, Then api 1대의 초당 전송 용량이 문서에 남고, C2의 다시 여는 조건이 그 숫자로 바뀐다

PRD: docs/result/prd/chat.md (C2)

---

# 이슈 목록 — 후원 (donation)

> 상태: **확정, GitHub 등록 완료** (2026-11-30) — #72~#81, 라벨 `donation`. 모두 #49(후원 묶음 이슈)의 하위 이슈다.
> 근거: `docs/result/spec-fixed.md` 8절(2026-11-30 확정분 포함), `docs/result/prd/donation.md`(D1~D4)
> 번호는 GitHub 번호와 같다(#71은 채팅 PR이라 #72부터).

| # | 제목 | 도메인 | 선행 | 크기 | 루프 |
| --- | --- | --- | --- | --- | --- |
| 72 | 포인트를 충전하고 내 포인트에서 보유 포인트를 본다 | donation | #2 | 1일 | 승인 |
| 73 | 방송 중인 채널에 후원하면 보유 포인트가 줄고 스트리머 적립 포인트가 는다 | donation | #72, #12 | 1일 | 승인 |
| 74 | 같은 충전·후원 요청을 다시 보내도 한 번만 처리된다 | donation | #73 | 1일 | 승인 |
| 75 | 후원하면 그 방송 채팅에 후원 알림이 뜬다 | donation | #74, #66, #67 | 반나절 | 자율 |
| 76 | 충전·후원을 너무 자주 하면 잠시 막힌다 | donation | #74 | 반나절 | 자율 |
| 77 | 내 포인트에서 사용 내역과 충전 내역을 달별로 본다 | donation | #73 | 반나절 | 자율 |
| 78 | 수익 관리에서 적립 포인트와 받은 후원 내역을 본다 | donation | #73 | 반나절 | 자율 |
| 79 | 방송하기 화면에서 이번 방송의 후원수를 본다 | donation | #73, #13 | 반나절 | 자율 |
| 80 | 보유·적립 포인트가 원장과 어긋나면 경보가 남는다 | donation | #74 | 반나절 | 승인 |
| 81 | 후원 동시성·같은 요청·인기 채널 부하를 서버 2개에서 잰다 | donation | #76, #80 | 1일 | 승인 |
| 108 | 후원 알림 설정(알림 소리·TTS)을 저장하고, 오버레이는 소리를, TTS 재생 페이지는 후원 메시지를 읽는다 | donation | #75 | 1일 | 자율 |

**루프 추천.** 승인 루프(`/harness:tdd-loop`): 잔액·상한(#72·#73), 같은 요청(#74), 원장 정합성(#80), 그리고 측정 조건을 측정 전에 확인받아야 하는 측정(#81). 단계마다 사람이 시나리오·방어 전 수치·리팩토링 대상을 보고 승인한다. 자율 루프(`/harness:tdd-auto-loop`): 돈 규칙을 새로 만들지 않고 이미 정한 경로(채팅 전달, Redis 횟수 세기, 조회)를 잇는 #75~#79.

**수직 슬라이스 예외.** #80과 #81은 화면이 없다. #80은 통합 테스트 결과가, #81은 측정 결과가 데모다(#42·#70과 같은 방식).

**대비책 이슈 #97.** #81에서 인기 채널 후원이 사양 기준(한 채널 초당 500건, p95 300ms 이하)을 넘지 못해(초당 약 152건에서 멈춤) PRD D4의 대비책 B(적립 슬롯 16개로 나누기) 이슈 #97을 열었다. 승인 루프, 선행 #81.

**측정 도구 정리 이슈 #103.** #81·#97 측정 스크립트가 회차마다 회원 2,000명 로그인·충전, sqlplus 4~5번, 재현 65초 대기를 되풀이한다(#81: 회당 5~6분 중 부하 3.5분). perf-guard가 찾은 위반을 `perf/.perf-guard-allow`에 남겨 두었고, #97 측정이 끝난 뒤 고친다. 승인 루프, 선행 #97.

**후속 이슈 #104.** #97로 적립 행 잠금 대기는 사라졌지만(500/s `enq: TX` 2,748초 → 304초) 500/s p95는 5.3초로 기준을 넘지 못했다. 진단 회차에서 세션 대기의 65%가 커밋 대기(`log file sync`, 후원 1건에 커밋 2번)였다. 커밋 대기를 줄이는 이슈 #104를 열었다. 승인 루프, 선행 #97.

**후원 알림 설정 이슈 #108.** (2026-12-03) 작은 변경으로 붙인 OBS 후원 알림 오버레이와 알림 화면의 설정 칸(화면에만 있음)을 채널별 저장·알림 소리·TTS로 잇는다. 돈 규칙이나 서버 2개에 걸친 규칙이 없고 설정 저장·화면 연결이라 자율 루프, 선행 #75.

---

## #72 포인트를 충전하고 내 포인트에서 보유 포인트를 본다

내 포인트의 보유 포인트(지금 0 고정)와 충전 팝업(지금 "준비 중")을 실제로 동작하게 한다. 계정·원장 테이블이 여기서 생긴다. 1일 — 테이블·충전·화면 중 하나라도 빠지면 보여 줄 동작이 없고, 동시 충전 상한 재현이 이 이슈의 핵심이라 나누지 않는다. **승인 루프.**

**선행**: #2

## 이 이슈에서 정한 것

- 새 마이그레이션: `point_account`(`member_id`, `type` `HOLD`/`EARN`, `balance NUMBER(19)`, `(member_id, type)` 유니크), `point_ledger`(`account_id`, `transfer_id`, `kind`, `amount`, `balance_after`, `created_at`), 시퀀스 `point_transfer_seq`(PRD D3). `CHECK` 제약은 재현을 마친 뒤 **다음 번호 마이그레이션**으로 따로 넣는다(적용된 파일은 고치지 않는다)
- `GET /api/me/points` → `{balance}`. 계정 행이 없으면 0
- `POST /api/me/points/charges` `{amount}` → 201 `{amount, balance}`. 1,000~100,000, 1,000 단위가 아니면 `INVALID_INPUT`. `HOLD`를 `MERGE`로 만든 뒤 `UPDATE ... SET balance = balance + :amount WHERE ... AND balance + :amount <= 1000000 RETURNING balance`, 0행이면 409 `POINT_BALANCE_LIMIT`. 원장 `CHARGE` 한 줄(`balance_after`)을 같은 트랜잭션에(PRD D1). UPDATE에 `timeout="3"`
- `Idempotency-Key`는 #74에서 붙인다. 이 이슈만 머지된 동안 충전 두 번 누르면 두 번 들어간다
- 화면: 내 포인트가 보유 포인트를 읽는다. 충전 팝업의 충전하기가 API를 부르고, 성공하면 팝업을 닫고 보유 포인트를 고친다. 실패 문구는 사양 8절 표. 누르는 동안 버튼을 막는다
- `defect-repro`: 방어 전(읽고 Java에서 상한을 확인해 `SET balance = :new`)으로 사양 재현 기준 2를 먼저 돌려 수치를 PR 본문 표에 남긴다

## Acceptance Criteria
- [ ] Given 계정 행이 없는 회원, When 보유 포인트를 읽으면, Then `{balance: 0}`이다
- [ ] Given 보유 0인 회원, When 1,000을 충전하면, Then 201 `{amount: 1000, balance: 1000}`이고 원장에 `CHARGE` +1,000, `balance_after` 1,000 한 줄이 생긴다
- [ ] Given 회원, When 999·1,500·100,001을 충전하면, Then 각각 400 `INVALID_INPUT`이고 보유 포인트와 원장이 그대로다. 100,000은 성공한다
- [ ] Given 보유 995,000, When 10,000을 충전하면, Then 409 `POINT_BALANCE_LIMIT`이고 보유 995,000 그대로다. 5,000을 충전하면 보유 1,000,000이 된다
- [ ] Given 비로그인, When 충전하거나 보유 포인트를 읽으면, Then 401이다
- [ ] Given 방어 전 코드, 보유 990,000, When 10,000 충전 10건을 동시에 보내면(스레드 10, 동시 출발), Then 성공 수·최종 보유·원장 합이 기록되고 PR 본문 "방어 전" 칸에 남는다(1,000,000을 넘거나 원장 합과 보유가 어긋나는 것을 본다)
- [ ] Given 방어 후 코드, 같은 조건, Then 성공 정확히 1건, 나머지 9건은 `POINT_BALANCE_LIMIT`, 보유 1,000,000, 원장 합 = 보유다
- [ ] Given `CHECK` 마이그레이션 뒤, When SQL로 `HOLD` 잔액을 1,000,001이나 -1로 고치면, Then DB가 거부한다
- [ ] Given 내 포인트 화면, Then 보유 포인트가 서버 값으로 보인다
- [ ] Given 충전 팝업, When 5,000을 충전하면, Then 팝업이 닫히고 보유 포인트가 5,000 늘어 보인다
- [ ] Given 충전이 `POINT_BALANCE_LIMIT`로 거부됨, Then 팝업에 "보유 포인트는 1,000,000포인트를 넘을 수 없습니다"가 보이고 팝업은 열려 있다

PRD: docs/result/prd/donation.md

---

## #73 방송 중인 채널에 후원하면 보유 포인트가 줄고 스트리머 적립 포인트가 는다

채널 페이지의 후원 버튼(지금 "준비 중")이 후원 팝업을 열고, 후원하면 보유 포인트가 줄고 같은 양이 스트리머 적립 포인트로 들어간다. 동시 후원으로 보유 포인트가 0 밑으로 내려가는 것을 먼저 깨뜨려 재현한다. 1일 — 후원 API·팝업·버튼 상태 중 하나라도 빠지면 보여 줄 동작이 없고, 방어 전·후 재현이 이 이슈의 핵심이라 나누지 않는다. **승인 루프.**

**선행**: #72, #12

## 이 이슈에서 정한 것

- 새 마이그레이션: `donation`(`transfer_id` 유니크, `donor_member_id`, `channel_id`, `broadcast_id`, `amount`, `message`, `donor_nickname`, `created_at`) + 외래 키 색인(PRD D3·작은 결정)
- `POST /api/channels/{channelId}/donations` `{amount, message}` → 201 `{donationId, amount, balance}`
- 확인 순서(한 트랜잭션): 금액(100 이상, 100 단위)·메시지(정리 뒤 0~100자) → 채널 있음(없으면 404 `CHANNEL_NOT_FOUND`) → 내 채널 아님(`DONATION_OWN_CHANNEL`) → 진행 중 방송(DB `ended_at IS NULL`, 없으면 `DONATION_NOT_LIVE`) → 후원자 `HOLD` 조건부 차감(0행이면 `POINT_INSUFFICIENT`) → 스트리머 `EARN` `MERGE` 후 더하기 → 원장 `DONATE`·`RECEIVE` 두 줄 + `donation` 한 줄(같은 `transfer_id`, `donor_nickname`은 `member`에서 읽은 지금 닉네임)
- 잠그는 순서는 언제나 `HOLD` → `EARN`(PRD D1)
- 메시지 정리는 채팅과 같은 규칙. #63이 먼저 머지돼 있으면 그 정리 함수를 쓰고, 아니면 `common`에 만들어 #63이 같이 쓰게 한다
- 화면: `DonationModal`(충전 팝업과 같은 틀 — 보유 포인트, 후원할 포인트 + 빠른 더하기, 메시지, 후원하기). 금액 규칙은 `donationRules.ts` 순수 함수. 채팅 칸의 후원 버튼과 채팅을 접었을 때 버튼이 같은 팝업을 연다. 비로그인이면 로그인 화면, 내 채널이면 버튼 없음, 오프라인이면 버튼이 눌리지 않는다. `POINT_INSUFFICIENT`면 문구 + "충전하기"로 충전 팝업
- `defect-repro`: 방어 전 세 가지(① 읽고 계산해 `SET balance = :new` ② 읽고 확인 뒤 `SET balance = balance - :amount` ③ ①에 `synchronized`)로 사양 재현 기준 1을 먼저 돌려 수치를 PR 본문 표에 남긴다. 테스트 메서드에 `@Transactional`을 붙이지 않고, 테스트 연결 풀을 스레드 수보다 크게 둔다

## Acceptance Criteria
- [ ] Given 보유 1,000인 회원 M, 방송 중 채널 A(스트리머 S), When M이 300과 "화이팅"으로 후원하면, Then 201이고 M 보유 700, S 적립 300, 원장에 `DONATE` −300·`RECEIVE` +300이 같은 `transfer_id`로 생기고, `donation`에 M의 닉네임·"화이팅"·지금 방송 ID가 남는다
- [ ] Given 회원, When 50·150을 후원하면, Then 400 `INVALID_INPUT`이고 아무것도 바뀌지 않는다
- [ ] Given 보유 200, When 300을 후원하면, Then 409 `POINT_INSUFFICIENT`이고 보유·적립·원장이 그대로다
- [ ] Given 회원, When 메시지 `"  안\n녕  "`으로 후원하면, Then `"안 녕"`으로 남는다. 보이는 글자 101자면 400, 빈 메시지는 성공한다
- [ ] Given 오프라인 채널, When 후원하면, Then 409 `DONATION_NOT_LIVE`다. 방송 종료 훅 직후에 보내도 같다
- [ ] Given 스트리머 S, When 자기 채널에 후원하면, Then 400 `DONATION_OWN_CHANNEL`이다
- [ ] Given 없는 채널 ID, When 후원하면, Then 404다
- [ ] Given 방어 전 코드 ①·②·③ 각각, 보유 5,000, When 100 후원 100건을 동시에 보내면, Then 성공 수·최종 보유·적립·원장 합이 기록되고 PR 본문 "방어 전" 칸에 남는다
- [ ] Given 방어 후 코드, 같은 조건, Then 성공 정확히 50건, 나머지 50건은 `POINT_INSUFFICIENT`, 보유 0, 적립 5,000, 원장 합 = 보유·적립이다
- [ ] Given 서로 다른 회원 50명이 같은 채널에 100씩 동시에 후원, Then 50건 모두 성공하고 적립 5,000이며 데드락 오류가 없다
- [ ] Given 비로그인으로 연 방송 중 채널 페이지, When 후원 버튼을 누르면, Then 로그인 화면으로 간다
- [ ] Given 내 채널 페이지, Then 후원 버튼이 없다. Given 오프라인 채널 페이지, Then 후원 버튼이 눌리지 않는다
- [ ] Given 후원 팝업, When 보유보다 큰 금액을 입력하면, Then "보유 포인트가 부족합니다"와 "충전하기"가 보이고, 누르면 충전 팝업이 열린다
- [ ] Given 후원 팝업, When 후원이 성공하면, Then 팝업이 닫힌다

PRD: docs/result/prd/donation.md

---

## #74 같은 충전·후원 요청을 다시 보내도 한 번만 처리된다

충전하기·후원하기를 두 번 누르거나 응답이 늦어 다시 보내도 한 번만 처리되고, 다시 온 요청에는 처음 결과를 그대로 돌려준다. 1일 — 서버 판별(선점·재생·만료·지우기)과 화면의 키·재전송이 서로를 확인하는 짝이라 나누지 않는다. **승인 루프.**

**선행**: #73

## 이 이슈에서 정한 것

- 새 마이그레이션: `point_request`(`member_id`, `request_key`, `kind`, `fingerprint`, `status`, `lease_until`, `response_status`, `response_body`, `created_at`, `(member_id, request_key)` 유니크, `created_at` 색인)(PRD D2)
- 충전·후원 POST에 `Idempotency-Key` 필수. 없거나 UUID가 아니면 400 `POINT_REQUEST_KEY_REQUIRED`
- 순서: 선점(짧은 트랜잭션, `PROCESSING`, 만료 30초) → 본 처리(돈 이동 + `DONE`·응답을 한 트랜잭션) → 업무 오류면 실패 응답을 짧은 트랜잭션으로 `DONE` 저장. 그 밖의 예외는 저장하지 않는다. 선점·본 처리·실패 저장은 서로 다른 클래스(표준 4절)
- 선점이 유니크 위반이면: 지문이 다르면 422 `POINT_REQUEST_KEY_REUSED`, `DONE`이면 저장한 상태 코드·본문 재생, 만료 전 `PROCESSING`이면 409 `POINT_REQUEST_IN_PROGRESS` + `Retry-After: 1`, 만료 뒤면 조건부 UPDATE로 넘겨받아 처리
- 지문 = 경로 + 정규화한 본문(필드 순서 고정, 메시지는 정리 뒤)의 SHA-256
- 지우기: 1시간마다 Redis 잠금을 잡은 한 대만, `created_at < 지금 − 24시간`을 1,000행씩
- 화면: 누를 때 UUID를 만들고 성공하거나 저장된 실패를 받을 때까지 그 키를 쓴다. 5초 안에 응답이 없거나 네트워크 오류면 같은 키로 2번까지 다시, 409면 `Retry-After`만큼 기다렸다 같은 키로
- `defect-repro`: 방어 전(키를 받지만 "조회해서 없으면 처리")으로 사양 재현 기준 3·4를 먼저 돌려 수치를 PR 본문 표에 남긴다

## Acceptance Criteria
- [ ] Given 회원, When 키 없이 또는 UUID가 아닌 키로 충전·후원하면, Then 400 `POINT_REQUEST_KEY_REQUIRED`이고 아무것도 바뀌지 않는다
- [ ] Given 키 K로 1,000 충전이 성공함, When 같은 K·같은 본문으로 다시 보내면, Then 처음과 같은 201·본문이고 원장은 1줄이다
- [ ] Given 키 K로 1,000 충전이 성공함, When 같은 K로 2,000 충전을 보내면, Then 422 `POINT_REQUEST_KEY_REUSED`다
- [ ] Given 보유 0에서 키 K 후원이 `POINT_INSUFFICIENT`로 실패, When 충전한 뒤 같은 K로 다시 보내면, Then 같은 409 `POINT_INSUFFICIENT`가 재생되고 후원은 생기지 않는다
- [ ] Given 회원 A와 B, When 같은 키 문자열로 각각 충전하면, Then 둘 다 처리된다
- [ ] Given 방어 전 코드, When 같은 키 후원 100건을 동시에 보내면, Then 생긴 원장 줄 수와 응답 종류별 수가 기록되고 PR 본문 "방어 전" 칸에 남는다
- [ ] Given 방어 후 코드, 같은 조건, Then 원장 `DONATE` 1줄, 응답은 201 1건 + 409 `POINT_REQUEST_IN_PROGRESS` + 재생 201의 합이 100이다
- [ ] Given 본 처리를 일부러 2초 늦춘 서버와 1초 뒤 끊는 클라이언트, When 끊긴 뒤 같은 키로 다시 보내면, Then 원장은 1줄이고 재전송은 첫 결과를 받는다(방어 전에는 2줄 — 기록)
- [ ] Given `PROCESSING`이고 만료가 지난 기록(본 처리는 커밋되지 않음), When 같은 키로 보내면, Then 한 번 처리되고 `DONE`이 된다
- [ ] Given 24시간 지난 기록과 23시간 지난 기록, When 지우기가 돌면, Then 앞의 것만 지워진다. 서버 2개가 동시에 돌려도 한 대만 지운다
- [ ] Given 후원 팝업, When 첫 응답이 5초 안에 오지 않으면, Then 같은 키로 다시 보낸다(모의 API로 확인)
- [ ] Given 후원 성공 뒤 팝업을 다시 열어 후원하면, Then 새 키로 보낸다

PRD: docs/result/prd/donation.md

---

## #75 후원하면 그 방송 채팅에 후원 알림이 뜬다

후원이 커밋되면 그 채널 채팅방의 모든 연결(서버 2개)과 스튜디오 방송하기 채팅 칸에 후원 알림이 뜬다. 반나절. **자율 루프.**

**선행**: #74, #66, #67

## 이 이슈에서 정한 것

- 커밋 뒤(`TransactionSynchronization.afterCommit`) `chat:{채널ID}`에 `{"type":"DONATION","nickname","amount","text","badge":null,"sentAt"}`를 한 번 발행(PRD 작은 결정). 발행 실패는 경고 로그만, 후원 응답은 그대로 201
- 채팅 보내기 확인(로그인·방송 중·도배 제한)을 거치지 않는다. 같은 요청 재생은 본 처리를 다시 하지 않으므로 알림도 다시 나가지 않는다
- 화면: 채팅 목록에서 `DONATION`은 채팅과 구별되는 줄로 "{닉네임}님이 {포인트}P 후원"과 메시지(없으면 생략)를 보인다. 모양은 `docs/design.md` 공통 부품 규칙을 따른다

## Acceptance Criteria
- [ ] Given 채널 A 채팅에 서버 1·서버 2 연결, When A에 1,000과 "응원해요"로 후원하면, Then 두 연결이 `type: DONATION`, 후원자 닉네임, `amount: 1000`, `text: "응원해요"`를 받는다
- [ ] Given 같은 조건, When 후원이 `POINT_INSUFFICIENT`로 실패하면, Then 아무 연결도 받지 않는다
- [ ] Given 후원 트랜잭션이 원장 쓰기 뒤 예외로 롤백됨(테스트용 실패 주입), Then 알림이 나가지 않는다
- [ ] Given Redis 발행이 실패함, When 후원하면, Then 201이고 원장·`donation`이 남으며 경고 로그가 남는다
- [ ] Given 후원 성공 뒤 같은 키로 다시 보냄, Then 알림은 한 번만 나간다
- [ ] Given 직전 5초에 채팅 5개를 보낸 회원, When 후원하면, Then 알림이 나가고 그 회원의 `chat:rate` 기록 수는 그대로다
- [ ] Given 채널 페이지 채팅 목록, When `DONATION`을 받으면, Then "{닉네임}님이 1,000P 후원"과 메시지가 채팅과 구별되는 줄로 보인다. 메시지가 없으면 메시지 줄이 없다
- [ ] Given 스튜디오 방송하기 채팅 칸, When 시청자가 후원하면, Then 같은 후원 알림이 보인다

PRD: docs/result/prd/donation.md

---

## #76 충전·후원을 너무 자주 하면 잠시 막힌다

한 회원은 충전과 후원을 합쳐 직전 1분 동안 30회까지 할 수 있다. 넘으면 "잠시 후 다시 시도해 주세요". 반나절. **자율 루프.**

**선행**: #74

## 이 이슈에서 정한 것

- Redis 정렬 집합 `point:rate:{회원ID}`, Lua 하나로 "60초보다 오래된 기록 지우기 → 30개 미만이면 추가", 70초 만료. 시각은 Redis `TIME`(PRD 작은 결정, 채팅 #66과 같은 방식)
- 선점(#74) 뒤에 센다 — 같은 요청을 다시 보낸 것은 재생되므로 세지 않는다. 넘으면 실패 응답(429 `POINT_RATE_LIMITED`)을 그 요청의 결과로 저장한다
- Redis가 응답하지 않으면 통과시키고 경고 로그(돈의 정확성은 DB가 지킨다)
- `defect-repro`: 방어 전(개수를 읽고 30 미만이면 추가 — 두 명령)으로 서버 2개 동시 40건에서 30보다 많이 통과하는 것을 먼저 기록한다

## Acceptance Criteria
- [ ] Given 직전 1분에 충전·후원 30회, When 31번째를 보내면, Then 429 `POINT_RATE_LIMITED`("잠시 후 다시 시도해 주세요")이고 보유·원장이 그대로다
- [ ] Given 충전 20회 + 후원 10회, When 어느 쪽이든 31번째를 보내면, Then 막힌다
- [ ] Given 첫 요청을 t=0초, 30번째를 t=50초에 보냄, When t=60.1초에 보내면, Then 통과한다(직전 1분으로 센다)
- [ ] Given 30회를 채운 회원, When 이미 처리된 키로 다시 보내면, Then 429가 아니라 처음 결과가 재생된다
- [ ] Given 방어 전 코드, When 같은 회원이 40건을 동시에 보내면, Then 통과 수가 기록되고 PR 본문 "방어 전" 칸에 남는다. 방어 후 정확히 30건만 통과한다
- [ ] Given 회원 A가 막힌 상태, When 회원 B가 충전하면, Then 통과한다
- [ ] Given Redis가 멈춤, When 충전하면, Then 성공하고 경고 로그가 남는다
- [ ] Given 후원 팝업에서 막힘, Then 팝업에 "잠시 후 다시 시도해 주세요"가 보인다

PRD: docs/result/prd/donation.md

---

## #77 내 포인트에서 사용 내역과 충전 내역을 달별로 본다

내 포인트의 두 탭(지금 빈 표)이 고른 달의 내역을 최근순 20개씩 보여 준다. 반나절. **자율 루프.**

**선행**: #73

## 이 이슈에서 정한 것

- `GET /api/me/points/charges?year=&month=&beforeId=` → `{items: [{id, chargedAt, amount, balanceAfter}], hasMore}`. `GET /api/me/points/donations?...` → `{items: [{id, donatedAt, amount, channelId, channelName, message}], hasMore}`
- 달은 한국 시간 1일 0시 ~ 다음 달 1일 0시. 최근순 20개, 다음은 `beforeId`(PRD 작은 결정 — offset이면 새 줄이 맨 위에 쌓일 때 겹친다)
- 사용 내역은 내가 보낸 후원(`donation.donor_member_id`)만. 받은 적립은 수익 관리(#78)
- 색인 `point_ledger(account_id, created_at, id)`, `donation(donor_member_id, created_at, id)`는 `index-measurement` 절차로: 원장 10만 줄에서 추가 전·후 실행 계획과 실측 시간을 PR 본문에 남긴다
- 화면: 연·월 선택이 바뀌면 그 달 첫 20개. 표 아래 "더 보기"(남은 것이 있을 때만). "사용내용" 칸은 "후원"

## Acceptance Criteria
- [ ] Given 2026년 11월에 충전 3번, 10월에 1번, When 11월 충전 내역을 읽으면, Then 3건이 최근순으로 충전 포인트·충전 후 보유 포인트와 함께 온다
- [ ] Given 한국 시간 2026-11-30 23:59:59와 2026-12-01 00:00:00에 각각 충전, When 11월과 12월을 읽으면, Then 앞의 것은 11월, 뒤의 것은 12월에만 있다
- [ ] Given 한 달에 21건, When 첫 묶음을 읽으면, Then 20건·`hasMore: true`이고, 마지막 ID를 `beforeId`로 읽으면 1건·`hasMore: false`다
- [ ] Given 첫 묶음을 읽은 뒤 새 충전이 생김, When `beforeId`로 다음 묶음을 읽으면, Then 겹치거나 빠지는 줄이 없다
- [ ] Given 회원 A·B의 내역, When A가 읽으면, Then B의 것은 없다
- [ ] Given 후원도 하고 후원도 받은 스트리머, When 사용 내역을 읽으면, Then 보낸 후원만 채널 이름·메시지와 함께 온다
- [ ] Given 원장 10만 줄, Then 두 색인 추가 전·후 실행 계획과 실측 시간이 PR 본문에 있다
- [ ] Given 내 포인트 화면, When 연·월을 바꾸면, Then 그 달 내역이 보이고, 없으면 "충전 내역이 없습니다."/"사용 내역이 없습니다."가 보인다
- [ ] Given 20건 넘는 달, When "더 보기"를 누르면, Then 다음 20건이 아래에 붙는다

PRD: docs/result/prd/donation.md

---

## #78 수익 관리에서 적립 포인트와 받은 후원 내역을 본다

스튜디오 사이드바 "수익 관리"(지금 하위 메뉴 없음)에 "후원 내역"을 붙이고, 적립 포인트와 받은 후원을 달별로 보여 준다. 반나절. **자율 루프.**

**선행**: #73

## 이 이슈에서 정한 것

- 사이드바 "수익 관리" > "후원 내역"(`/studio/revenue/donations`)
- `GET /api/studio/earnings` → `{earnedPoints}`. `GET /api/studio/donations?year=&month=&beforeId=` → `{items: [{id, donatedAt, donorNickname, amount, message}], hasMore}`. 스트리머만(기존 스튜디오 권한·약관 확인을 그대로 탄다)
- 닉네임은 `donation.donor_nickname`(후원할 때의 이름)
- 색인 `donation(channel_id, created_at, id)`는 #77과 같은 절차로 전·후 실행 계획을 남긴다
- 달·묶음 규칙은 #77과 같다

## Acceptance Criteria
- [ ] Given 스트리머 S가 받은 후원 100·200·300, When 적립 포인트를 읽으면, Then 600이다
- [ ] Given 같은 조건, When 그 달 받은 후원을 읽으면, Then 3건이 최근순으로 후원자 닉네임·포인트·메시지와 함께 온다
- [ ] Given 후원 뒤 후원자가 닉네임을 바꿈, When 받은 후원을 읽으면, Then 후원할 때의 닉네임이다
- [ ] Given 다른 채널이 받은 후원, Then S의 목록에 없다
- [ ] Given 스트리머가 아닌 회원, When 두 API를 부르면, Then 403이다
- [ ] Given 한 달에 21건, Then 20건·`hasMore: true`, 다음 묶음 1건이다
- [ ] Given 스튜디오, When 사이드바 "수익 관리"를 펼치면, Then "후원 내역"이 보이고 누르면 적립 포인트와 받은 후원 표가 보인다

PRD: docs/result/prd/donation.md

---

## #79 방송하기 화면에서 이번 방송의 후원수를 본다

스튜디오 방송하기 실시간 통계의 "후원수"(지금 "-")에 지금 방송에서 받은 후원 건수와 포인트 합계를 보인다. 반나절. **자율 루프.**

**선행**: #73, #13

## 이 이슈에서 정한 것

- `GET /api/studio/broadcast/donation-summary` → 방송 중이면 `{count, points}`, 오프라인이면 `null`. `donation.broadcast_id`로 세고 더한다(색인 `donation(broadcast_id)`)
- 방송하기 화면이 5초마다 다시 읽는다(내 채널 정보와 같은 주기). 칸에는 "{건수}건 · {포인트}P", 오프라인이면 "-". "정보 보기"를 끄면 다른 칸처럼 가린다

## Acceptance Criteria
- [ ] Given 지금 방송에서 100·200·300 후원, When 읽으면, Then `{count: 3, points: 600}`이다
- [ ] Given 같은 채널의 지난 방송에서 받은 후원, Then 세지 않는다
- [ ] Given 다른 채널이 받은 후원, Then 세지 않는다
- [ ] Given 오프라인, When 읽으면, Then `null`이고 칸에 "-"가 보인다
- [ ] Given 방송하기 화면에서 정보 보기를 켬, When 후원이 들어오면, Then 5초 안에 "후원수"가 "1건 · 1,000P"처럼 바뀐다

PRD: docs/result/prd/donation.md

---

## #80 보유·적립 포인트가 원장과 어긋나면 경보가 남는다

서버가 1시간마다(움직인 계정), 하루 한 번(전체) 계정 잔액과 원장 합을 맞춰 보고 어긋나면 ERROR 로그를 남긴다. 화면은 없고 통합 테스트 결과가 데모다. 반나절. **승인 루프.**

**선행**: #74

## 이 이슈에서 정한 것

- 1시간마다: 최근 70분 안에 원장이 움직인 계정만. 하루 한 번(새벽 4시): 전체 계정. 둘 다 SQL 한 문장으로 `balance`와 `SUM(amount)`를 비교(한 문장이라 같은 시점으로 읽는다)(PRD 작은 결정)
- Redis 잠금을 잡은 한 대만(`ViewerCounter`와 같은 방식)
- 어긋나면 `POINT_LEDGER_MISMATCH accountId={} balance={} ledgerSum={}` ERROR 로그. 고치지 않는다. 회차마다 대상 계정 수·어긋난 수·남은 요청 기록 수를 INFO로
- `spring.task.scheduling.pool.size: 4`(주기 작업이 넷이 된다 — 표준 9절)

## Acceptance Criteria
- [ ] Given 충전·후원이 오간 계정들, When 대조가 돌면, Then ERROR가 없고 INFO에 대상 계정 수가 남는다
- [ ] Given SQL로 한 `HOLD` 계정의 `balance`를 100 올림(최근에 움직인 계정), When 1시간 대조가 돌면, Then 그 계정 ID와 차이 100이 ERROR로 남고 `balance`는 고쳐지지 않는다
- [ ] Given 3일 전에만 움직인 계정의 `balance`를 SQL로 바꿈, When 1시간 대조가 돌면, Then 잡지 않고, 하루 대조가 돌면 잡는다
- [ ] Given 같은 채널에 후원 100건을 동시에 보내는 중, When 대조가 함께 돌면, Then ERROR가 없다(진행 중 후원으로 오탐하지 않는다)
- [ ] Given 서버 2개가 같은 회차에 대조를 시작, Then 한 대만 돈다
- [ ] Given 원장 대조를 일부러 30초 늦춤, Then 그동안 방송 대조(1분)가 제때 돈다

PRD: docs/result/prd/donation.md

---

## #81 후원 동시성·같은 요청·인기 채널 부하를 서버 2개에서 잰다

단위 재현(#72~#74)을 compose의 Spring 2개에서 다시 확인하고, 사양 8절 성능 기준과 인기 채널 한계를 잰다. 화면은 없고 측정 결과가 데모다(#70과 같은 방식). 1일. **승인 루프.**

**선행**: #76, #80

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 한 채널에 서로 다른 회원 2,000명이 초당 100·500건 후원을 3분 동안(Spring 2개, 횟수 제한 켬): 후원 응답 p95 300ms 이하, 보유 포인트 부족 외 실패 0건, 측정 뒤 보유·적립 포인트 = 원장의 합(사양 8절)
- 사양 재현 기준 1·2·3을 Spring 2개에 나눠 보냈을 때 방어 뒤 기대와 같다

## 이 이슈에서 정할 것 (측정 전에 이슈에 적고 바꾸지 않는다)

- k6가 한 PC(IP 하나)에서 보내므로 nginx `/api/` IP 제한(초당 10)에 걸린다. Spring 2개에 직접 붙을지, 측정용 nginx 설정을 따로 둘지
- 회원 2,000명과 세션을 만들고 미리 충전하는 방법(1인 3분 최대 45건 × 금액)

## Acceptance Criteria
- [ ] Given compose의 Spring 2개, When 사양 재현 기준 1·2·3을 k6로 두 서버에 나눠 보내면, Then 결과가 방어 뒤 기대와 같고 단위 재현 표 옆에 기록된다
- [ ] Given 회원 2,000명, 한 채널, When 초당 100·500건으로 각각 3분 후원하면, Then 조합마다 p50·p95·p99, 응답 종류별 수, Spring·Oracle CPU, 행 잠금 대기(`enq: TX - row lock contention`)가 기록되고 합격 기준과 비교된다
- [ ] Given 각 측정 뒤, Then 계정별 잔액 = 원장 합을 SQL로 확인한 결과가 남는다(어긋난 계정 0)
- [ ] Given 같은 조건, When 초당 건수를 500부터 올리면, Then p95가 300ms를 넘는 지점(인기 채널 한계)이 기록된다
- [ ] Given 측정, Then 시나리오·도구 버전·대상 커밋·원시 결과가 `perf/`에 남고, 기준을 넘으면 원인과 다음 조치(PRD D4 대비책 B 이슈 열기)를 적는다

PRD: docs/result/prd/donation.md

---

## #103 후원 측정이 회차마다 다시 하던 준비를 스택당 한 번으로 줄인다

#81·#97 후원 측정 스크립트는 회차마다 처음부터 준비한다. 회원 2,000명 로그인과 충전을 k6 setup에서 매번 다시 하고, 회차 앞뒤 DB 작업(초기화·잠금 대기 앞뒤·원장 대조)마다 sqlplus를 따로 띄우고, 재현은 횟수 제한 창이 지나가기를 65초 기다린다. #81 기록으로 회당 5~6분 중 부하는 3.5분이었다.

perf-guard(load-test 스킬의 재발 방지 검사)가 이 위반들을 찾았지만, #97이 같은 스크립트로 기준선·개선본을 짝지어 재는 중이라 `perf/.perf-guard-allow`에 이유와 함께 남겨 두었다. 이 이슈에서 고치고 허용 목록에서 지운다.

**선행**: #97 (같은 파일을 쓰고 고친다. 측정 중에 바꾸면 짝 비교가 깨진다)

## 확인된 것 (허용 목록 11줄)

| 파일 | 규칙 | 지금 |
| --- | --- | --- |
| `perf/donation-load.js` | setup-login | setup에서 2,000명 로그인 + 충전을 회차마다 |
| `perf/donation-repro.js` | setup-login, setup-marker, long-wait | 재현 회원 3명 로그인·충전 + 65초 대기, setup 끝 시각을 찍지 않음 |
| `perf/donation-run.sh` | db-exec-per-run, zero-fill, errexit-subshell, global-msys-noconv, runner-guards | sqlplus 4~5번, 잠금 표본 실패를 `0,0`으로 채움(#97에서 고침), `inherit_errexit` 없음, `MSYS_NO_PATHCONV` 전역, preflight·prep-ratio를 부르지 않음 |
| `perf/donation-sql.sh` | global-msys-noconv | `MSYS_NO_PATHCONV` 전역 |
| `perf/compose.donation.yml` | fixed-image-name | nginx 이미지 이름 고정 — 다른 측정 스택(채팅)과 이미지를 덮어쓴다 |

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- perf lint 위반 0, 허용 목록에 후원 파일 줄 0
- 스모크 target 100의 회차 안 준비가 본 측정 부하(워밍업 30초 + 측정 180초 = 210초)의 20% 이하(`perf-guard prep-ratio`). #81 기록으로는 약 40~70%
- 정합성 대조(계정별 잔액 = 원장 합) 어긋난 계정 0, 재현 기대값은 #81과 같다

## 이 이슈에서 정할 것

- 회차 사이 잔액을 다시 채우는 방법: 충전 API를 회차마다 부를지, 초기화 SQL이 잔액과 원장 행을 같이 넣을지(원장 대조가 맞아야 한다). 충전 API를 빼면 충전 경로 예열이 빠지는데, 측정 구간은 후원만이라 영향이 없을 것으로 본다(확인 안 함 — 스모크에서 본다)
- 재현 회원의 로그인·준비 충전을 어디서 할지(준비 스크립트 + 그 회원의 `point:rate` 키 삭제). 대기 없이 같은 재현 조건을 만든다
- 세션 유효 기간이 측정 계획 전체보다 긴지(채팅 측정 세션은 7일)

## 측정 범위와 시간 예산

- 판정 측정은 하지 않는다. 도구가 맞는지만 스모크로 본다: target 100 1회, steps 짧게 1회, repro 1회
- 스택은 남아 있는 측정 스택을 쓴다(새로 띄우면 preflight가 이유를 묻는다)
- 이후 측정과 #81·#97 결과를 비교할 때 측정 구간(워밍업 뒤)은 같다. 준비 방식이 바뀐 것은 회차 meta에 남긴다
- 예상: 준비 약 5분 + 스모크 3회 약 10분 ≈ 15분

## Acceptance Criteria

- [ ] Given perf lint, Then 위반이 0이고 `perf/.perf-guard-allow`에 후원 파일 줄이 하나도 없다
- [ ] Given 측정 스택에서 준비 스크립트를 한 번 돌린 뒤, When `donation-run.sh`로 target 100 스모크를 돌리면, Then `prep-ratio --load-seconds 210`이 20% 이하다
- [ ] Given 같은 스모크, Then 정합성 대조의 어긋난 계정이 0이다
- [ ] Given repro 스모크, When 돌리면, Then 30초 이상 기다리지 않고 #81과 같은 재현 기대값(thresholds)을 통과한다
- [ ] Given 다른 측정 스택이 떠 있을 때, When `donation-run.sh`를 부르면, Then preflight가 k6를 띄우기 전에 멈춘다
- [ ] Given 스모크 회차 meta, Then `started`·`load_start`·`load_end`·`ended`와 바뀐 준비 방식이 남는다

절차: C:\dev-standards\skills\load-test\SKILL.md ("회차 비용", "재발 방지") · 파일: perf/donation-*.js, perf/donation-run.sh, perf/donation-sql.sh, perf/compose.donation.yml, perf/.perf-guard-allow

---

## #108 후원 알림 설정(알림 소리·TTS)을 저장하고, 오버레이는 소리를, TTS 재생 페이지는 후원 메시지를 읽는다

스튜디오 > 방송 관리 > 알림의 "후원 알림 설정"(알림 소리·TTS, 지금은 화면에만 있고 저장되지 않는다)을 채널별로 저장하고, 후원이 오면 OBS 오버레이가 알림 소리를, 스트리머가 크롬에 띄워 둔 TTS 재생 페이지가 후원 메시지를 읽게 한다. 1일 — 저장 API, 설정 화면, 오버레이 소리, TTS 재생 페이지가 함께 있어야 "설정을 바꾸면 다음 후원부터 달라진다"를 보여 줄 수 있어 나누지 않는다. **자율 루프.**

**선행**: #75

## 배경

- 알림 화면(`StudioAlertsPage.tsx`)에는 채팅창 URL·후원 알림 URL과 설정 칸(`DonationAlertSettings.tsx`, 상태가 화면에만 있음)이 있다.
- 후원 알림 오버레이(`OverlayDonationsPage.tsx`, `/overlay/{채널ID}/donations`)는 채팅방의 후원 메시지(#75)를 받아 그림과 문구를 5초씩 차례로 보여 준다. 로그인하지 않은 OBS 브라우저 소스에서 열린다.
- 로컬 확인(2026-12-03, Windows + OBS): OBS 브라우저 소스는 크롬의 `Google 한국의` 음성을 목록에 갖고 있지만 클릭 없이 읽으면 `not-allowed`로 막힌다. 클릭 없이 나오는 음성은 Windows 기본 음성(Microsoft Heami)뿐이다. 크롬 탭에서는 한 번 클릭한 뒤로 탭을 뒤로 내려도 `Google 한국의`로 계속 읽고, 그 소리는 OBS 데스크톱 오디오에 잡힌다.

## 범위

- 알림 소리 켜기/끄기, 알림 소리 볼륨(0~100%), TTS 켜기/끄기, TTS 볼륨(0~100%), TTS 속도(보통/빠름/매우빠름), 미리듣기
- 설정 저장·조회 API, 설정 화면 저장
- 오버레이의 알림 소리
- TTS 재생 페이지(`/overlay/{채널ID}/tts`)와 알림 화면의 안내 칸

## 범위 밖

- 금액별 애니메이션
- 영상 후원 알림 설정 탭
- 외부 TTS API(Google Cloud TTS 등)와 서버에서 만드는 음성 파일

## 결정 (이미 정함, 다시 비교하지 않는다)

1. 설정은 서버(DB)에 채널별로 저장한다. URL 쿼리에 담는 방식은 설정을 바꿀 때마다 OBS에 URL을 다시 붙여 넣어야 해서 버렸다.
2. 오버레이와 TTS 재생 페이지는 후원 알림을 처리할 때마다 설정을 조회한다(계속 묻는 폴링이나 pub/sub 푸시 없음). 저장하면 다음 후원부터 반영된다.
3. 설정 조회는 로그인 없이 채널 ID로 할 수 있다(오버레이가 비로그인). 저장은 그 채널 주인만 한다.
4. TTS는 스트리머가 크롬에 띄워 두는 **TTS 재생 페이지**에서 브라우저 내장 Web Speech API(`speechSynthesis`)로 읽는다. 한국어 음성 중 이름이 `Google`로 시작하는 것을 먼저 고르고, 없으면 첫 한국어 음성, 그것도 없으면 브라우저 기본 음성이다. OBS는 데스크톱 오디오(또는 애플리케이션 오디오 캡처)로 그 소리를 방송에 넣는다. 외부 TTS API는 쓰지 않는다. 알림 소리는 파일 없이 Web Audio로 만들어 OBS 오버레이에서 낸다.
5. TTS 재생 페이지는 후원 메시지만 받아 "{닉네임}님이 {금액}P 후원" 다음에 메시지를 읽고, 읽기가 끝나야 다음 후원을 읽는다. 오버레이 화면은 지금처럼 5초씩 보여 준다(두 페이지는 서로 맞추지 않는다). 페이지를 열면 "시작"을 한 번 눌러야 읽기 시작한다(크롬이 클릭 전 음성을 막는다). 브라우저가 음성을 지원하지 않으면 안내만 보이고, TTS가 꺼져 있으면 읽지 않는다.
6. 저장 전에도 기본값이 있다: 알림 소리 켬 70%, TTS 켬 70%, 보통 속도. 설정 행이 없는 채널은 기본값을 돌려준다.
7. 성능을 재는 이슈가 아니다. AC에 "측정 기록"을 넣지 않는다.

## 먼저 확인할 것 (구현 전, 결과를 이슈에 남긴다)

- OBS 브라우저 소스에서 Web Audio(`AudioContext`)가 클릭 없이 소리를 내는지 본다. 안 나면 이슈를 멈추고 이유를 남긴다.

## 이 이슈에서 정한 것

- 새 마이그레이션 `V15__create_donation_alert_setting.sql`: `donation_alert_setting`(`channel_id` PK·`channel` 외래 키, `sound_enabled NUMBER(1)`, `sound_volume NUMBER(3)`, `tts_enabled NUMBER(1)`, `tts_volume NUMBER(3)`, `tts_rate VARCHAR2(10)`, `updated_at`). `CHECK`: 볼륨 0~100, 켜기 0·1, 속도 `NORMAL`·`FAST`·`FASTER`. 진행 중인 다른 이슈가 같은 번호를 쓰면 나중에 머지하는 쪽이 번호를 올린다
- `GET /api/channels/{channelId}/alert-settings` → 200 `{soundEnabled, soundVolume, ttsEnabled, ttsVolume, ttsRate}`. 비로그인 허용(`SecurityConfig`에 이 경로만 `permitAll`). 행이 없으면 기본값. 없는 채널은 404 `CHANNEL_NOT_FOUND`
- `PUT /api/studio/alert-settings` 같은 본문 → 200 저장한 값. 로그인한 스트리머의 자기 채널에만 쓴다(경로에 채널 ID가 없다). `MERGE`로 채널당 한 행. 기존 `/api/studio/**` 규칙 그대로
- 값 규칙(새 규칙): 볼륨은 0~100 정수, 속도는 `NORMAL`·`FAST`·`FASTER`, 다섯 값 모두 필수. 어기면 400 `INVALID_INPUT`이고 저장하지 않는다
- 속도 → `rate`: `NORMAL` 1, `FAST` 1.3, `FASTER` 1.6(`overlay.ts`의 `TTS_RATES`)
- 음성 고르기, 읽을 문장 만들기는 순수 함수로 뽑는다(`pickKoreanVoice(voices)`, `donationSpeech(donation)`)
- 설정 화면: 열면 서버 값을 읽어 채우고, "저장"을 누르면 PUT. 성공하면 "저장했습니다", 실패하면 오류 문구. 미리듣기는 TTS 재생 페이지와 같은 음성 고르기·볼륨·속도로 읽는다
- 오버레이: 후원 알림을 띄울 때 설정을 조회해 알림 소리가 켜져 있으면 짧은 소리를 한 번 낸다(볼륨 = 값/100). 조회가 실패하면 기본값을 쓴다
- TTS 재생 페이지: 채팅방에서 `DONATION`만 받는다. "시작"을 누른 뒤 들어온 후원만 차례로 읽는다. 후원마다 설정을 조회하고(실패하면 기본값), 읽기가 끝나거나 오류가 나면 다음으로 넘어간다. 끝 신호가 30초 안에 오지 않으면 읽기를 멈추고 다음으로 넘어간다(크롬 온라인 음성이 끝 신호를 빠뜨리는 경우에 대기열이 멈추지 않게)
- 알림 화면에 "TTS 재생 페이지" 칸: 열기 버튼과 안내(크롬에서 열고 시작을 누른다, 방송 중 탭을 닫지 않는다, OBS 데스크톱 오디오로 방송에 들어간다)

## Acceptance Criteria

백엔드
- [ ] Given 설정 행이 없는 채널 A, When 비로그인으로 A의 설정을 조회하면, Then 200 `{soundEnabled: true, soundVolume: 70, ttsEnabled: true, ttsVolume: 70, ttsRate: "NORMAL"}`이다
- [ ] Given 없는 채널 ID, When 설정을 조회하면, Then 404 `CHANNEL_NOT_FOUND`다
- [ ] Given 채널 A의 스트리머 S, When `{false, 30, true, 100, "FASTER"}`를 저장하면, Then 200 같은 값이고 비로그인 조회도 그 값을 돌려준다
- [ ] Given 설정을 저장한 채널, When 다른 값으로 다시 저장하면, Then 그 채널의 설정 행은 하나이고 새 값이다
- [ ] Given 비로그인, When 저장하면, Then 401이다. Given 스트리머가 아닌 회원, When 저장하면, Then 403이다
- [ ] Given 스트리머, When 볼륨 -1·101, 속도 `"SLOW"`, 값 하나가 빠진 본문으로 각각 저장하면, Then 400 `INVALID_INPUT`이고 저장된 값이 그대로다. 볼륨 0·100은 성공한다
- [ ] Given `CHECK` 제약, When SQL로 볼륨을 101로 고치면, Then DB가 거부한다

프론트
- [ ] Given 저장된 설정이 있는 스트리머, When 알림 화면을 열면, Then 설정 칸에 서버 값이 보인다
- [ ] Given 설정 칸에서 값을 바꿈, When 저장을 누르면, Then 바꾼 값으로 PUT이 가고 "저장했습니다"가 보인다. 실패하면 오류 문구가 보인다
- [ ] Given `Microsoft Heami`와 `Google 한국의`가 있는 음성 목록, When 미리듣기를 누르면, Then `Google 한국의`로, 칸의 볼륨·속도로 읽는다
- [ ] Given 한국어 Google 음성이 없는 목록, Then 첫 한국어 음성을 고른다. 한국어 음성이 없으면 음성을 지정하지 않는다
- [ ] Given 알림 소리 켬 40%, When 오버레이에 후원이 오면, Then 소리를 한 번 내고 크기는 0.4다. 알림 소리 꺼짐이면 소리를 내지 않는다
- [ ] Given 첫 후원 뒤 설정이 꺼짐으로 바뀜, When 두 번째 후원이 오면, Then 두 번째에는 소리를 내지 않는다(후원마다 조회한다)
- [ ] Given 설정 조회가 실패함, When 오버레이에 후원이 오면, Then 기본값(켬 70%)으로 소리를 낸다
- [ ] Given 오버레이, Then 후원 알림은 지금처럼 하나씩 5초 보인다
- [ ] Given TTS 재생 페이지에서 시작을 누르기 전, When 후원이 오면, Then 읽지 않는다
- [ ] Given 시작을 누른 TTS 재생 페이지, When 닉네임 "철수", 1,000P, 메시지 "응원해요" 후원이 오면, Then "철수님이 1,000P 후원. 응원해요"를 설정의 볼륨·속도로 읽는다. 메시지가 없으면 "철수님이 1,000P 후원"만 읽는다
- [ ] Given 시작을 누른 TTS 재생 페이지, When 후원 두 건이 연달아 오면, Then 첫 읽기가 끝나기 전에는 두 번째를 읽지 않고, 끝나면 읽는다
- [ ] Given 첫 읽기가 오류로 끝나거나 30초 안에 끝 신호가 없음, Then 두 번째를 읽는다
- [ ] Given TTS 꺼짐, When 후원이 오면, Then 읽지 않는다. Given 일반 채팅 메시지, Then 읽지 않는다
- [ ] Given `speechSynthesis`가 없는 브라우저, When TTS 재생 페이지를 열면, Then "이 브라우저는 음성 읽기를 지원하지 않습니다" 안내가 보이고 시작 버튼이 없다. 미리듣기 버튼은 눌리지 않는다
- [ ] Given 알림 화면, Then "TTS 재생 페이지" 칸에 열기 버튼과 안내가 보인다

수동 확인(결과를 기록한다)
- [ ] Given 로컬 도커, OBS에 후원 알림 오버레이, 크롬에 시작을 누른 TTS 재생 페이지(탭을 뒤로 둠), When 후원하면, Then OBS에서 알림 소리가 나고, 크롬이 `Google 한국의`로 읽고, OBS 오디오 믹서에서 그 소리가 잡힌다
- [ ] Given 설정을 바꿔 저장함, When 다음 후원을 하면, Then 바뀐 볼륨·속도·켜기가 적용된다(OBS URL을 다시 넣지 않는다)

## 테스트 방식

- 백엔드: 값 규칙·기본값은 서비스 단위 테스트(JUnit + AssertJ). `MERGE`·행 없음 기본값·`CHECK`는 `@MybatisTest` + Testcontainers Oracle. 401·403·400은 `@WebMvcTest`
- 프론트: jsdom에는 `speechSynthesis`·`SpeechSynthesisUtterance`·`AudioContext`가 없으니 `vi.stubGlobal`로 가짜를 넣는다. 가짜 `speak`는 받은 문장·음성·볼륨·속도를 기록하고, 테스트가 `onend`·`onerror`를 직접 부른다. 30초 넘김은 `vi.useFakeTimers`로 넘긴다. 채팅은 `useChat`을, 설정 API는 `vi.mock('../api/{파일}.ts')`로 바꾼다. 음성 고르기·문장 만들기는 순수 함수 테스트

PRD: docs/result/prd/donation.md (작은 결정 "후원 알림 설정", 2026-12-03)

---

# 결제 충전·충전 취소 (#129~#135, #137)

> 상태: **확정, GitHub 등록 완료** (2026-12-12) — 라벨 `donation`, 큰 이슈 #136의 서브 이슈
> 근거: `docs/result/spec-fixed.md` 8절, `docs/result/prd/donation.md` D5~D8과 "결제 충전의 작은 결정"
> 번호는 GitHub 번호와 같다.

| # | 제목 | 선행 | 크기 | 루프 |
| --- | --- | --- | --- | --- |
| 129 | 무료 충전은 설정으로 켰을 때만 쓴다 | 없음 | 반나절 | 자율 |
| 130 | 카카오페이로 결제하면 포인트가 들어온다 | #129 | 1일 넘음 | 승인 |
| 131 | 결제하고 창을 닫아도 포인트가 들어온다 | #130 | 1일 | 승인 |
| 132 | 포인트를 줄 수 없는 결제는 자동으로 전액 취소된다 | #131 | 1일 | 승인 |
| 133 | 충전 내역에서 결제수단과 상태를 본다 | #132 | 반나절 | 자율 |
| 134 | 쓰지 않은 충전을 7일 안에 취소한다 | #133 | 1일 | 승인 |
| 135 | 결제 기록과 원장이 어긋나면 경보가 남는다 | #134 | 반나절 | 승인 |
| 137 | 토스페이먼츠·나이스페이먼츠로도 충전하고 취소한다 | #134 | 반나절 | 승인 |

**이슈 전에 사람이 할 일 (이슈가 아님)**

- [ ] 포트원 계정을 만들고 V2 카카오페이 테스트 채널을 추가한다 — #130 전에
- [ ] 루트 `.env`에 `PORTONE_API_SECRET`·`PORTONE_STORE_ID`와 카카오페이 채널 키를 직접 넣는다 — #130 전에
- [ ] 토스페이먼츠·나이스페이먼츠 테스트 채널을 추가하고 채널 키를 `.env`에 넣는다 — #137 전에. 안 되는 결제사는 채널 키를 비워 둔다
- [ ] 콘솔의 V2 테스트 웹훅 주소와 `PORTONE_WEBHOOK_SECRET`을 넣는다(ngrok) — #131 수동 확인 전에

---

## #129 무료 충전은 설정으로 켰을 때만 쓴다

지금의 결제 없는 충전을 "무료 충전"으로 이름 붙이고, 설정으로 켰을 때만 화면에 보이고 요청을 받는다. 설정이 없으면 꺼진 것이다. 반나절. **자율 루프** — 새 잔액 규칙이 없고 이미 있는 충전을 켜고 끄는 것뿐이다.

**선행**: 없음

## 건드리는 것
- 저장 구조: 없음
- API: `GET /api/me/points/charge-options` → `{methods: [], freeCharge}`(새로 만듦, `methods`는 #130에서 채운다). `POST /api/me/points/charges`가 꺼져 있으면 404 `FREE_CHARGE_DISABLED`
- 고칠 기존 파일: `PointController`, `ErrorCode`, `application.yml`, `compose.yml`, `.env.example`, `perf/compose.donation.yml`, `api/points.ts`, `PointChargeModal.tsx`와 그 테스트, `api/points.ts`를 가짜로 바꾸는 `MyPointsPage.test.tsx`·`MyPointsHistory.test.tsx`·`DonationModal.test.tsx`(가짜에 충전 방법 조회를 더한다), `PointControllerTest`·`PointIntegrationTest`·`PointRequestIntegrationTest`(설정을 켠다)

## 이 이슈에서 정한 것
- 설정 `app.charge.free-enabled: ${APP_FREE_CHARGE_ENABLED:false}`. `.env.example`에는 `APP_FREE_CHARGE_ENABLED=true`로 둔다(개발용 예시). 로컬 `.env`는 사람이 직접 고친다
- 꺼짐 판정은 요청 기록을 남기기 전에 한다. 꺼진 동안 온 키는 쓴 것으로 치지 않는다
- 충전 팝업은 열 때 `charge-options`를 읽는다. 무료 충전만 켜져 있으면 지금과 같은 모양에 버튼 글자가 "무료 충전하기"다. 쓸 수 있는 방법이 없으면 "지금은 충전할 수 없습니다"를 보이고 버튼을 막는다

## 자율 루프를 멈추는 조건
- 위 "건드리는 것"에 없는 저장 구조·API·기존 파일이 필요해진다
- `PointRequestGuard`나 `PointMapper.xml`을 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(버튼 이름 "포인트 충전하기" → "무료 충전하기"는 예외)

## Acceptance Criteria
- [ ] Given 설정이 없음, When 충전 방법을 조회하면, Then 200 `{methods: [], freeCharge: false}`다
- [ ] Given 설정이 켜짐, When 충전 방법을 조회하면, Then `freeCharge`가 `true`다. 비로그인이면 401이다
- [ ] Given 설정이 없음, When 5,000을 무료 충전하면, Then 404 `FREE_CHARGE_DISABLED`이고 보유 포인트·원장·`point_request`에 아무것도 생기지 않는다
- [ ] Given 설정이 켜짐, When 5,000을 무료 충전하면, Then 지금과 같이 201이고 보유 포인트가 5,000 늘어난다
- [ ] Given 무료 충전만 켜짐, When 충전 팝업을 열면, Then 버튼이 "무료 충전하기"이고 눌러서 충전된다
- [ ] Given 쓸 수 있는 충전 방법이 없음, When 충전 팝업을 열면, Then "지금은 충전할 수 없습니다"가 보이고 버튼이 눌리지 않는다

PRD: docs/result/prd/donation.md

---

## #130 카카오페이로 결제하면 포인트가 들어온다

충전 팝업에서 금액과 카카오페이를 고르고 결제하면, 서버가 포트원에서 결제를 확인한 뒤 포인트를 넣는다. 화면의 완료 요청만 잇는다(웹훅·재확인은 #131). 토스페이먼츠·나이스페이먼츠는 #137에서 더한다. 하루를 넘는다 — 결제 시작·결제창·확정 중 하나라도 빠지면 포인트가 들어오는 동작이 없고, "한 건은 한 번만" 재현이 핵심이라 나누지 않는다. **승인 루프.**

**선행**: #129

## 건드리는 것
- 저장 구조: 새 마이그레이션 — `charge_payment`(PRD D5), `point_ledger.charge_payment_id`, `point_request.kind`에 `PAYMENT`·`CANCEL` 허용. 유니크 함수 색인은 재현을 마친 뒤 다음 번호로 따로 넣는다
- API: `POST /api/me/points/payments`, `POST /api/me/points/payments/{paymentId}/complete`, `charge-options`의 `methods`
- 고칠 기존 파일: `build.gradle.kts`·`gradle.lockfile`(`io.portone:server-sdk:0.24.2`), `package.json`(`@portone/browser-sdk`), `PointController`, `PointRequestKind`, `PointMapper`, `ErrorCode`, `application.yml`, `compose.yml`, `.env.example`, `api/points.ts`, `PointChargeModal.tsx`, `MyPointsPage.tsx`, `DonationModal.tsx`

## 이 이슈에서 정한 것
- 포트원 호출은 `PaymentGateway` 인터페이스 뒤에 둔다. 이 이슈에서 만드는 것은 사전 등록과 조회 둘이다. 테스트는 가짜 구현을 쓴다
- 결제 시작 순서와 503 뒤 재시도는 PRD "결제 시작"을 따른다
- 확정은 `confirm(paymentId)` 하나다. #131이 그대로 부른다
- 상한에 걸리거나 금액·통화·채널이 다르면 `REJECTING`으로 두고 ERROR 로그를 남긴다. 실제 취소는 #132가 한다. 이 이슈만 머지된 동안 그 결제는 `REJECTING`에 머물고, 화면은 PRD D6의 `REJECTING` 문구를 보인다
- 결제수단 값(`KAKAOPAY`·`TOSSPAYMENTS`·`NICEPAYMENTS`)과 테이블 제약은 처음부터 셋을 받는다. 채널 키 설정과 결제창 호출은 카카오페이만 만든다. 그동안 나머지 둘은 키가 없는 결제수단과 같이 다룬다
- 화면: 결제수단을 고르는 칸을 더한다. 무료 충전이 켜져 있으면 그 칸에 "무료 충전"도 보인다. 모바일에서 돌아오는 `/me/points?paymentId=...`를 처리한다
- `defect-repro`: 방어 전("상태를 읽고 READY면 충전")으로 사양 재현 기준 5를 먼저 돌려 원장 줄 수를 PR 본문 표에 남긴다
- 구현 전에 확인해 이슈에 적는다: 카카오페이의 `payMethod` 값, 결제 번호 길이 제한(32자가 되는지), SDK의 시간 초과 동작. 문서나 실행으로 확인하지 못하면 "확인 안 함"으로 적는다

## Acceptance Criteria
AC가 12개다. 시작·확정·화면이 한 동작이라 나누면 보여 줄 것이 없다.
- [ ] Given 카카오페이 채널 키만 있는 설정, When 충전 방법을 조회하면, Then `methods`가 `["KAKAOPAY"]`다. `PORTONE_API_SECRET`이 비어 있으면 `[]`다
- [ ] Given 회원, When 5,000·`KAKAOPAY`로 결제를 시작하면, Then 201에 32자 `paymentId`와 금액 5,000이 있고, 결제 행이 `READY`이며, 포트원에 5,000이 사전 등록된다. 보유 포인트는 그대로다
- [ ] Given 회원, When 999·1,500·100,001로 시작하면 400 `INVALID_INPUT`, 키가 없는 결제수단이면 400 `PAYMENT_METHOD_UNAVAILABLE`, 보유 995,000에서 10,000이면 409 `POINT_BALANCE_LIMIT`, Then 결제 행이 생기지 않는다
- [ ] Given 사전 등록이 실패해 503을 받음, When 같은 키로 다시 보내면, Then 같은 `paymentId`로 201이고 결제 행은 하나다
- [ ] Given 포트원에서 5,000이 `PAID`, When 완료를 부르면, Then 200 `CREDITED`, 보유 +5,000, 결제 행과 이어진 원장 `CHARGE` 한 줄이 생긴다. 다시 불러도 200이고 원장은 한 줄이다
- [ ] Given 방어 전 코드, When 같은 결제의 완료 100건을 동시에 보내면, Then 원장 줄 수와 보유 포인트가 PR 본문 "방어 전" 칸에 남는다
- [ ] Given 방어 후 코드, 같은 조건, Then 100건 모두 200, 원장 `CHARGE` 1줄, 보유 +5,000이다. 유니크 색인 뒤에는 SQL로 같은 결제의 `CHARGE`를 하나 더 넣어도 DB가 거부하고, 무료 충전 줄은 여러 개 들어간다
- [ ] Given 포트원 금액이 100이거나 채널이 `LIVE`이거나, 확정하면 보유가 1,000,000을 넘음, When 완료를 부르면, Then 포인트가 들어오지 않고 `REJECTING`이며 이유가 `MISMATCH` 또는 `LIMIT`로 남고 `credited_at`은 비어 있다
- [ ] Given 포트원이 `READY`이거나 404이거나 조회에 실패함, When 완료를 부르면, Then 200 `READY`이고 아무것도 바뀌지 않는다
- [ ] Given 다른 회원의 결제 번호, When 완료를 부르면, Then 404 `PAYMENT_NOT_FOUND`이고 포트원을 부르지 않는다
- [ ] Given 충전 팝업에서 결제를 마침, Then 팝업이 닫히고 보유 포인트가 늘어 보인다. 결제창이 오류 코드로 끝나면 "결제가 완료되지 않았습니다. 다시 시도해 주세요"가 보이고, 확인이 늦으면 "결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다"를 보이며 3초 간격으로 5번까지 다시 확인한다
- [ ] Given `/me/points?paymentId=...`로 돌아옴, Then 주소에서 `paymentId`가 사라지고 팝업과 같은 규칙으로 완료를 부르며, 결과가 보유 포인트 칸 위에 보인다. `code`가 함께 오면 "결제가 완료되지 않았습니다. 다시 시도해 주세요"가 보인다

수동 확인(결과를 기록한다)
- [ ] Given 로컬 도커와 포트원 카카오페이 테스트 채널, When 1,000을 결제하면, Then 보유 포인트가 1,000 늘고 포트원 콘솔에 같은 결제 번호가 보인다

PRD: docs/result/prd/donation.md

---

## #131 결제하고 창을 닫아도 포인트가 들어온다

포트원의 결제 알림(웹훅)을 받아 확정하고, 알림까지 놓친 결제는 1분마다 도는 재확인이 찾아 확정한다. 1일. **승인 루프** — 로그인 없이 열리는 경로를 처음 서명으로 막고, 서버 2개에서 한 대만 도는 확정 작업이 생긴다.

**선행**: #130

## 건드리는 것
- 저장 구조: Redis 잠금 키 `charge-payment:recheck:lock`. 재확인 대상을 찾는 `charge_payment(status, last_checked_at)` 색인
- API: `POST /api/webhooks/portone`
- 고칠 기존 파일: `SecurityConfig`, `OriginValidationFilter`, `infra/nginx/nginx.conf`, `NginxRateLimitTest`, `application.yml`, `compose.yml`, `.env.example`

## 이 이슈에서 정한 것
- 서명 검증은 SDK의 `WebhookVerifier`. 본문을 문자열 그대로 검증한다
- `OriginValidationFilter`에서 빼는 것은 이 경로의 POST 하나다
- 재확인의 순서·건수·시간은 PRD D6. 이 이슈에서는 `READY`·`EXPIRED`·`FAILED`만 다룬다(`REJECTING`은 #132, `CANCELLING`과 풀어 준 `CREDITED`는 #134)
- AC가 11개다. 알림과 재확인은 같은 확정 함수를 부르는 두 길이고, 나누면 재확인만으로는 "창을 닫아도 바로"가 성립하지 않아 한 이슈로 둔다
- 결제 알림을 잃은 경우는 가짜 게이트웨이로 만든다

## Acceptance Criteria
- [ ] Given `READY`인 결제가 포트원에서 `PAID`, When 바르게 서명한 `Transaction.Paid` 알림이 오면, Then 200이고 포인트가 들어온다. 완료 API는 부르지 않았다
- [ ] Given 서명이 틀리거나 헤더가 없거나 5분이 지난 시각인 알림, Then 400 `WEBHOOK_SIGNATURE_INVALID`이고 포트원을 조회하지 않는다
- [ ] Given 본문에는 `PAID`라고 적혔지만 포트원 조회는 `READY`, When 알림이 오면, Then 200이고 포인트가 들어오지 않는다
- [ ] Given 모르는 결제 번호나 결제가 아닌 이벤트, Then 200이고 아무것도 바뀌지 않는다. 포트원 조회가 실패하면 503이다
- [ ] Given 같은 결제의 완료 요청 50건과 결제 알림 50건을 동시에 보냄, Then 원장 `CHARGE` 1줄이다
- [ ] Given 만든 지 2분이 지난 `READY` 결제가 포트원에서 `PAID`, When 재확인이 한 번 돌면, Then 포인트가 들어온다. 1분 된 결제는 조회하지 않는다
- [ ] Given 만든 지 30분이 지난 `READY`, When 조회 결과가 404이거나 `READY`면, Then `EXPIRED`가 된다. 조회가 실패하거나 `PENDING`이면 `READY` 그대로이고, 24시간이 지나면 `EXPIRED`가 되며 ERROR 로그가 남는다
- [ ] Given 포인트를 주기 전에 포트원에서 취소된 `READY` 결제, When 재확인이 두 번 돌면, Then `FAILED`가 되고 ERROR 로그는 한 번만 남는다
- [ ] Given `EXPIRED`인 결제가 뒤늦게 `PAID`, When 결제 알림이 오거나 1시간 뒤 재확인이 돌면, Then 포인트가 들어온다
- [ ] Given 서버 2대, When 재확인이 같은 때 돌면, Then 잠금을 잡은 한 대만 포트원을 조회한다
- [ ] Given nginx, When 한 IP에서 결제 알림을 1초에 50건 보내면, Then 429가 없다. 일반 `/api/`의 제한은 그대로다

수동 확인(결과를 기록한다)
- [ ] Given ngrok 주소를 넣은 포트원 테스트 웹훅, When 결제 직후 창을 닫으면, Then 결제 알림으로 포인트가 들어온다

PRD: docs/result/prd/donation.md

---

## #132 포인트를 줄 수 없는 결제는 자동으로 전액 취소된다

결제하는 사이 상한이 찼거나 금액이 다른 결제(`REJECTING`)를 포트원에서 전액 취소하고 이유를 알린다. 1일. **승인 루프** — 외부에 돈을 되돌리는 호출을 처음 만든다.

**선행**: #131

## 건드리는 것
- 저장 구조: 없음(#130의 `charge_payment` 컬럼을 쓴다)
- API: 완료 응답에 `rejectReason`을 더한다
- 고칠 기존 파일: #130의 `PaymentGateway`와 확정 서비스, #131의 재확인 작업, `api/points.ts`, `PointChargeModal.tsx`

## 이 이슈에서 정한 것
- `PaymentGateway`에 전액 취소를 더하고, 응답을 성공·거절·결과 모름·우리 잘못 넷으로 나눈다(PRD D7 표). #134가 그대로 쓴다
- 취소는 확정 트랜잭션이 커밋된 뒤, 확정을 부른 요청 안에서 한 번 시도한다. 안 되면 재확인이 잇는다
- 취소를 요청하기 전에 `cancel_requested_at`·`last_cancel_at`·`cancel_attempts`를 먼저 커밋한다
- 거절이어도 포기하지 않는다. 5번을 넘으면 ERROR 로그를 남기고 1시간에 한 번 계속한다

## Acceptance Criteria
- [ ] Given 보유 990,000인 회원의 10,000 결제 2건이 모두 `PAID`, When 동시에 확정하면, Then 1건은 `CREDITED`, 1건은 `REJECTED`, 보유 1,000,000, 원장 `CHARGE` 1줄, 포트원 취소 1번이다
- [ ] Given 5,000으로 시작한 결제가 포트원에서 100으로 `PAID`, When 확정하면, Then 포인트 없이 전액 취소되어 `REJECTED`이고 ERROR 로그가 남는다
- [ ] Given 취소가 시간 초과·502·`REQUESTED`로 끝남, Then `REJECTING` 그대로다. 1분 뒤 재확인에서 포트원이 `CANCELLED`면 다시 취소하지 않고 `REJECTED`가 된다
- [ ] Given 재확인에서 아직 `PAID`이고 진행 중인 취소가 없음, Then 다시 취소하고 `cancel_attempts`가 1 늘어난다. 진행 중인 취소가 있으면 요청하지 않는다
- [ ] Given 409 `PaymentAlreadyCancelledError`, Then 성공으로 보고 `REJECTED`가 된다
- [ ] Given 5번 요청해도 취소되지 않음, Then `REJECTING` 그대로이고 ERROR 로그가 남으며, 그 뒤로는 1시간에 한 번만 시도한다
- [ ] Given `REJECTING`·`REJECTED`인 결제, When 완료 요청이나 결제 알림이 다시 오면, Then 포인트가 들어오지 않고 지금 상태를 답한다
- [ ] Given 충전 팝업에서 완료 응답이 `REJECTING`, Then "포인트를 넣을 수 없어 결제를 취소하고 있습니다. 결과는 충전 내역에서 볼 수 있습니다"가 보인다. 상한 초과로 `REJECTED`면 "보유 포인트가 1,000,000포인트를 넘게 되어 결제를 취소했습니다"가 보인다. 금액이 다르면 "결제 금액이 달라 결제를 취소했습니다"가 보인다

PRD: docs/result/prd/donation.md

---

## #133 충전 내역에서 결제수단과 상태를 본다

내 포인트의 충전 내역에 구분(결제수단·무료)과 상태를 보이고, 원장에 줄이 없는 자동 취소 결제도 함께 보인다. 반나절. **자율 루프** — 조회와 표시뿐이다.

**선행**: #132

## 건드리는 것
- 저장 구조: `charge_payment(member_id, created_at, id)` 색인
- API: `GET /api/me/points/charges` — `beforeId` 대신 `cursor`(문자열), 항목에 `paymentId`·`method`·`status`. `id`는 `L-{원장 ID}`·`P-{결제 행 ID}` 문자열
- 고칠 기존 파일: `PointHistoryController`, `PointHistoryService`, `ChargeHistoryItem`, `HistoryPeriod`, `HistoryPage`, `PointMapper.java`와 `PointMapper.xml`의 `findCharges`, `api/pointHistory.ts`, `MyPointsPage.tsx`, 충전 내역 테스트(`MyPointsHistory.test.tsx`와 백엔드 내역 테스트)

## 이 이슈에서 정한 것
- `method`: `KAKAOPAY`·`TOSSPAYMENTS`·`NICEPAYMENTS`·`FREE`. 이 이슈 전에 쌓인 충전 줄은 모두 `FREE`다
- `status`: `CREDITED`(충전 완료) · `CANCELLING`(취소 중) · `CANCELLED`(취소됨) · `REJECTING`(취소 중) · `REJECTED`(취소됨). 무료 충전은 언제나 `CREDITED`다
- `READY`·`EXPIRED`·`FAILED`는 내역에 넣지 않는다
- 시각·정렬·"충전 후 보유 포인트"는 PRD "충전 내역"을 따른다. 시각이 같으면 `L`이 `P`보다 먼저고, 그 안에서는 ID가 큰 것부터다
- 취소 버튼과 `cancellable`·`cancelFailed`는 #134에서 더한다
- 사용 내역(후원)의 `beforeId`는 그대로 둔다

## 자율 루프를 멈추는 조건
- 위 "건드리는 것"에 없는 저장 구조·API·기존 파일이 필요해진다
- `charge_payment`의 상태를 바꾸는 코드나 `addToHold`·`subtractFromHold`를 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다(충전 내역의 `id`·`beforeId` → `cursor`와 새 열은 예외)

## Acceptance Criteria
- [ ] Given 카카오페이 충전 5,000과 무료 충전 1,000이 있는 회원, When 그 달 충전 내역을 읽으면, Then 최근순으로 2건이고 `method`가 각각 `KAKAOPAY`·`FREE`, `status`가 `CREDITED`다
- [ ] Given 상한 초과로 `REJECTED`된 결제, When 읽으면, Then 내역에 `REJECTED`로 있고 "충전 후 보유 포인트"는 비어 있다(화면은 "-")
- [ ] Given `READY`·`EXPIRED`·`FAILED` 결제만 있는 회원, Then 내역이 비어 있다
- [ ] Given 원장 충전 15건과 자동 취소 6건이 섞인 달, When `cursor`로 이어 읽으면, Then 첫 묶음 20건, 다음 1건이고 겹치거나 빠지는 건이 없다
- [ ] Given 11월 30일 23:59와 12월 1일 00:00(한국 시간)의 충전, When 12월을 읽으면, Then 뒤의 것만 있다
- [ ] Given 다른 회원의 `cursor`나 형식이 틀린 `cursor`, When 읽으면, Then 남의 내역이 보이지 않는다. 형식이 틀리면 400 `INVALID_INPUT`이다
- [ ] Given 충전 내역 화면, Then 열이 충전일시·구분·충전 포인트·충전 후 보유 포인트·상태이고, 구분이 카카오페이·토스페이먼츠·나이스페이먼츠·무료로 보인다

PRD: docs/result/prd/donation.md

---

## #134 쓰지 않은 충전을 7일 안에 취소한다

충전 내역의 취소 버튼으로 결제를 전액 취소하고 보유 포인트를 줄인다. 취소하는 동안 그 포인트는 묶어 둔다. 1일 — 묶기·포트원 취소·마무리 중 하나라도 빠지면 포인트나 돈이 틀어진 채 남는다. **승인 루프.**

**선행**: #133

## 건드리는 것
- 저장 구조: 새 마이그레이션 — `point_account.held`와 `CHECK`, `point_ledger.kind`를 `VARCHAR2(20)`으로 넓히고 `CHARGE_CANCEL` 추가
- API: `POST /api/me/points/payments/{paymentId}/cancel`. 충전 내역 항목에 `cancellable`·`cancelFailed`. 보유 포인트를 돌려주는 모든 응답이 `balance - held`가 된다
- 고칠 기존 파일: `PointMapper.xml`(`findHoldBalance`·`subtractFromHold`·`addToHold`의 돌려주는 값), `DonationService`·`PointService`의 응답, `PointRequestGuard`(취소는 횟수 제한을 건너뜀), `PointRequestCompleter`(성공 코드 200), #131의 재확인 작업, `ChargeHistoryItem`, `api/points.ts`, `MyPointsPage.tsx`

## 이 이슈에서 정한 것
- 순서, 0행일 때의 답, 응답 분류, 거절 알림, 재시도는 PRD D7을 그대로 따른다
- 원장의 `balance_after`는 `held`를 빼지 않은 `balance`다
- 취소 전에 "5,000포인트 충전을 취소할까요?" 확인 창을 보인다
- `defect-repro`: 방어 전(포트원을 먼저 취소하고 포인트를 뺌)으로 사양 재현 기준 7을 먼저 돌려 결과를 PR 본문 표에 남긴다
- 기존 후원 동시성 테스트(사양 재현 기준 1~4)는 고치지 않고 통과해야 한다

## Acceptance Criteria
AC가 12개다. 묶기부터 마무리까지가 한 동작이고, 재시도·거절을 떼면 포인트가 묶인 채 남는다.
- [ ] Given 카카오페이로 5,000을 충전해 보유 5,000, When 취소하면, Then 200 `CANCELLED`, 보유 0, 원장 `CHARGE_CANCEL` −5,000 한 줄, 포트원 전액 취소 1번이다
- [ ] Given 5,000 충전 뒤 1,000을 후원해 보유 4,000, When 취소하면, Then 409 `CHARGE_CANCEL_POINTS_USED`이고 포트원을 부르지 않는다
- [ ] Given 포인트가 들어온 지 168시간이 지남, When 취소하면, Then 409 `CHARGE_CANCEL_EXPIRED`다. 1초 전이면 취소된다
- [ ] Given 다른 회원의 결제면 404 `PAYMENT_NOT_FOUND`, `REJECTED`인 결제면 409 `CHARGE_CANCEL_NOT_ALLOWED`, Then 아무것도 바뀌지 않는다
- [ ] Given 방어 전 코드, 보유 10,000, When 10,000 충전 취소와 10,000 후원을 동시에 보내기를 100번 되풀이하면, Then 둘 다 성공한 횟수가 PR 본문 "방어 전" 칸에 남는다
- [ ] Given 방어 후 코드, 같은 조건, Then 100번 모두 하나만 성공하고 보유 0, 원장 합 = `balance`, `held` 0이다
- [ ] Given 같은 충전의 취소 100건을 서로 다른 키로 동시에 보냄, Then 모두 200이고 원장 `CHARGE_CANCEL` 1줄, 포트원 취소 1번이다
- [ ] Given 포트원이 취소를 거절함, When 취소하면, Then 409 `CHARGE_CANCEL_REJECTED`이고(같은 키로 다시 보내도 409) 보유 포인트가 돌아오며 상태는 `CREDITED`다. 그사이 보유가 1,000,000까지 차 있었어도 돌아온다
- [ ] Given 취소 응답이 시간 초과, Then 200 `CANCELLING`이고 그 포인트로 후원할 수 없다. 재확인에서 포트원이 `CANCELLED`면 마무리되고, 조회가 계속 실패하면 풀지 않고 1시간 뒤 ERROR 로그가 남는다
- [ ] Given 5번 요청해도 `PAID`이고 진행 중인 취소가 없음, Then 포인트가 풀리고 내역에 "취소하지 못했습니다"가 보인다. 그 뒤 24시간 안에 결제 알림이나 1시간마다 재확인에서 포트원이 취소된 것이 확인되면 보유가 충분할 때 빼고 `CANCELLED`가 된다
- [ ] Given 우리가 취소를 요청한 적 없는 `CREDITED` 결제, When 포트원이 `CANCELLED`라고 알려 오면, Then 포인트와 상태가 그대로이고 ERROR 로그가 남는다
- [ ] Given 충전 내역, Then 취소 조건(7일 안, 쓸 수 있는 포인트가 충전 금액 이상, 충전 완료)을 모두 만족하는 건에만 취소 버튼이 있고 무료 충전에는 없다. 취소하면 확인 창 뒤에 상태가 "취소됨"으로 바뀌고 보유 포인트가 줄어 보인다. "취소 중"인 건이 있는 동안 5초마다 다시 읽는다

수동 확인(결과를 기록한다)
- [ ] Given 로컬 도커와 포트원 카카오페이 테스트 채널, When 충전을 취소하면, Then 포트원 콘솔에서도 취소됨으로 보인다

PRD: docs/result/prd/donation.md

---

## #135 결제 기록과 원장이 어긋나면 경보가 남는다

1시간마다 도는 원장 대조에 결제 기록 대조를 더한다. 화면이 없어 통합 테스트 결과와 로그가 데모다. 반나절. **승인 루프** — PRD가 정한 대조 장치 안에 더한다.

**선행**: #134

## 건드리는 것
- 저장 구조: 없음
- API: 없음
- 고칠 기존 파일: `PointLedgerReconciler`, `LedgerReconcileResult`, `PointMapper.xml`, 그 테스트

## 이 이슈에서 정한 것
- 검사 규칙은 PRD D8의 네 가지다. 한 문장의 SQL로 읽어 진행 중인 거래를 어긋남으로 보지 않는다
- 1시간 회차는 `created_at`·`credited_at`·`cancel_requested_at`·`cancel_failed_at`·`cancelled_at` 중 하나라도 최근 70분 안인 결제와 그 회원 계정의 `held`를 보고, 새벽 4시 회차는 전부 본다
- 어긋나면 `CHARGE_PAYMENT_MISMATCH paymentId=… status=… ledgerSum=…`, `held`가 다르면 `POINT_HELD_MISMATCH accountId=…`를 ERROR로 남기고 고치지 않는다

## Acceptance Criteria
- [ ] Given 결제 충전·충전 취소·자동 취소·무료 충전이 섞인 정상 데이터, When 전체 대조가 돌면, Then 어긋남 0건이고 ERROR 로그가 없다
- [ ] Given `CREDITED` 결제의 원장 줄을 SQL로 지움, When 대조가 돌면, Then 그 결제 번호로 ERROR 로그가 한 번 남고 데이터는 그대로다
- [ ] Given `CANCELLED` 결제에 `CHARGE_CANCEL`이 없음, `REJECTED` 결제에 `CHARGE`가 있음, Then 각각 ERROR 로그가 남는다
- [ ] Given 최근 70분 안에 결제가 있는 회원의 `held`를 SQL로 1,000 늘림, When 1시간 회차가 돌면 잡고, 결제가 없는 회원이면 새벽 회차가 잡아, Then 그 계정으로 ERROR 로그가 남는다
- [ ] Given 취소 중인 결제가 있는 회원, When 대조가 돌면, Then 어긋남으로 보지 않는다
- [ ] Given 71분 전에 충전되어 어긋난 결제, When 1시간 회차가 돌면 잡지 않고, When 새벽 회차가 돌면, Then 잡는다

PRD: docs/result/prd/donation.md

---

## #137 토스페이먼츠·나이스페이먼츠로도 충전하고 취소한다

충전 팝업에 토스페이먼츠와 나이스페이먼츠를 더하고, 두 결제사로 충전과 취소가 되는지 확인한다. 작다 — 결제 확정과 취소는 #130~#134가 만든 것을 그대로 쓰고, 채널 키와 결제창 설정만 더한다. **승인 루프** — 결제사마다 취소 응답이 다르면 돈을 되돌리는 처리를 고쳐야 할 수 있다.

**선행**: #134

## 건드리는 것
- 저장 구조: 없음(#130이 결제수단 셋을 받게 만들어 둔다)
- API: 새로 만드는 것 없음. `GET /api/me/points/charge-options`의 `methods`에 `TOSSPAYMENTS`·`NICEPAYMENTS`가 실린다
- 고칠 기존 파일: `application.yml`, `compose.yml`, `.env.example`, `PointChargeModal.tsx`, #130이 만든 포트원 설정과 결제창 호출 코드, 그 테스트

## 이 이슈에서 정한 것
- `methods`의 순서는 카카오페이·토스페이먼츠·나이스페이먼츠다. 채널 키가 빈 결제수단은 빠진다
- 구현 전에 확인해 이슈에 적는다: 두 결제사의 `payMethod` 값과 결제창에 더 필요한 값, 결제 번호 길이 제한(32자가 되는지), V2 테스트 채널을 계약 없이 쓸 수 있는지. 확인하지 못하면 "확인 안 함"으로 적는다
- 테스트 채널을 쓸 수 없는 결제사는 코드까지 만들고 채널 키를 비워 두며, 수동 확인 칸에 쓸 수 없던 이유를 적는다
- 취소 응답이 PRD D7의 분류 표와 맞지 않으면 멈추고 사람에게 묻는다

## Acceptance Criteria
- [ ] Given 세 결제수단의 채널 키가 모두 있음, When 충전 방법을 조회하면, Then `methods`가 `["KAKAOPAY", "TOSSPAYMENTS", "NICEPAYMENTS"]`다. 토스페이먼츠 키가 비어 있으면 `["KAKAOPAY", "NICEPAYMENTS"]`다
- [ ] Given 회원, When 5,000을 `TOSSPAYMENTS`와 `NICEPAYMENTS`로 각각 시작하면, Then 201이고 응답의 `channelKey`가 그 결제사의 것이며 결제 행의 `method`가 고른 값이다
- [ ] Given 충전 팝업, When 토스페이먼츠나 나이스페이먼츠를 골라 충전하면, Then 결제창이 그 결제사의 채널 키와 `payMethod`로 열린다
- [ ] Given 채널 키가 빈 결제사, When 충전 팝업을 열면, Then 그 결제사가 보이지 않는다
- [ ] Given 두 결제사의 5,000 결제가 각각 포트원에서 `PAID`, When 완료를 부르고 그 충전을 취소하면, Then 결제마다 원장에 `CHARGE` +5,000과 `CHARGE_CANCEL` −5,000이 한 줄씩 생기고 보유 포인트가 처음과 같다

수동 확인(결과를 기록한다)
- [ ] Given 로컬 도커와 두 결제사의 포트원 테스트 채널, When 결제사마다 1,000을 결제하고 취소하면, Then 보유 포인트가 늘었다가 돌아오고 포트원 콘솔에서 결제와 취소가 보인다

PRD: docs/result/prd/donation.md

---

# 카테고리별 시청자 수·방송 수 (#164~#166)

> 상태: **확정, GitHub 등록 완료** (2026-12-23). 큰 이슈 #164 아래에 #165·#166을 둔다. 라벨 `viewer`.
> 근거: `docs/result/spec-fixed.md` 9절 "카테고리별 시청자 수·방송 수", `docs/result/prd/viewer.md` V6

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 165 | 메인과 사이드바에서 인기 카테고리를 보고 그 방송으로 간다 | #41, #113, #150 | 승인 |
| 166 | 카테고리 목록에서 방송 중인 카테고리를 먼저 본다 | #165 | 자율 |

---

## #165 메인과 사이드바에서 인기 카테고리를 보고 그 방송으로 간다

메인 "이런 카테고리는 어때요?"와 사이드바 "인기 카테고리"의 예시 숫자를 실제 시청자 수·방송 수로 바꾸고, 누르면 그 카테고리로 거른 전체 방송을 연다. 새 공개 조회 API와 nginx 1초 캐시, 데모 카테고리까지 한 PR이다. **승인 루프** — 공개 조회 경로와 캐시 항목을 새로 만든다.

**선행**: #41, #113, #150

## 건드리는 것
- 저장 구조: 없음. 채널 카테고리와 V2 판을 읽기만 한다
- API: 공개 `GET /api/broadcasts/categories` 추가(PRD viewer V6). 기존 API는 그대로다
- 새 프론트 파일: 숫자 조회 훅 `components/useLiveCategories.ts`(조회 키, 3초 제한, 자동 갱신 끄기), 실패 안내 `components/LiveCategoriesError.tsx`. #166이 그대로 가져다 쓴다
- 고칠 기존 파일: `BroadcastMapper.java`·XML, `SecurityConfig.java`, `ErrorCode.java`, `infra/nginx/nginx.conf`, `api/broadcasts.ts`, `HomePage.tsx`, `Sidebar.tsx`와 두 화면의 스타일, `sampleHome.ts`, `LiveCard.tsx`(import 경로), `demo/setup.mjs`, 관련 테스트

## 이 이슈에서 정한 것
- API 모양, 판 고르기, 실패 처리, 화면의 조회 나눠 쓰기는 PRD V6을 그대로 따른다
- 예시 데이터(`SAMPLE_CATEGORIES`)를 지운다. 남는 `formatViewers`는 `frontend/src/pages/formatViewers.ts`로 옮기고 그 테스트도 옮긴다
- 예시 데이터를 기대하는 기존 테스트 3개(`HomePage.test.tsx` 1개, `Sidebar.test.tsx` 2개)는 실제 응답 기준으로 바꾼다. 다른 테스트의 기대값은 바꾸지 않는다

## 하지 않는 것
- 카테고리 목록 화면의 숫자(#166)
- `ViewerCounter`·`ViewerSnapshot`의 집계·공개 규칙과 `findLiveBroadcasts` 변경

## Acceptance Criteria
- [ ] Given 한 판에 음악 방송 둘(시청자 7명·0명), 공부 방송 하나(3명), 카테고리 없는 방송 하나(10명), When 비로그인으로 `GET /api/broadcasts/categories`를 부르면, Then 200이고 음악(시청자 7, 방송 2), 공부(시청자 3, 방송 1) 순서로 두 줄만 온다
- [ ] Given 시청자 합계가 모두 5명인 공부(방송 2개), 음악(1개), 저스트 채팅(1개), When 조회하면, Then 공부, 저스트 채팅, 음악 순서다
- [ ] Given 판이 만들어진 뒤 방송 하나가 끝나고, 하나는 카테고리를 음악에서 공부로 바꾸고, 하나가 새로 시작함, When 조회하면, Then 끝난 방송과 새 방송은 빠지고 바꾼 방송은 공부에 더해진다. 방송 수와 상관없이 DB 조회는 1번이고 시청자 수는 한 번에 읽는다
- [ ] Given 살아 있는 판이 없음, When 조회하면, Then 200이고 `viewerCount` 필드 없이 방송 수가 많은 순, 같으면 정해진 순서로 온다. Redis에 연결할 수 없으면 503 `VIEWER_COUNT_UNAVAILABLE`이다
- [ ] Given nginx를 거친 조회, When 1초 안에 같은 주소와 `?x=1`을 붙인 주소를 다시 부르면, Then 둘 다 캐시에서 답한다. 3초 뒤에는 Spring이 새로 답한다. 503은 담지 않으며, `/api/broadcasts`와 서로의 응답이 섞이지 않는다
- [ ] Given 방송이 있는 카테고리 12개, When 메인을 열면, Then 서버가 준 순서로 앞 10개가 카드에 이름·시청자 수·방송 수와 함께 보인다. 카드를 누르면 `/lives?categoryId={그 ID}`가 열린다. `viewerCount`가 없으면 시청자 수 자리만 빈다
- [ ] Given 방송이 있는 카테고리 12개, When 사이드바를 보면, Then 앞 3개가 보이고 "더보기"를 누르면 10개가 보인다. 줄을 누르면 그 카테고리로 거른 전체 방송이 열리고, 좁은 화면에서는 덮어 연 사이드바가 닫힌다
- [ ] Given 메인과 사이드바가 함께 보임, When 화면을 열고 사이드바 새로고침을 누르면, Then 여는 때 1번, 누른 때 1번만 조회하고 두 칸의 숫자가 같이 바뀐다. 창을 다시 눌러도 조회하지 않는다. 방송이 있는 카테고리가 없으면 두 칸 모두 "지금 방송 중인 카테고리가 없습니다"를 보인다
- [ ] Given 조회가 503이거나 3초 안에 답이 없음, When 메인을 열면, Then 두 칸에 "카테고리 숫자를 불러오지 못했습니다"와 "다시 시도"가 보이고 인기 LIVE는 그대로 쓴다. 전에 받은 숫자가 있으면 지우지 않고 안내만 더한다. 다시 받는 동안 안내는 남고 버튼만 눌리지 않으며, 성공하면 안내가 사라진다

수동 확인(결과를 기록한다)
- [ ] Given 데모 채널 4개를 준비하는 `demo/setup.mjs`, When 돌리면, Then 순서대로 저스트 채팅, 음악, 공부, 저스트 채팅이 들어간다. 손으로 바꾼 뒤 다시 돌려도 같은 값이 된다
- [ ] Given 로컬 도커와 데모 방송 3개, When 스튜디오에서 한 채널의 카테고리를 바꾸고 10초 뒤 사이드바를 새로고침하면, Then 메인과 사이드바에 바뀐 카테고리가 보인다

PRD: docs/result/prd/viewer.md

---

## #166 카테고리 목록에서 방송 중인 카테고리를 먼저 본다

카테고리 목록 화면(`/categories`)에 시청자 수와 방송 수를 더하고, 방송 중인 카테고리를 인기순으로 위에 둔다. 작다 — #165의 조회를 그대로 쓰고 화면 하나만 고친다. **자율 루프** — 이미 있는 값을 보여 주기만 한다.

**선행**: #165

## 건드리는 것
- 저장 구조: 없음
- API: 없음. `GET /api/categories`와 `GET /api/broadcasts/categories`를 읽는다
- 가져다 쓰는 것: #165의 `useLiveCategories`, `LiveCategoriesError`, `formatViewers`
- 고칠 기존 파일: `CategoriesPage.tsx`, `CategoriesPage.module.css`, `CategoriesPage.test.tsx`

## 자율 루프를 멈추는 조건
- 위 "건드리는 것"에 없는 저장 구조·API·기존 파일이 필요해진다
- `GET /api/broadcasts/categories`의 응답이나 `infra/nginx/nginx.conf`를 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다 (예외: `CategoriesPage.test.tsx`에 숫자 조회의 가짜 응답을 더하는 것)

## Acceptance Criteria
- [ ] Given 카테고리 52개 중 음악(시청자 7, 방송 2)과 공부(시청자 3, 방송 1)만 방송 중, When 화면을 열면, Then 음악, 공부가 시청자 수·방송 수와 함께 먼저 나오고 나머지 50개는 정해진 순서로 이름만 나온다. 어느 것을 눌러도 그 카테고리로 거른 전체 방송이 열린다
- [ ] Given 전에 받은 숫자가 없고 이름은 왔지만 숫자는 아직 안 옴, When 기다리면, Then 목록을 그리지 않다가 숫자가 오면 인기순으로 한 번에 그린다. 반대로 숫자가 먼저 와도 이름이 올 때까지 제목만 보인다
- [ ] Given 전에 받은 숫자가 있음, When 화면에 다시 들어오면, Then 그 순서로 바로 그리고 새 숫자가 오면 바꾼다
- [ ] Given 숫자 조회만 503이거나 3초 안에 답이 없음, When 화면을 열면, Then 목록 위에 "카테고리 숫자를 불러오지 못했습니다"와 "다시 시도"가 보이고 52개 이름이 정해진 순서로 나와 누를 수 있다. 다시 받는 동안에도 이름은 남고, 성공하면 인기순과 숫자가 보인다
- [ ] Given 이름 조회가 실패하고 숫자는 옴, When 화면을 열면, Then 목록 대신 "카테고리를 불러오지 못했습니다."와 "다시 시도"만 보인다. 둘 다 실패했을 때 누르면 이름과 숫자를 같이 다시 받는다
- [ ] Given `viewerCount`가 없는 응답, When 화면을 열면, Then 방송 중인 카테고리가 서버가 준 순서로 먼저 나오고 방송 수만 보인다. 방송 중인 카테고리가 없으면 52개 이름만 보인다

PRD: docs/result/prd/viewer.md

---

# 채팅 설정·활동 제한 (#57, #169~#171)

> 상태: **확정, GitHub 등록 완료** (2026-12-23). 큰 이슈 #57 아래에 #169~#171을 둔다. 라벨 `chat`.
> 근거: `docs/result/spec-fixed.md` 6절 "채팅 설정"·"활동 제한", `docs/result/prd/chat.md` C4·C5·작은 결정(#57), `docs/result/prd/donation.md` "활동 제한·금칙어 확인"

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 169 | 회원의 활동을 제한하면 채팅과 후원이 막히고 지난 글이 가려진다 | 없음 | 승인 |
| 170 | 팔로워 전용과 저속 모드로 채팅을 조절한다 | #169 | 승인 |
| 171 | 금칙어가 든 채팅과 후원을 막는다 | #170 | 승인 |

---

## #169 회원의 활동을 제한하면 채팅과 후원이 막히고 지난 글이 가려진다

스트리머가 스튜디오 활동 제한 화면이나 채팅 칸에서 회원을 막고, 목록에서 찾고 푼다. 막힌 회원은 그 채널에서 채팅과 후원이 거절되고, 이미 쓴 글은 모든 화면에서 사라진다. **승인 루프** — 회원별 판정 사본(`chat:access`)과 "변경 중" 순서(PRD chat C4)를 처음 만들고, 누가 채팅·후원할 수 있는지의 경계를 새로 긋는다.

AC가 10개를 넘지만 나누지 않는다. 막기 하나의 동작이고, 거는 곳 둘과 가리기가 같은 API와 같은 파일을 쓴다.

**선행**: 없음

## 건드리는 것
- 저장 구조: 테이블 `chat_restriction`(마이그레이션 V28), Redis 키 `chat:access:{채널ID}:{회원ID}`(활동 제한 부분만)와 `chat:access:changing:{채널ID}:{회원ID}`
- API: `GET·POST /api/studio/chat-restrictions`, `DELETE /api/studio/chat-restrictions/{memberId}` 추가. 후원의 실패 코드에 `CHANNEL_RESTRICTED`(403), 채팅 `ERROR`에 `RESTRICTED`·`CHECK_FAILED` 추가. 채팅 메시지 `CHAT`·`DONATION`에 `memberId` 추가, 새 메시지 `{"type":"HIDE","memberId"}`(PRD chat C5)
- 고칠 기존 파일: `ChatService.java`(보내기 스크립트, `publishDonation`), `ChatMessage.java`, `ChatSendResult.java`, `ChatWebSocketHandler.java`, `DonationService.java`, `ErrorCode.java`, `StudioRestrictionsPage.tsx`, `StudioBroadcastPage.tsx`, `useChat.ts`, `ChatPanel.tsx`, `ChatAuthor.tsx`, `ChatDonation.tsx`, `OverlayDonationsPage.tsx`, `OverlayTtsPage.tsx`와 스타일, 관련 테스트

## 이 이슈에서 정한 것
- "변경 중" 표시와 사본 채우기 순서는 한 클래스에 두고 #170·#171이 가져다 쓴다
- 해제 요청 탭, 목록의 "등록자" 칸, 제목 옆 전체 수를 지운다(목록 API는 전체 수를 세지 않는다). 이것들을 기대하는 `StudioRestrictionsPage.test.tsx`의 테스트는 바뀐 화면 기준으로 고친다
- 스튜디오 화면은 `nickname`으로, 채팅 칸은 `memberId`로 막는다

## Acceptance Criteria
- [ ] Given 스트리머가 회원 "철수"를 10분 막음, When 철수가 그 채널에 채팅을 보내면, Then 아무에게도 전달되지 않고 철수에게만 `RESTRICTED`와 "{풀리는 때}까지 이 채널에서 활동이 제한되었습니다"가 온다. 풀리는 때는 한국 시간 "12월 24일 18:40" 모양이고, 영구면 "이 채널에서 활동이 제한되었습니다"다. 다른 채널에는 그대로 쓸 수 있다
- [ ] Given 막힌 회원, When 그 채널에 후원하면, Then 403 `CHANNEL_RESTRICTED`이고 보유 포인트·적립 포인트·원장·후원 내역이 그대로다. 같은 요청을 다시 보내면 같은 거절이 온다
- [ ] Given 10분 막힌 회원, When 풀리는 때가 지나거나 스트리머가 먼저 풀면, Then 다음 채팅과 후원이 되고 목록에 없다. 풀기 전에 7일로 다시 막으면 그때부터 7일로 바뀌고 목록에는 한 줄만 있다. 막혀 있지 않은 회원을 풀어도 성공이다
- [ ] Given 회원이 방금 채팅해 "제한 없음"이 Redis에 담긴 상태, When 막기가 끝난 뒤 서버 2대 중 어느 쪽으로든 채팅을 보내면, Then 거절된다. Redis를 비우고 다시 로그인해도 거절된다
- [ ] Given 채팅 확인이 DB에서 "제한 없음"을 읽고 아직 Redis에 채우지 않음, When 그사이 막기가 끝나고 채우기가 이어지면, Then "제한 없음"이 남지 않고 다음 채팅이 거절된다. DB 읽기가 10초를 넘겨도 같다. 막기와 풀기가 겹치고 그중 하나의 마무리 표시가 실패해도 끝난 뒤의 판정은 DB와 같다
- [ ] Given Redis에 "변경 중"을 쓸 수 없음, When 막기를 누르면, Then 503 `CHAT_CONTROL_UNAVAILABLE`이고 DB는 그대로다. 채팅 확인에 필요한 값을 Redis나 DB에서 읽지 못하면 메시지는 나가지 않고 `CHECK_FAILED` "잠시 후 다시 시도해 주세요"가 오며 연결은 유지된다
- [ ] Given 스트리머 A, When 막기를 부르면, Then 언제나 A의 채널에만 적용된다. 자기 자신은 400 `CANNOT_RESTRICT_SELF`, 없는 닉네임·회원은 404 `MEMBER_NOT_FOUND`, `nickname`과 `memberId`가 둘 다 있거나 없음·정한 값이 아닌 기간·100자 넘는 사유는 400 `INVALID_INPUT`이다. 스트리머가 아닌 회원은 403이다
- [ ] Given 막힌 회원 21명, When 활동 제한 화면을 열면, Then 최근에 막은 순으로 20명의 지금 닉네임·등록일·제한기간·사유가 보이고 더 볼 수 있으며 닉네임으로 거를 수 있다. 닉네임·기간·사유를 넣고 "추가"를 누르면 맨 위에 보이고, "해제"를 누르면 빠진다. 실패하면 서버가 준 이유가 보이고 입력은 남는다. 해제 요청 탭과 ⋮ 메뉴의 "활동 제한 해제 요청"은 없다
- [ ] Given 내 채널의 채널 페이지나 방송하기 화면, When 채팅이나 후원 알림의 닉네임을 누르면, Then 기간(10분·1일·7일·영구)과 사유를 고르는 창이 열린다. 막으면 닫히고, 실패하면 남아 이유가 보인다. 다른 사람의 채널이거나 비로그인이거나 내가 쓴 글이면 누를 수 없다
- [ ] Given 철수가 채팅 2개와 후원 1개를 남기고 닉네임을 "영희"로 바꿈, When 스트리머가 예전 글의 "철수"를 눌러 막으면, Then 이름을 바꾸기 전과 뒤의 글이 두 서버의 모든 화면에서 사라지고 다른 회원의 글은 남는다. 스튜디오 화면에서 막거나 이미 막힌 회원을 다시 막아도 같다. 회원 번호는 메시지에만 있고 화면에 보이지 않는다
- [ ] Given 후원 알림 화면과 TTS 화면에서 철수의 후원이 재생 중이고 철수와 민수의 후원이 기다림, When 철수를 막으면, Then 재생 중인 것이 바로 멈추고 철수의 것은 빠지며 민수의 후원이 이어진다
- [ ] Given `HIDE` 발행이 실패함, When 막으면, Then 막기는 성공이고 다음 채팅은 거절된다. 막기가 롤백되면 `HIDE`는 나가지 않는다

PRD: docs/result/prd/chat.md

---

## #170 팔로워 전용과 저속 모드로 채팅을 조절한다

스트리머가 참여 범위(모든 시청자·팔로워 전용)와 저속 모드 간격을 정한다. 설정 화면, 방송하기의 ⋮ 메뉴와 빠른 설정이 같은 값을 저장한다. **승인 루프** — 채널 설정 사본(`chat:rules`)을 처음 만들고, 서버 2대에서 회원별 간격을 한 번에 확인하고 기록하는 규칙을 새로 만든다(PRD chat C4).

AC가 10개를 넘지만 나누지 않는다. 두 설정이 같은 테이블, 같은 사본, 같은 화면 세 곳을 쓴다.

**선행**: #169

## 건드리는 것
- 저장 구조: 테이블 `chat_setting`(마이그레이션 V29), Redis 키 `chat:rules:{채널ID}`·`chat:rules:changing:{채널ID}`·`chat:slow:{채널ID}:{회원ID}` 추가, `chat:access`에 팔로우 여부 추가
- API: `GET /api/studio/chat-settings`, `PUT /api/studio/chat-settings/audience`, `PUT /api/studio/chat-settings/slow-mode` 추가. 채팅 `ERROR`에 `FOLLOWERS_ONLY`·`SLOW_MODE` 추가. 팔로우·취소가 503 `CHAT_CONTROL_UNAVAILABLE`을 줄 수 있다
- 고칠 기존 파일: `ChatService.java`(스크립트), `ChatSendResult.java`(남은 초를 함께 돌려준다), `ChatWebSocketHandler.java`, `FollowService.java`, `ChatSettingsSections.tsx`, `StudioBroadcastPage.tsx`, `StudioDashboardPage.tsx`("채팅 규칙"·"금칙어 설정" 글자와 버튼 숨기기), `useChat.ts`(오류 코드 타입), 관련 테스트

## 이 이슈에서 정한 것
- 사양에서 뺀 칸(본인인증, 이모티콘 모드, 첫 채팅 하이라이트, 채팅 규칙, "운영자 전용")을 세 화면에서 숨긴다. 이를 기대하는 기존 화면 테스트는 바뀐 화면 기준으로 고친다
- 금칙어 칸은 #171이 살릴 때까지 숨긴다. 눌러도 저장되지 않는 칸을 남기지 않는다
- 화면의 이름은 모두 "참여 범위"로 맞춘다(사양 용어 정의)

## Acceptance Criteria
- [ ] Given 설정을 바꾼 적 없는 채널, When 설정을 조회하면, Then 모든 시청자, 저속 모드 꺼짐, 5초다. 저장한 값은 방송이 끝나고 다시 시작해도 그대로다. 참여 범위와 저속 모드 중 하나를 저장해도 다른 하나는 그대로고, 저속 모드를 꺼 둔 채로 간격만 바꿀 수 있다
- [ ] Given 설정 API, When 정한 값이 아닌 참여 범위나 3·5·10·30·60초가 아닌 간격, 빠진 값을 보내면, Then 400 `INVALID_INPUT`이다. 스트리머가 아닌 회원은 403이다
- [ ] Given 팔로워 전용 채널, When 팔로우하지 않은 회원이 채팅하면, Then 전달되지 않고 본인에게만 `FOLLOWERS_ONLY` "팔로워만 채팅할 수 있습니다"가 온다. 채팅 읽기와 후원은 되고, 채널 주인은 채팅할 수 있다
- [ ] Given 방금 거절된 회원, When 팔로우하고 바로 채팅하면, Then 전달된다. 팔로우를 취소하고 바로 보내면 다시 거절된다
- [ ] Given 방송 중 서버 2대에 회원들이 붙어 있음, When 설정을 바꾸면, Then 두 서버 모두 다음 메시지부터 새 값을 따른다. `chat:rules`와 `chat:access` 키를 지운 뒤에도 같다
- [ ] Given 채팅 확인이 바뀌기 전 설정이나 팔로우 여부를 DB에서 읽고 아직 채우지 않음, When 그사이 설정 변경·팔로우·취소가 끝나면, Then 옛 값이 Redis에 남지 않는다
- [ ] Given Redis에 "변경 중"을 쓸 수 없음, When 설정을 저장하거나 팔로우·취소하면, Then 503 `CHAT_CONTROL_UNAVAILABLE`이고 DB의 설정·팔로우·팔로워 수가 그대로다
- [ ] Given 활동 제한과 팔로워 전용에 모두 걸리는 회원, When 채팅하면, Then `RESTRICTED` 하나만 온다. 사본이 담겨 있으면 메시지 하나에 보내기 스크립트는 한 번만 부르고 DB는 읽지 않는다
- [ ] Given 간격 10초, When 회원이 보낸 뒤 3.5초에 다시 보내면, Then 전달되지 않고 본인에게만 `SLOW_MODE` "7초 후에 보낼 수 있습니다"가 온다. 여러 번 보내도 기다릴 시간이 늘지 않고 도배 제한에도 세지 않으며, 10초가 지나면 전달된다
- [ ] Given 간격 10초, When 같은 회원이 두 서버에 동시에 5개를 보내면, Then 하나만 전달된다. 다른 회원과 다른 채널은 막히지 않는다. 채널 주인은 간격 없이 보내지만 5초 5개 도배 제한은 받는다
- [ ] Given 간격 60초에서 보낸 지 5초 지남, When 간격을 3초로 바꾸거나 저속 모드를 끄면, Then 다음 메시지가 바로 전달된다. 후원은 간격에 막히지 않고 간격을 새로 시작하지도 않는다
- [ ] Given 설정 화면이나 방송하기 화면, When 설정 칸·빠른 설정·⋮ 메뉴 중 어디서든 참여 범위나 저속 모드 간격을 고르면, Then 바로 저장되고 세 곳에 같은 값이 보인다. 실패하면 이전 값으로 돌아가고 이유가 보인다. 뺀 칸은 세 곳에 없다

PRD: docs/result/prd/chat.md

---

## #171 금칙어가 든 채팅과 후원을 막는다

스트리머가 단어를 등록하면 그 단어가 든 채팅과 후원 메시지가 거절된다. **승인 루프** — `chat:rules` 사본의 모양을 바꾸고, 동시에 등록해도 100개를 넘지 않는 규칙과 후원을 거절하는 조건을 새로 만든다.

**선행**: #170

## 건드리는 것
- 저장 구조: 테이블 `chat_banned_word`(마이그레이션 V30), `chat:rules`에 비교용 금칙어 목록 추가
- API: `GET·POST /api/studio/chat-banned-words`, `DELETE /api/studio/chat-banned-words/{id}` 추가. 후원의 실패 코드에 `BANNED_WORD`(400), 채팅 `ERROR`에 `BANNED_WORD` 추가
- 고칠 기존 파일: `ChatService.java`(스크립트), `ChatSendResult.java`, `ChatWebSocketHandler.java`, `DonationService.java`, `ErrorCode.java`, #170의 사본 읽기, `ChatSettingsSections.tsx`, `StudioDashboardPage.tsx`("금칙어 설정" 글자와 버튼을 다시 보이고 연결), `useChat.ts`(오류 코드 타입), 관련 테스트

## 이 이슈에서 정한 것
- 설정 화면의 "금칙어 관리"를 누르면 같은 화면에서 목록 창이 열린다. 100개까지라 페이지를 나누지 않는다

## Acceptance Criteria
- [ ] Given 금칙어 "Bad 말", When 회원이 "이건 b a d말 이야"를 보내면, Then 전달되지 않고 본인에게만 `BANNED_WORD` "사용할 수 없는 단어가 있습니다"가 온다. 어떤 단어인지는 알려 주지 않는다. 자모로 나뉘어 온 같은 한글도 막힌다
- [ ] Given 같은 금칙어, When 그 단어가 든 메시지로 후원하면, Then 400 `BANNED_WORD`이고 보유 포인트·적립 포인트·원장·후원 내역이 그대로다. 같은 요청을 다시 보내면 같은 거절이 온다. 메시지 없는 후원은 된다
- [ ] Given 금칙어가 있는 채널, When 채널 주인이 그 단어를 채팅하면, Then 전달된다. 다른 채널에서는 누구나 쓸 수 있다
- [ ] Given 방송 중, When 금칙어를 등록하거나 지우면, Then 두 서버 모두 다음 메시지부터 따른다. `chat:rules` 키를 지운 뒤에도 같고, 바뀌기 전에 읽은 옛 목록이 남지 않는다
- [ ] Given "bad"가 등록됨, When "B a D"를 등록하면, Then 409 `BANNED_WORD_DUPLICATED`다. 공백뿐이거나 20자를 넘으면 400 `INVALID_INPUT`이다
- [ ] Given 금칙어 99개, When 서로 다른 단어 두 개를 동시에 등록하면, Then 하나만 등록되고 하나는 409 `BANNED_WORD_LIMIT`이며 모두 100개다
- [ ] Given 스트리머 A, When B 채널의 금칙어 ID로 지우기를 부르면, Then B의 금칙어는 남는다. Redis에 "변경 중"을 쓸 수 없으면 등록과 지우기 모두 503 `CHAT_CONTROL_UNAVAILABLE`이고 DB는 그대로다
- [ ] Given 금칙어 100개와 200자 메시지, When 채팅하면, Then 사본이 담겨 있으면 보내기 스크립트를 한 번만 부르고 DB는 읽지 않는다
- [ ] Given 설정 화면, When "금칙어 관리"를 열어 등록하고 지우면, Then 목록과 "등록된 금칙어 N개"가 바뀌고, 짧은 단어는 다른 말까지 막을 수 있다는 안내가 보인다. 실패하면 이유가 보이고 입력은 남는다. 대시보드의 "금칙어 설정"은 이 칸으로 간다

PRD: docs/result/prd/chat.md

---

# 방송 시작 알림 (#60, #175·#176)

> 상태: **확정, GitHub 등록 완료** (2026-12-24). 큰 이슈 #60 아래에 #175·#176을 둔다. 라벨 `viewer`.
> 근거: `docs/result/spec-fixed.md` 7절 "방송 시작 알림", `docs/result/prd/viewer.md` V7·V8

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 175 | 팔로우한 채널이 방송을 시작하면 알림함에 쌓인다 | 없음 | 승인 |
| 176 | 사이트를 열어 두면 새 알림이 바로 뜬다 | #175 | 승인 |

둘로 나눈 이유: #175만으로 알림함을 쓸 수 있다. #176은 서버 두 대 사이 전달·오래 열린 연결·nginx를 다뤄 검토할 것이 다르고, 합치면 PR 하나로 한 번에 볼 수 없다.

---

## #175 팔로우한 채널이 방송을 시작하면 알림함에 쌓인다

3초마다 도는 작업이 막 시작한 방송을 찾아 채널 알림을 켠 팔로워마다 알림을 만들고, 회원은 두 헤더의 종으로 알림함을 연다. 팔로우 버튼 옆의 종으로 채널마다 끄고 켠다. 새 알림의 숫자는 화면을 열거나 다시 볼 때 바뀐다. **승인 루프** — 서버 2대가 같이 도는 작업이 방송 한 번에 회원당 알림 하나만 만드는 규칙을 처음 만든다(PRD viewer V7).

AC가 10개를 넘지만 나누지 않는다. 만들기·보기·끄기·지우기가 같은 테이블 셋을 쓰고, 하나라도 빠지면 알림함이 제대로 동작하지 않는다.

**선행**: 없음

## 건드리는 것
- 저장 구조: 테이블 `broadcast_notice`·`notification` 추가, `follow.notify_since` 열 추가, `broadcast(started_at)` 색인 추가, `notification`의 읽지 않은 줄 색인과 `(broadcast_id, member_id)` 색인 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음). 지우기 잠금용 Redis 키 하나
- API: `GET /api/me/notifications`, `GET /api/me/notifications/unread`, `PUT /api/me/notifications/read`, `PUT·DELETE /api/channels/{id}/follow/notifications` 추가. `GET /api/channels/{id}/follow` 응답에 `notifying` 추가. 새 오류 코드 `NOT_FOLLOWING`(409)
- 고칠 기존 파일: `FollowController.java`, `FollowService.java`, `FollowMapper.java`·`FollowMapper.xml`, `FollowStatusResponse.java`, `ErrorCode.java`, `Header.tsx`·`Header.module.css`, `StudioHeader.tsx`, `FollowButton.tsx`·`ChannelPage.module.css`, `icons.tsx`, `api/follows.ts`, 관련 테스트

## 이 이슈에서 정한 것
- `BroadcastService`는 고치지 않는다. 작업이 `broadcast`를 읽어 새 방송을 찾는다(PRD viewer V7)
- 팔로우 버튼 옆의 종은 이름이 "방송 시작 알림"인 켜고 끄는 버튼이다(`aria-pressed`). 꺼지면 줄이 그어진 종 아이콘으로 바뀌고, 안내 글자는 "알림 끄기"와 "알림 켜기"다
- 안 읽은 것은 헤더가 처음 보일 때와 가려졌던 탭이 다시 보일 때 읽는다. 주기적으로 묻지 않는다. #176이 여기에 실시간을 더한다
- 1만 명 확인은 합격 기준이 아니다. 팔로워 1만 명으로 작업을 한 번 돌려 로그의 만든 수와 걸린 시간을 시나리오 문서에 적는다

## Acceptance Criteria
- [ ] Given 채널 알림을 켠 팔로워 2명, 끈 팔로워 1명, 팔로우하지 않은 회원 1명, When 채널이 방송을 시작하고 작업이 돌면, Then 켠 2명만 알림을 하나씩 받는다. 방송이 시작된 뒤 팔로우하거나 켠 회원, 알림을 만들기 전에 취소하거나 끈 회원은 받지 않는다
- [ ] Given 앞 방송이 끝난 지 9분 59초에 다시 시작한 방송, When 작업이 돌면, Then 아무도 알림을 받지 않는다. 정확히 10분이면 받는다. 다른 채널의 방송이 방금 끝난 것은 영향이 없다
- [ ] Given 막 시작한 방송 하나, When 서버 2대의 작업이 동시에 돌거나 같은 작업이 여러 번 돌면, Then 회원마다 알림은 하나다
- [ ] Given 알림을 만들다 실패함, When 다음 회차가 돌면, Then 받을 회원 모두에게 하나씩 생긴다. 실패한 회차의 알림은 하나도 남지 않고, 같은 회차의 다른 방송은 만들어진다. 시작한 지 10분이 지난 방송은 만들지 않는다. 만들기가 실패해도 방송 시작과 채팅은 그대로 된다
- [ ] Given 알림 21개를 받은 회원, When 알림함을 열면, Then 최근 20개의 채널 이름·제목·시작한 때가 보이고 더 볼 수 있다. 제목을 정한 적 없는 채널은 "{지금 채널 이름}의 방송"이다. 알림을 누르면 방송이 끝났어도 그 채널 페이지로 간다. 알림이 없으면 "받은 알림이 없습니다"가 보인다
- [ ] Given 읽지 않은 알림 3개, When 종을 열면, Then 숫자가 없어지고 다시 들어와도 없다. 3개는 목록에서 새것으로 구분된다. 새것이 20개를 넘으면 더 본 묶음에서도 구분된다. 닫았다가 다시 열면 구분되지 않는다. 목록을 받은 뒤 읽음 처리 전에 생긴 알림은 읽지 않은 채 남아 숫자에 보인다
- [ ] Given 읽지 않은 알림이 99개와 100개, When 화면을 열면, Then 각각 "99"와 "99+"가 보인다. 스튜디오 헤더와 좁은 화면의 종도 같은 숫자와 알림함을 보인다. 비로그인이면 종이 없고 API는 401이다
- [ ] Given 팔로우한 채널 페이지, When 팔로우 버튼 옆의 종을 누르면, Then 채널 알림이 꺼지고 다시 누르면 켜지며 새로고침해도 유지된다. 취소했다가 다시 팔로우하면 켜져 있다. 이미 팔로우하던 채널은 켜진 것으로 시작한다. 팔로우하지 않은 채널에 부르면 409 `NOT_FOLLOWING`, 자기 채널은 400, 없는 채널은 404다
- [ ] Given 회원 A와 B, When A가 알림함을 열거나 채널 알림을 끄면, Then B의 알림과 설정은 그대로다. A가 팔로우를 취소하거나 알림을 꺼도 A가 이미 받은 알림은 남는다
- [ ] Given 목록을 받지 못함, When 종을 열면, Then "알림을 불러오지 못했습니다"와 "다시 시도"가 보이고 숫자는 남는다. 더 보기가 실패하면 받은 목록이 남는다. 채널 알림을 바꾸지 못하면 버튼이 원래대로 돌아가고 "알림 설정을 바꾸지 못했습니다"가 보인다
- [ ] Given 만든 지 30일이 지난 방송의 알림 1,001개와 29일 된 알림, When 지우기 작업이 서버 2대에서 돌면, Then 한 대만 지우고 30일 지난 것만 모두 없어진다

PRD: docs/result/prd/viewer.md

---

## #176 사이트를 열어 두면 새 알림이 바로 뜬다

로그인한 회원이 보고 있는 탭에 새 알림을 SSE로 보낸다. 새로고침 없이 종의 숫자가 늘고 짧은 안내가 5초 보인다. **승인 루프** — 오래 열린 HTTP 연결을 처음 쓰고, 서버 2대 사이에서 받을 회원에게만 보내는 규칙을 새로 만든다(PRD viewer V8).

**선행**: #175

## 건드리는 것
- 저장 구조: 테이블 없음. Redis Pub/Sub 채널 `notification:new`
- API: `GET /api/me/notifications/stream`(SSE) 추가
- 고칠 기존 파일: #175의 만드는 작업과 종 부품, `infra/nginx/nginx.conf`, `CLAUDE.md`(프로젝트 전제의 "가상 스레드" 값), 관련 테스트. 연결이 닫힐 때의 오류를 막는 데 필요하면 `SecurityConfig.java`와 공통 예외 처리도 고친다. 이때 다른 경로의 권한은 바뀌지 않는다

## 이 이슈에서 정한 것
- `CLAUDE.md`의 "가상 스레드" 값을 "사용 안 함(채팅·알림 전송 일부에서만 직접 띄운다)"로 바꾼다. 2026-12-24 사용자가 확인했다
- nginx의 IP당 알림 연결은 채팅(`chat_per_ip`)과 다른 영역으로 센다

## Acceptance Criteria
- [ ] Given 서로 다른 서버에 붙은 팔로워 2명과 팔로우하지 않은 회원 1명, When 한 서버가 알림을 만들면, Then 팔로워 2명의 화면에서만 새로고침 없이 숫자가 1 늘고 채널 이름과 제목이 보인다. 안내는 5초 뒤 사라지고, 누르면 채널 페이지로 간다
- [ ] Given 안내가 보이는 중, When 다른 알림이 오면, Then 안내가 새것으로 바뀌고 숫자는 모두 센다. 그 채널 페이지를 보고 있으면 숫자만 늘고 안내는 없다. 알림함이 열려 있으면 목록 맨 위에 들어가고 바로 읽음이 된다
- [ ] Given 알림이 커밋된 뒤 안 읽은 것을 읽고, 그다음 같은 알림이 연결로 옴, When 숫자를 세면, Then 한 번만 센다. 알림함에서 이미 읽은 알림이 늦게 와도 숫자가 되살아나지 않는다
- [ ] Given 탭을 가림, When 그사이 알림이 오고 탭으로 돌아오면, Then 가려진 동안은 연결이 없고, 돌아오면 숫자가 맞으며 지난 안내는 뜨지 않는다
- [ ] Given 연결이 끊기거나 서버가 502를 줌, When 서버가 돌아오면, Then 화면이 다시 붙고 그사이 온 알림까지 숫자가 맞는다. 다시 여는 간격은 1초에서 시작해 30초를 넘지 않는다. 다시 열기 전에 안 읽은 것을 읽지 못하면 연결을 열지 않고 기다린다
- [ ] Given 로그인이 풀린 회원, When 다시 붙으려 하면, Then 더 시도하지 않고 로그아웃한 화면이 된다. 비로그인으로 스트림을 부르면 401이다. 연결은 30분마다 닫히고 로그인한 회원은 다시 붙는다. 닫힐 때 그사이 로그아웃한 회원의 연결까지 서버에 경고나 오류 로그가 남지 않는다
- [ ] Given 받지 못하는 연결 하나와 정상 연결 하나, When 알림을 보내면, Then 정상 연결은 바로 받는다. 받지 못하는 연결은 25초 신호가 두 번 지나기 전에 목록에서 빠지고 더 보내지 않는다
- [ ] Given Redis 발행이 실패함, When 알림을 만들면, Then 알림은 알림함에 남고 방송과 채팅은 그대로다. 다음에 화면을 다시 보면 숫자에 들어 있다
- [ ] Given nginx를 거친 연결, When 70초 동안 알림이 없다가 하나 오면, Then 연결이 유지되어 바로 온다. 한 IP의 알림 연결 11번째는 429이고, 그때도 채팅 연결은 10개까지 된다
- [ ] Given 알림 연결이 열려 있음, When 서버를 내리면, Then 연결이 먼저 닫힌다. 받지 못하는 연결이 있어도 알림 연결 때문에 5초 넘게 기다리지 않는다
- [ ] Given OBS에 얹는 화면(채팅창·후원 알림·TTS), When 알림이 오면, Then 연결도 안내도 없다

PRD: docs/result/prd/viewer.md

---

# 채널 이미지 (#62, #177·#178)

> 상태: **확정, GitHub 등록 완료** (2026-12-24). 큰 이슈 #62 아래에 #177·#178을 둔다. #117은 #178로 옮기고 닫았다. 라벨 `channel`.
> 근거: `docs/result/spec-fixed.md` 3절 "채널 이미지", `docs/result/prd/channel.md` C6·C7

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 177 | 채널에 프로필 이미지와 배너를 올린다 | 없음 | 승인 |
| 178 | 방송 카드에 직접 올린 미리보기 이미지를 보인다 | #177 | 자율 |

둘로 나눈 이유: #177이 저장·확인·정리·자르기를 모두 처음 만들어 이미 PR 하나로 볼 수 있는 만큼 크다. #178은 그것을 가져다 방송하기 화면과 방송 카드에 잇는다.

---

## #177 채널에 프로필 이미지와 배너를 올린다

스트리머가 채널 관리에서 프로필 이미지와 배너를 올리고 바꾸고 지운다. 프로필은 채널이 보이는 모든 자리에, 배너는 채널 페이지와 내 채널 홈에 보인다. **승인 루프** — 사용자가 보낸 파일을 처음 받아 저장하고, 쓰지 않는 파일을 지우는 작업과 서버 2대에서 세는 하루 한도를 새로 만든다(PRD channel C6·C7).

AC가 10개를 넘지만 나누지 않는다. 프로필과 배너는 크기와 보이는 자리만 다르고 같은 API와 화면 부품을 쓴다.

**선행**: 없음

## 건드리는 것
- 저장 구조: `channel.profile_image`·`channel.banner_image` 열 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음), Docker 볼륨 `channel-images`(api-1·api-2 읽기·쓰기, nginx 읽기 전용), 올린 횟수를 세는 Redis 키와 정리 작업 잠금 키
- API: `PUT·DELETE /api/studio/images/{kind}`(`profile`·`banner`) 추가. 채널 응답에 `images: {profile, banner}`, 방송 목록·전체 방송·방송 검색·팔로잉 목록·채널 검색 항목과 `GET /api/members/me`에 `profileImage` 추가. 새 오류 코드 `IMAGE_INVALID`(400)·`IMAGE_TOO_LARGE`(413)·`IMAGE_RATE_LIMITED`(429)·`IMAGE_STORE_UNAVAILABLE`(503)
- 고칠 기존 파일: `compose.yml`, `backend/Dockerfile`(폴더 권한), `infra/nginx/nginx.conf`, `Channel.java`·`ChannelResponse.java`·`ChannelService.java`·`ChannelMapper.java`·`ChannelMapper.xml`·`ChannelSearchItem.java`, `BroadcastListItem.java`·`BroadcastListRow.java`·`BroadcastMapper.xml`, `FollowingChannel.java`·`FollowService.java`·`FollowMapper.xml`, `MemberController.java`·`MemberService.java`·`MemberMapper.java`·`MemberMapper.xml`(내 정보 조회만), `ErrorCode.java`, `frontend/src/api`의 응답 타입, `ChannelManagePage.tsx`, `MyChannelPage.tsx`, `ChannelPage.tsx`, `LiveCard.tsx`, `HomePage.tsx`, `LivesPage.tsx`, `Sidebar.tsx`, `FollowingPage.tsx`, `SearchPage.tsx`, `Header.tsx`, `StudioHeader.tsx`와 스타일, 관련 테스트

## 이 이슈에서 정한 것
- 응답에 필드가 늘어 깨지는 기존 테스트는 필드를 더해 고친다. 다른 기대값은 바꾸지 않는다
- 이미지 올리기는 Docker로 띄운 화면(:8000)에서 확인한다. Vite 개발 서버에서는 기본 그림이 보인다
- 채널 관리의 배너 안내를 "내 채널에 배너를 한 장 등록할 수 있습니다"와 "파일 형식: JPG, PNG, WebP (5MB 이하)"로 바꾸고, 프로필에도 파일 형식 안내를 붙인다. 버튼은 배너가 없으면 "배너 추가", 있으면 "배너 수정"이다
- 자른 결과는 Chrome에서 세로로 찍은 사진, 투명한 PNG, WebP로 한 번씩 확인해 시나리오 문서에 적는다

## Acceptance Criteria
- [ ] Given 채널 관리, When 1600×900 JPEG를 프로필로 고르면, Then 가운데가 잘린 정사각형이 먼저 보이고 아직 저장되지 않는다. "저장"을 누르면 320×320으로 저장되어 채널 관리·내 채널·본인의 두 헤더에 바로 보인다. "취소"를 누르면 앞의 이미지로 돌아간다
- [ ] Given 프로필을 올린 채널, When 다른 사람이 화면을 새로 열면, Then 채널 페이지, 방송 카드(메인·전체 방송·검색·팔로잉), 왼쪽 팔로잉 목록, 팔로잉 화면, 채널 검색 결과에 보인다. 올리지 않은 채널과 불러오지 못한 자리에는 기본 그림이 보인다
- [ ] Given 배너를 올린 채널, When 채널 페이지와 내 채널 홈을 열면, Then 1200×300 비율의 배너가 보인다. 배너가 없거나 불러오지 못하면 빈자리도 없다. 배너가 없는 스트리머와 운영자의 내 채널 홈에는 "배너 설정하기"가 보이고 채널 관리로 간다. 스튜디오 약관에 동의하기 전에도 보이고, 누르면 약관부터 묻는다. 일반 회원에게, 그리고 채널을 읽는 중이거나 읽지 못했을 때는 보이지 않는다
- [ ] Given 이미지가 있는 채널, When 새로 올리면, Then 주소가 바뀌고 새 이미지가 보인다. "삭제"를 누르면 확인 창 없이 기본 그림이 되거나 배너 자리가 없어진다. 지우지 못하면 이미지가 그대로 있고 이유가 보인다. 고른 파일이 있는 동안에는 "삭제"가 없다. 없는 것을 지우는 API도 200이다. 프로필을 바꿔도 배너와 채널 이름·소개는 그대로다
- [ ] Given GIF, 5MB를 넘는 파일, 2,500만 화소를 넘는 파일, 잘라서 79×79가 되는 파일, 글자 파일의 이름을 .jpg로 바꾼 것, When 고르면, Then 서버로 보내지 않고 각각 다른 이유가 보인다. 앞의 이미지는 그대로다
- [ ] Given API를 직접 부름, When JPEG가 아닌 본문, 321×321, 비율이 맞지 않는 320×200, 79×79를 보내면, Then 400 `IMAGE_INVALID`이고 DB와 폴더는 그대로다. 1MB를 넘으면 413이고, 크기가 정한 값을 넘는 이미지는 그림을 풀지 않고 거절한다. 80×80과 1픽셀 어긋난 비율은 저장된다
- [ ] Given 촬영 위치가 들어 있고 끝에 다른 데이터가 붙은 JPEG, When 저장하면, Then 저장된 파일에는 둘 다 없다
- [ ] Given 비로그인·일반 회원·약관에 동의하지 않은 스트리머, When 올리기나 지우기를 부르면, Then 각각 401·403·403이다. 스트리머가 부르면 언제나 자기 채널만 바뀐다. `profile`·`banner`가 아닌 종류는 400 `INVALID_INPUT`이다
- [ ] Given 한 채널이 1분 안에 5번 올림, When 서버 2대 중 어느 쪽으로든 한 번 더 올리면, Then 429 `IMAGE_RATE_LIMITED`이고 앞의 이미지가 남는다. 1분이 지나면 된다. 24시간 안의 21번째도 429다. 400으로 거절된 것도 횟수에 들고, 지우기와 다른 채널은 막히지 않는다
- [ ] Given 폴더에 쓸 수 없음, When 올리면, Then 503 `IMAGE_STORE_UNAVAILABLE`이고 앞의 이미지가 그대로 보이며 고른 파일이 남아 다시 누를 수 있다
- [ ] Given 쓰이는 파일, 만든 지 1시간이 지난 쓰이지 않는 파일, 방금 만든 쓰이지 않는 파일, When 정리 작업이 서버 2대에서 돌면, Then 한 대만 돌고 가운데 것만 지워진다. DB를 읽지 못하면 아무것도 지우지 않는다
- [ ] Given nginx, When `/images/{22자}.jpg`를 부르면, Then 1년 동안 담아 두라는 헤더와 `nosniff`가 붙은 JPEG가 온다. 임시 파일, 폴더 목록, 그 밖의 이름은 404다. 방송 목록과 채널 조회의 DB·Redis 왕복 수와 nginx 캐시 키는 그대로다

PRD: docs/result/prd/channel.md

---

## #178 방송 카드에 직접 올린 미리보기 이미지를 보인다

스트리머가 방송하기 화면에서 미리보기 이미지를 올리면 방송 카드에 자동 썸네일 대신 보인다. 지우면 썸네일로 돌아간다. #177가 만든 저장·확인·자르기에 종류 하나를 더하고 화면을 잇는다.

**선행**: #177

## 건드리는 것
- 저장 구조: `channel.preview_image` 열 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음). 정리 작업이 이 열도 본다
- API: `PUT·DELETE /api/studio/images/{kind}`에 `preview` 추가. 채널 응답의 `images`에 `preview`, 방송 목록·전체 방송·방송 검색·팔로잉 목록 항목에 `previewImage` 추가
- 고칠 기존 파일: #177의 이미지 종류·정리 작업, `Channel.java`·`ChannelResponse.java`·`ChannelMapper.xml`, `BroadcastListItem.java`·`BroadcastListRow.java`·`BroadcastMapper.xml`, `FollowingChannel.java`·`FollowService.java`·`FollowMapper.xml`, `ChannelService.java`·`ChannelMapper.java`, `frontend/src/api`의 응답 타입, #177의 이미지 고르기·이미지 부품, `LiveCard.tsx`와 이를 쓰는 네 화면(`HomePage.tsx`·`LivesPage.tsx`·`SearchPage.tsx`·`FollowingPage.tsx`), `StudioBroadcastPage.tsx`와 스타일, 관련 테스트

## 자율 루프를 멈추는 조건
- 위 "건드리는 것"에 없는 저장 구조·API·기존 파일이 필요해진다
- 방송 목록 경로의 DB·Redis 왕복 수, `nginx.conf`, `ThumbnailFiles.java`·`ThumbnailRound.java`를 고쳐야 한다
- 기존 테스트의 기대값을 바꿔야 한다 (응답에 새 필드를 더하는 것은 예외)

## Acceptance Criteria
- [ ] Given 방송하기 화면, When 1920×1080 이미지를 고르고 저장하면, Then 1280×720으로 저장되어 칸에 보이고 새로고침해도 남는다. 5초마다 다시 읽는 중에 저장해도 옛 이미지로 돌아가지 않는다. 고르기·취소·거르는 이유는 프로필과 같고, 319×180은 너무 작다고 거절된다
- [ ] Given 방송 중이고 미리보기 이미지가 있는 채널, When 메인·전체 방송·검색·팔로잉 화면을 새로 열면, Then 카드에 자동 썸네일 대신 그 이미지가 보인다. 없는 채널은 지금처럼 썸네일이 보인다
- [ ] Given 미리보기 이미지를 불러오지 못함, When 카드를 그리면, Then 썸네일이 보이고, 썸네일도 없으면 기본 그림이 보인다
- [ ] Given 미리보기 이미지가 있는 채널, When 방송을 끝내고 다시 시작하면, Then 같은 이미지가 보인다. 지우면 화면을 새로 열 때 바로 썸네일이 보인다(그동안에도 썸네일은 5분마다 만들어진다)
- [ ] Given 만든 지 1시간이 지난 미리보기 이미지, When 정리 작업이 돌면, Then 쓰이는 것은 남고 바꾸거나 지운 것은 없어진다
- [ ] Given 프로필을 5번 올린 채널, When 1분 안에 미리보기 이미지를 올리면, Then 429다. 세 종류가 한도를 함께 쓴다

PRD: docs/result/prd/channel.md

---

# 라이브 분석의 시청 지표 (#179)

> 상태: **확정, GitHub 등록 완료** (2026-12-24). 검토용 #124는 이 이슈로 옮기고 닫았다. 라벨 `viewer`.
> 근거: `docs/result/spec-fixed.md` 4절 "라이브 분석의 시청 지표", `docs/result/prd/viewer.md` V9

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 179 | 라이브 분석에서 방송을 몇 명이 얼마나 봤는지 본다 | 없음 | 승인 |

하나로 두는 이유: 세는 쪽만 먼저 넣으면 볼 화면이 없고, 화면만 먼저 넣으면 채울 값이 없다.
`승인`인 이유: V1 집계 회차에 Redis 키와 쓰기를 더한다.

---

## #179 라이브 분석에서 방송을 몇 명이 얼마나 봤는지 본다

스튜디오 라이브 분석에서 비어 있는 재생수, 시청자수, 평균 시청 지속 시간, 평균 시청 지속률, 채팅 참여 비율을 채운다.
시청 주소에 무작위 번호를 붙이고, 이미 3초마다 도는 시청자 집계가 그 번호를 센다. 방송이 끝나면 숫자만 남긴다.

**선행**: 없음

## 건드리는 것
- 저장 구조: `broadcast`에 `viewers`·`plays`·`watch_seconds` 열 추가(셋 다 `null` 허용, 마이그레이션 번호는 구현할 때 main의 마지막 다음). Redis HyperLogLog `broadcast:viewers:{방송ID}`·`broadcast:plays:{방송ID}`(만료 24시간), `broadcast:stats:{방송ID}`에 필드 `counted`
- API: 새 엔드포인트 없음. `GET /api/studio/analytics/live`의 방송 항목에 `viewers`·`plays`·`averageWatchSeconds`·`retentionPercent`·`chatPercent`, 합계에 `averageWatchSeconds`를 뺀 넷을 추가. 시청 주소에 `v`·`p` 추가
- 고칠 기존 파일: `ViewerCounter.java`, `ViewerSnapshot.java`, `MediaMtxClient.java`, `BroadcastService.java`, `BroadcastMapper.java`·`BroadcastMapper.xml`, `StudioLiveAnalyticsService.java`, `LiveAnalyticsBroadcast.java`, `LiveAnalyticsResponse.java`, `infra/nginx/nginx.conf`, `LivePlayer.tsx`, `StudioLiveAnalyticsPage.tsx`, `liveAnalyticsCsv.ts`, `api/liveAnalytics.ts`, 관련 테스트
- 기대값을 바꿔도 되는 기존 테스트: `StudioLiveAnalyticsPage.test.tsx`에서 빈칸이 0이기를 기대하는 것과 CSV 전체를 비교하는 것, `ChannelPage.test.tsx`에서 `loadSource`의 주소가 정확히 같기를 기대하는 것(주소 앞부분과 `v`·`p`의 모양을 함께 확인하게 고친다). 그 밖의 백엔드 테스트는 레코드에 늘어난 값만 채우고 기대값은 그대로 둔다

## 이 이슈에서 정한 것
- 회차마다 지금 보고 있는 세션의 번호를 모두 다시 넣는다 — 한 번 실패해도 다음 회차에서 잡힌다. 버린 대안: 처음 보는 세션만 넣기 — 놓친 시청자를 끝까지 세지 못한다
- 판을 공개한 뒤에 넣는다 — 통계가 실패해도 동시 시청자 수에 영향이 없다. 버린 대안: 공개하는 스크립트 안에서 넣기 — 보고 있는 수만큼 스크립트가 길어져 Redis를 막는다
- `query`에는 시청자가 넣은 아무 값이나 온다. `v`와 `p`가 각각 하나씩 있고 `[A-Za-z0-9_-]` 22자일 때만 쓰고, 나머지는 조용히 뺀다. `query`는 어떤 로그에도 적지 않는다
- 만료를 다시 거는 것은 이미 있는 키에만 된다. 번호가 하나도 들어오지 않은 방송은 키가 없고, `counted`가 있으면 0, 없으면 `null`로 남긴다
- 번호는 `HlsPlayer` 안에서 붙인다 — 버린 대안: `hlsUrl`에서 붙이기 — 화면을 다시 그릴 때마다 주소가 바뀌어 영상이 끊긴다
- 화면에서 "0"은 세었더니 없는 것, "-"는 값이 없는 것이다. 방송이 없는 기간도 옆 칸들처럼 "-"다
- 여러 서버: 집계는 한 회차에 한 대만 하고(V1 잠금), 잠금이 어긋나 두 대가 함께 넣어도 같은 값이라 개수가 같다

## Acceptance Criteria
- [ ] Given 진행 중 방송을 같은 `v`로 새로고침해 `p`만 다른 세션 2개와 다른 `v`의 세션 1개가 보고 있다, When 집계가 돌고 방송이 끝난다, Then 그 방송에 `viewers` 2, `plays` 3이 남고 두 Redis 키가 지워진다
- [ ] Given 같은 세션들이 보고 있다, When 집계가 여러 회차 돌고 서버 2대가 번갈아 맡는다, Then `viewers`와 `plays`는 한 회차만 돌았을 때와 같다
- [ ] Given `query`가 없는 세션, `v`만 있는 세션, 모양이 다른 `v`의 세션, 바이트가 0인 세션이 있다, When 집계가 돈다, Then 이 세션들은 `viewers`·`plays`에 들어가지 않고 동시 시청자 수는 지금 규칙대로 센다
- [ ] Given 같은 채널을 같은 IP에서 번호가 다른 세션 7개와 번호 없는 세션 3개가 보고 있다, When 집계가 여러 회차 돈다, Then `viewers`는 5다
- [ ] Given 번호를 넣는 Redis 요청이 실패한다, When 집계가 돈다, Then 동시 시청자 수는 새 값으로 공개되고, 다음 회차가 성공하면 그 시청자가 세진다
- [ ] Given 평균 동시 시청자가 0.4명인 1시간 방송이 있다, When 방송이 끝난다, Then `watch_seconds`는 1440이고 분석의 시청 시간도 24분이다
- [ ] Given 동시 시청자 수는 공개됐지만 번호 넣기가 끝까지 실패한 방송과, 번호 넣기는 성공했지만 아무도 보지 않은 방송이 있다, When 둘이 끝난다, Then 앞의 방송은 `viewers`·`plays`가 `null`이고 뒤의 방송은 0이다
- [ ] Given 방송이 끝날 때 Redis가 실패한다, When 개수를 읽지 못한다, Then 방송은 진행 중으로 남고 다음 1분 대조가 값과 함께 끝낸다. When 읽기는 됐고 키 삭제만 실패한다, Then 방송은 값과 함께 끝나고 채팅도 닫힌다
- [ ] Given 1시간 방송(재생수 6, 시청자수 4, 시청 시간 7200초, 채팅 참여자 1), 2시간 방송(재생수 1, 시청자수 1, 시청 시간 10000초, 채팅 참여자 3), 이 기능 전에 끝난 방송(채팅 참여자 2)이 있다, When 분석을 조회한다, Then 앞의 둘은 지속 시간 1800초·7200초, 지속률 50.0·100.0, 참여 비율 25.0·100.0이고, 예전 방송은 셋 다 `null`이다. 합계는 `plays` 7, `viewers` 5, 지속률 66.7, 참여 비율 40.0이다. 10초 방송(시청자수 3, 시청 시간 10초)은 지속 시간 3초, 지속률 33.3이다
- [ ] Given 진행 중 방송이 있다, When 분석을 조회한다, Then 그 방송의 다섯 값은 `null`이고 화면에 "-"로 보인다
- [ ] Given 위의 세 방송이 있는 기간, When 라이브 분석 화면을 열고 CSV를 내려받는다, Then 숫자 칸은 재생수 "7회", 시청자수 "5명"(작은 글자 "방송별 합계"), 평균 시청 지속률 "66.7%", 채팅 참여자 "6명 (40%)"이다. 표의 첫 방송은 재생수 6, 총 시청자 4, 평균 시청 지속 시간 00:30:00이고 예전 방송은 셋 다 "-"다. CSV의 새 다섯 열은 첫 방송이 `6,4,00:30:00,50,25`, 예전 방송이 `,,,,`다
- [ ] Given 시청 화면과 스튜디오 방송하기 화면, When 영상을 열고 일시정지했다가 다시 재생하고, 화면이 5초마다 다시 조회하고, 새로고침하고, 다른 채널에 갔다가 돌아온다, Then 시청 주소의 `v`는 계속 같다. `p`는 새로고침할 때와 채널을 옮길 때만 바뀌고, 다시 조회할 때 영상을 새로 열지 않는다. `localStorage`를 쓸 수 없어도 영상은 재생된다
- [ ] Given 전체 스택에서 `v`·`p`가 붙은 주소로 영상을 본다, When nginx 접속 기록과 앱 로그, MediaMTX 로그를 본다, Then 번호가 남아 있지 않고 영상은 지금처럼 재생된다

AC가 10개를 넘는 이유: 세는 곳, 남기는 곳, 보이는 곳이 한 줄로 이어져 있어 나누면 앞쪽은 확인할 화면이 없다. 새 화면과 엔드포인트가 없어 PR 하나로 볼 수 있다.

PRD: docs/result/prd/viewer.md

---

# 소셜 로그인 (#182, #180·#181)

> 상태: **확정, GitHub 등록 완료** (2026-12-24). 큰 이슈 #182 아래에 #180·#181을 둔다. 검토용 #58은 #182로 옮기고 닫았다. 라벨 `member`.
> 근거: `docs/result/spec-fixed.md` 2절 "소셜 로그인", `docs/result/prd/member.md` M5

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 180 | Google·Kakao·Naver 계정으로 가입하고 로그인한다 | 없음 | 승인 |
| 181 | 내 정보에서 소셜 계정을 연결하고 해제한다 | #180 | 승인 |

둘로 나눈 이유: #180이 회사와 주고받는 확인, 회원 테이블 변경, 가입 막기를 처음 만들어 이미 PR 하나로 볼 수 있는 만큼 크다. #181은 그 위에 본인 확인과 "마지막 로그인 방법" 규칙을 더한다.
둘 다 `승인`인 이유: #180은 로그인 경계를, #181은 동시에 해제할 때 깨지는 규칙을 처음 만든다.
회사에 앱을 등록하지 않아도 두 이슈를 끝낼 수 있다. 자동 테스트는 가짜 회사 서버로 하고, 실제 로그인 확인은 `build-order.md`의 "앱을 등록한 뒤 할 일"에 둔다.

---

## #180 Google·Kakao·Naver 계정으로 가입하고 로그인한다

모양만 있던 소셜 로그인 버튼을 잇는다. 연결된 계정이면 바로 로그인하고, 처음이면 닉네임만 정하고 가입한다.
회원가입을 막는 설정도 여기서 만든다. 이메일 가입과 소셜 첫 가입을 함께 막는다.

**선행**: 없음

## 건드리는 것
- 저장 구조: 테이블 `social_account` 추가, `member.email`·`password_hash`를 `null` 허용으로 바꾸고 둘이 함께 있거나 함께 없어야 한다는 CHECK 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음). 세션에 진행 중인 요청과 닉네임을 기다리는 가입, 로그인한 시각
- API: `GET /api/auth/social`, `POST /api/auth/social/{provider}/start`, `GET /api/auth/social/{provider}/callback`, `POST /api/auth/social/signup` 추가. 새 오류 코드 `SIGNUP_CLOSED`(403), `SOCIAL_SIGNUP_EXPIRED`(409), `MEMBER_PASSWORD_NOT_SET`(409), `SOCIAL_PROVIDER_NOT_FOUND`(404)
- 고칠 기존 파일: `build.gradle.kts`(`spring-security-oauth2-client`)와 `gradle.lockfile`, `AuthController.java`(세션에 넣는 코드를 함께 쓰게 뺀다), `MemberService.java`, `MemberMapper.java`·`MemberMapper.xml`, `SecurityConfig.java`, `ErrorCode.java`, `application.yml`과 테스트용 `config/application.yml`(가입을 연다), `compose.yml`, `.env.example`, `infra/nginx/nginx.conf`, `CLAUDE.md`(프로젝트 전제의 개인정보 항목), `router.tsx`, `LoginPage.tsx`, `SignUpPage.tsx`, `MyPage.tsx`, `SocialLoginButtons.tsx`, `api/auth.ts`, `api/members.ts`, 관련 테스트

## 이 이슈에서 정한 것
- 기술 결정은 PRD M5를 따른다. `oauth2Login()` 필터는 켜지 않는다
- 연결 목적의 시작은 만들지 않는다. 돌아오기는 로그인 목적만 다룬다. 연결은 #181에서 더한다
- 소셜로 가입한 회원의 내 정보는 이메일 칸에 "없음"을 보이고 비밀번호 변경 칸을 숨긴다. 스트리머 신청 목록 API의 `email`은 `null`이다
- nginx 접속 기록에서 `?` 뒤를 빼는 형식은 #179와 같은 것을 쓴다. 먼저 하는 이슈가 만든다
- 가입 화면에도 소셜 버튼을 둔다. 지금은 로그인 화면에만 있다
- 테스트 설정에서 가입을 열어 가입 API를 쓰는 기존 통합 테스트가 그대로 통과하게 한다. 가입을 닫은 경우만 따로 설정을 바꿔 확인한다
- 로컬 `.env`에 `APP_SIGNUP_ENABLED=true`가 없으면 회원가입이 막힌다. 합칠 때 사용자에게 알린다

## Acceptance Criteria
- [ ] Given Google만 등록 값이 있고 가입이 열려 있다, When 로그인 화면과 가입 화면을 연다, Then 두 화면 모두 Google 버튼만 보이고, 등록 값이 하나도 없으면 소셜 로그인 구역이 보이지 않는다
- [ ] Given 처음 보는 소셜 계정, When 버튼을 누르고 회사 로그인을 마친다, Then 닉네임 화면이 열리고 아직 비로그인이며(`GET /api/members/me`가 401), 닉네임을 정하면 가입과 로그인이 함께 되고 `email`은 `null`이다
- [ ] Given 연결된 소셜 계정, When 회사 로그인을 마친다, Then 그 회원으로 로그인되어 메인 화면이 열리고, 돌아오기 전후의 세션 ID가 다르며 세션의 유휴 만료는 7일이다
- [ ] Given 세 회사의 설정, When 시작을 부른다, Then 이동할 주소에 `scope=openid`, 무작위 state·nonce, `code_challenge_method=S256`, 설정한 돌아오는 주소가 들어 있고, 요청의 Host를 바꿔도 돌아오는 주소는 같다
- [ ] Given 진행 중인 로그인, When state가 다르거나 회사가 다른 요청이 돌아온다, Then `/login?social=expired`로 가고 진행 중인 로그인은 그대로 남아 끝낼 수 있다. 끝낸 요청을 다시 열면 `/me/profile?social=expired`로 가고 "이미 끝났거나 시간이 지난 요청입니다"가 보인다
- [ ] Given 가짜 회사 서버가 서명·발급자·대상·만료·nonce 중 하나가 틀린 ID 토큰을 준다, When 돌아온다, Then 다섯 경우 모두 `/login?social=failed`로 가고 로그인되지 않는다
- [ ] Given 회사 화면에서 취소했거나, 회사가 3초 안에 답하지 않거나, 시작한 지 10분이 지났다, When 돌아온다, Then 차례로 `cancelled`, `failed`, `expired`로 가고 화면에 이유가 보이며 다시 누를 수 있다
- [ ] Given 닉네임 화면, When 이미 있는 닉네임을 넣는다, Then "이미 사용 중인 닉네임입니다"가 보이고 다른 닉네임으로 가입할 수 있다. 10분이 지나 제출하면 로그인 화면으로 가서 시간이 지났다고 알린다
- [ ] Given 같은 소셜 계정으로 서로 다른 브라우저 두 곳에서 닉네임을 정하는 중이다, When 가입을 동시에 2번 보낸다, Then 회원은 하나만 생기고 두 요청 모두 그 회원으로 로그인된다
- [ ] Given 가입을 막은 설정, When 이메일로 가입하거나 처음 보는 소셜 계정으로 돌아온다, Then 앞은 403 `SIGNUP_CLOSED`, 뒤는 `/login?social=signup_closed`이고 회원이 생기지 않는다. 연결된 회원은 로그인되고, 화면에는 회원가입 링크와 양식이 보이지 않는다. 설정 값이 없거나 비었을 때도 막힌다
- [ ] Given 소셜로 가입한 회원, When 내 정보를 열고 비밀번호 변경 API를 부른다, Then 이메일은 "없음"이고 비밀번호 변경 칸이 없으며 API는 409 `MEMBER_PASSWORD_NOT_SET`이다
- [ ] Given 시작만 누르고 떠난 비로그인 방문자, When 세션의 유휴 만료를 본다, Then 10분이고 Redis 키의 남은 시간은 15분을 넘지 않는다. 로그인한 회원의 세션은 시작을 눌러도 7일 그대로다
- [ ] Given 전체 스택에서 소셜 로그인을 한 번 했다, When nginx 접속 기록과 앱 로그를 본다, Then 인가 코드, state, 시크릿, 토큰, 소셜 계정의 회원 번호가 남아 있지 않다

AC가 10개를 넘는 이유: 로그인은 정상 흐름보다 막아야 할 경우가 많고, 나누면 확인이 빠진 로그인이 먼저 합쳐진다.

PRD: docs/result/prd/member.md

---

## #181 내 정보에서 소셜 계정을 연결하고 해제한다

이메일로 가입한 회원도 소셜 계정으로 들어올 수 있게 하고, 소셜로 가입한 회원은 다른 회사 계정을 더해 둘 수 있게 한다.

**선행**: #180

## 건드리는 것
- 저장 구조: 없음. 세션의 진행 중인 요청에 목적(연결)과 회원 id를 더한다
- API: `GET /api/me/social`, `POST /api/me/social/{provider}/start`, `POST /api/me/social/{provider}/unlink` 추가. 돌아오기가 연결 목적도 다룬다. 새 오류 코드 `SOCIAL_PROVIDER_LINKED`(409), `SOCIAL_LAST_LOGIN_METHOD`(409), `RECENT_LOGIN_REQUIRED`(403)
- 고칠 기존 파일: #180에서 만든 컨트롤러와 서비스, `MemberService.java`(현재 비밀번호 확인과 다른 세션 지우기를 함께 쓰게 뺀다), `MemberMapper.java`·`MemberMapper.xml`, `ErrorCode.java`, `MyPage.tsx`, `api/members.ts`, 관련 테스트

## 이 이슈에서 정한 것
- 기술 결정은 PRD M5의 "연결", "본인 확인", "해제"를 따른다
- 해제는 회원 행을 잠그고 남는 로그인 방법을 센다. 버린 대안: 조건부 DELETE 한 문장 — 두 요청이 서로 다른 행을 지워 둘 다 통과한다
- 내 정보에는 켜진 회사와 이미 연결한 회사를 보인다. 꺼졌고 연결도 없는 회사는 보이지 않는다

## Acceptance Criteria
- [ ] Given 이메일로 가입한 회원, When 현재 비밀번호를 넣고 Google 연결을 마친다, Then 내 정보에 연결됨으로 보이고, 로그아웃한 뒤 Google로 로그인하면 같은 회원이다
- [ ] Given 이메일로 가입한 회원, When 틀린 비밀번호로 연결이나 해제를 시작한다, Then `MEMBER_PASSWORD_MISMATCH`이고, 5번 틀리면 로그인과 함께 15분 막힌다. 비밀번호를 빼면 400이고 횟수에 세지 않는다
- [ ] Given 소셜로 가입한 회원, When 로그인한 지 10분 안에 다른 회사를 연결한다, Then 연결된다. 10분이 지났으면 403 `RECENT_LOGIN_REQUIRED`이고 "다시 로그인한 뒤 바꿀 수 있습니다"가 보인다
- [ ] Given 다른 회원에게 연결된 소셜 계정, When 내 계정에 연결한다, Then `/me/profile?social=already_linked`로 가서 이유가 보이고 두 회원의 연결은 그대로다
- [ ] Given 이미 Google을 연결한 회원, When Google 연결을 다시 시작한다, Then 409 `SOCIAL_PROVIDER_LINKED`다. 서로 다른 브라우저 두 곳에서 함께 시작해 서로 다른 계정으로 돌아오면 먼저 온 것만 연결되고 뒤의 것은 `already_linked`다
- [ ] Given 연결을 시작한 뒤 로그아웃했거나 다른 회원으로 로그인했다, When 회사에서 돌아온다, Then 로그아웃했으면 `/login?social=expired`, 다른 회원이면 `/me/profile?social=expired`로 가고 누구에게도 연결되지 않는다
- [ ] Given 비밀번호 없이 연결 2개인 회원, When 두 연결을 동시에 해제한다, Then 하나만 해제되고 다른 요청은 409 `SOCIAL_LAST_LOGIN_METHOD`다. 서버 2대에서도 같다
- [ ] Given 비밀번호 없이 켜진 회사와 꺼진 회사를 하나씩 연결한 회원, When 켜진 회사를 해제한다, Then 409 `SOCIAL_LAST_LOGIN_METHOD`이고, 꺼진 회사는 해제된다
- [ ] Given 두 기기에서 로그인한 회원, When 한 기기에서 연결을 해제한다, Then 그 기기는 로그인이 유지되고 다른 기기는 풀리며, 해제한 계정으로는 이 회원에 로그인할 수 없다. 연결하지 않은 회사를 해제하면 204이고 다른 기기의 로그인도 그대로다
- [ ] Given 비로그인, When 연결·해제·연결 조회 API를 부른다, Then 401이다

PRD: docs/result/prd/member.md

---

# 다시보기와 동영상 (#192, #193~#196)

> 상태: **확정, GitHub 등록 완료** (2026-12-28). 큰 이슈 #192 아래에 #193~#196을 둔다. 검토용 #59는 #192로 옮기고 닫았다. 라벨 `video`.
> 근거: `docs/result/spec-fixed.md` 12절, `docs/result/prd/video.md`

| # | 제목 | 선행 | 루프 |
| --- | --- | --- | --- |
| 193 | 방송이 끝나면 다시보기가 채널 페이지에 올라오고 눌러서 본다 | 없음 | 승인 |
| 194 | 스튜디오에서 다시보기를 관리하고, 저장 공간이 차면 오래된 것부터 지워진다 | #193 | 승인 |
| 195 | 동영상을 여러 목록에서 찾고, 조회수와 보던 곳이 남는다 | #194 | 승인 |
| 196 | 스튜디오에서 동영상 파일을 올린다 | #194 | 승인 |

따로 둔 이유:
- #193: 녹화부터 재생까지 이어져야 볼 것이 생긴다. 관리와 한도까지 넣으면 PR 하나로 볼 수 없다.
- #194: 지우기와 저장 한도는 같은 삭제 작업을 쓰므로 함께 둔다. #193 위에 동시성 규칙을 더해 따로 본다.
- #195: 보는 쪽(목록·조회수·시청 기록)만 고친다. 녹화·저장·업로드와 겹치지 않는다. 조회수와 시청 기록은 같은 동영상 화면과 조회 API를 고쳐 합쳤다.
- #196: 브라우저가 저장소로 직접 올리는 새 길과 파일 검사를 처음 만든다.

모두 `승인`인 이유: #193은 서버 두 대에서 다시보기를 하나만 만드는 규칙을, #194는 여러 서버에서 지키는 저장 한도를, #195는 Redis 집계 회차와 캐시를, #196은 올리는 권한과 파일 검사를 처음 만든다.

모두 `video` 코드와 동영상 화면을 고치므로 표의 순서대로 하나씩 한다. #194를 합치기 전에는 저장 한도가 없으므로 그 전에 배포하지 않는다.

---

## #193 방송이 끝나면 다시보기가 채널 페이지에 올라오고 눌러서 본다

방송을 시작하면 녹화하고, 끝나면 앱이 영상을 다시 담아 저장소에 올린다. 채널 페이지 "이 채널의 동영상"에 보이고, 누르면 동영상 화면(`/videos/{id}`)에서 재생된다.
로컬에서는 S3와 같은 방식으로 부르는 컨테이너를 저장소로 쓴다. 실제 R2는 부르지 않는다.

**선행**: 없음

## 건드리는 것
- 저장 구조: 테이블 `video`·`video_tag` 추가, `channel.replay_setting`(처음 값 `AUTO`)과 `broadcast.replay_setting`(`null` 허용) 열 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음). Redis 키: 10초 회차의 잠금. Docker 볼륨 `recordings`·`video-images`와 로컬 저장소 볼륨. 저장소 객체 `videos/{22자}.mp4`
- API: `GET /api/videos/{id}`, `GET /api/channels/{id}/videos?offset=`(최신순) 추가. 새 오류 코드 `VIDEO_NOT_FOUND`(404)
- 고칠 기존 파일: `BroadcastService.java`(시작·종료 이벤트), `BroadcastMapper.java`·`BroadcastMapper.xml`, `MediaMtxClient.java`, `SecurityConfig.java`, `ErrorCode.java`, `application.yml`, `build.gradle.kts`(AWS SDK `s3`·`url-connection-client`)와 `gradle.lockfile`, `infra/mediamtx/mediamtx.yml`, `infra/nginx/nginx.conf`(`/video-images/`), `compose.yml`, `.env.example`, `backend/Dockerfile`(볼륨 폴더), `TestcontainersConfiguration.java`, `router.tsx`, `ChannelVideos.tsx`, `VideoCard.tsx`, `ChannelPage.tsx`, 관련 테스트

## 이 이슈에서 정한 것
- 기술 결정은 PRD VD1·VD2·VD4·VD5를 따른다. 저장 한도와 녹화 자리(VD3), 정리 회차, "다시 시도"는 #194에서 더한다
- 녹화가 시작된 시각을 `video.recorded_from`에, 녹화를 켜고 끈 때를 `recording_started_at`·`recording_stopped_at`에 남긴다. 녹화 원본을 지우면 다시 알 수 없고, #198이 이 시각으로 채팅을 맞춘다. 화면에는 보이지 않는다
- 첫 일은 로컬 저장소 고르기다. 통과 기준은 PRD 작은 결정 "로컬 저장소"다. SeaweedFS와 RustFS가 모두 안 되면 멈추고 사용자에게 묻는다. 이미지를 내려받기 전에 이름과 크기를 알리고 허락을 받는다
- 다시보기 설정 화면은 #194에서 잇는다. 이 이슈에서는 모든 채널이 처음 값(자동 공개)이고, 다른 값은 테스트에서 DB에 넣어 확인한다
- "더보기"와 "전체보기"는 이 이슈에서 잇는다. "전체보기"는 지금처럼 내 채널로 가지 않고 그 자리에서 20개씩 더 보인다
- "이 채널의 동영상"의 최신순·인기순 버튼은 조회수가 생기는 #195까지 숨긴다. 카드와 동영상 화면의 조회수는 0으로 보인다
- 합친 뒤 사용자의 `.env`에 저장소 설정이 없으면 녹화하지 않는다. 합칠 때 알린다

## Acceptance Criteria
- [ ] Given 전체 스택에서 자동 공개인 채널이 2분 방송했다, When 방송을 끝낸다, Then 5분 안에 채널 페이지 "이 채널의 동영상"에 제목·길이·태그·대표 이미지가 보이고, 비로그인으로 눌러 재생하며, 아직 받지 않은 뒷부분으로 바로 옮길 수 있다
- [ ] Given 진행 중 방송, When 종료 신호가 두 번 오고 앱 두 대가 함께 저장 작업을 돈다, Then `video` 행과 저장소 객체는 하나다
- [ ] Given 앱이 다시 담는 중이거나 올린 직후 죽었다, When 선점이 만료된 뒤(5분) 다른 앱이 회차를 돈다, Then 저장을 끝내고 객체는 하나이며, 먼저 하던 앱이 늦게 낸 결과는 버려진다. 어디서 죽었든 `recorded_from`은 고른 녹화 파일 이름의 시각이다. 저장할 때마다 앱이 죽는 영상은 5번에서 `FAILED`로 멈춘다
- [ ] Given 다시보기 설정이 `NONE`인 채널, 데모 채널, 저장소 설정이 비어 있는 앱, When 방송을 시작하고 끝낸다, Then 녹화 파일과 `video` 행이 생기지 않고 방송과 시청은 그대로 된다
- [ ] Given 녹화를 켠 지 30분이 지났거나 파일이 1.5GB에 닿은 방송, When 10초 회차가 돈다, Then 녹화만 꺼지고 송출과 시청은 이어진다. 만든 영상은 30분·1.5GB를 넘지 않고 "방송의 일부만 저장되었습니다"가 보인다
- [ ] Given 시작 이벤트를 놓쳤거나 방송 중에 MediaMTX가 다시 떠 녹화 설정이 사라졌다, When 10초 회차가 돈다, Then 녹화가 켜진다. 종료 이벤트를 놓친 방송도 회차가 저장을 시작한다. 같은 채널이 끝내고 바로 다시 시작했으면 앞 방송의 끄기가 새 방송의 녹화를 끄지 않는다
- [ ] Given 녹화 길이가 59초인 방송과 60초인 방송, When 저장 작업이 돈다, Then 앞의 것은 녹화 폴더와 행이 지워지고 뒤의 것은 다시보기가 된다
- [ ] Given 저장소에 닿지 못한다, When 저장 작업이 돈다, Then 1·2·4·8분 뒤 다시 하고, 그 사이 저장소가 돌아오면 다시보기가 하나 생긴다. 5번 실패하면 `FAILED`이고 시청자에게 보이지 않는다
- [ ] Given 방송 중에 제목·카테고리·태그를 바꿨다, When 방송이 끝나 종료 이벤트가 처리된 뒤 채널의 값을 또 바꾼다, Then 다시보기에는 방송이 끝날 때의 값이 남는다
- [ ] Given 없는 동영상, 비공개, 저장 중, 저장 실패인 동영상, When 다른 사람이 연다, Then 모두 404 `VIDEO_NOT_FOUND`이고 화면에 "볼 수 없는 동영상입니다"가 보인다. 채널 주인은 저장이 끝난 자기 비공개 동영상을 본다
- [ ] Given 보고 있는 동영상의 서명 주소가 만료됐다, When 재생이 막힌다, Then 새 주소를 받아 보던 곳부터 이어진다. 저장소가 멈춰 있으면 이유와 "다시 시도"가 보인다. 앱 로그와 nginx 접속 기록에 서명 주소가 남지 않는다

AC가 10개를 넘는 이유: 녹화, 저장, 재생 중 하나라도 빠지면 볼 수 있는 것이 없다. 화면은 동영상 화면 하나와 이미 있는 목록 하나뿐이라 PR 하나로 볼 수 있다.

PRD: docs/result/prd/video.md

---

## #194 스튜디오에서 다시보기를 관리하고, 저장 공간이 차면 오래된 것부터 지워진다

스튜디오 > 콘텐츠 관리 > 동영상에서 자기 다시보기를 보고, 고치고, 공개 여부를 바꾸고, 지우고, 저장 실패를 다시 시도한다. 방송하기의 "다시보기 설정"도 잇는다.
다시보기 4GB와 동시 녹화 6개 한도를 지키고, 주인 없는 파일을 지운다.

**선행**: #193

## 건드리는 것
- 저장 구조: 테이블 `video_quota`(행 `REPLAY`·`UPLOAD`·`RECORDING`) 추가. Redis 키: 1시간 정리 회차의 잠금
- API: `GET /api/studio/videos?offset=`, `PATCH /api/studio/videos/{id}`, `DELETE /api/studio/videos/{id}`, `POST /api/studio/videos/{id}/retry`, `PUT /api/studio/replay-setting` 추가. 스튜디오 채널 응답에 `replaySetting` 추가. 새 오류 코드 `VIDEO_BUSY`(409), `VIDEO_NOT_RETRYABLE`(409)
- 고칠 기존 파일: #193에서 만든 저장 작업과 회차, `ChannelService.java`·`ChannelMapper.java`·`ChannelMapper.xml`·`ChannelResponse.java`, `ErrorCode.java`, `application.yml`, `StudioVideosPage.tsx`, `StudioBroadcastPage.tsx`, `StudioDashboardPage.tsx`, `StudioSidebar.tsx`, `ChannelManagePage.tsx`, `router.tsx`, 관련 테스트. `StudioVideoAnalyticsPage.tsx`는 지운다
- 기대값을 바꿔도 되는 기존 테스트: `StudioSidebar.test.tsx`의 "동영상 분석" 링크, `StudioLiveAnalyticsPage.test.tsx`의 "동영상 분석" 화면. 사양에서 숨기기로 한 메뉴다

## 이 이슈에서 정한 것
- 기술 결정은 PRD VD1의 "녹화 자리", VD2의 "다시 시도"·"24시간"·"정리 회차", VD3을 따른다
- "동영상 분석" 메뉴와 "영상 상단 고정" 칸은 지운다. 동영상 업로드 버튼은 #196까지 숨긴다
- 저장 한도 테스트는 설정값을 작게 바꿔 확인한다

## Acceptance Criteria
- [ ] Given 저장 중·공개·비공개·저장 실패인 다시보기가 있는 채널, When 스튜디오 동영상 목록을 연다, Then 최신순 20개씩 상태와 문구가 보이고, 저장이 끝나면 새로고침하지 않아도 10초 안에 바뀐다. 다른 채널의 것은 보이지 않는다
- [ ] Given 다시보기 설정을 "확인 후 공개"로 바꾼 채널, When 방송을 끝낸다, Then 비공개로 저장되고, 스튜디오에서 공개로 바꾸면 채널 페이지에 보인다. 방송 중에 바꾼 설정은 다음 방송부터 적용된다
- [ ] Given 저장이 끝난 다시보기, When 제목·카테고리·태그를 고친다, Then 동영상 화면에 바뀐 값이 보이고 채널의 값은 그대로다. 제목이 비었거나 50자를 넘으면 400이다. 비공개로 바꿨다 다시 공개해도 목록 순서는 처음 공개한 때 그대로다
- [ ] Given 저장이 끝난 다시보기, When 확인 창에서 지운다, Then 모든 목록에서 바로 사라지고, 객체·대표 이미지·행이 지워진다. 저장소가 멈춰 있으면 돌아온 뒤 지워진다. 다시 지워도 204이고, 저장 중이거나 방송이 아직 진행 중이면 409 `VIDEO_BUSY`다
- [ ] Given 남의 동영상, When 고치거나 다시 시도하거나 지운다, Then 앞의 둘은 404, 지우기는 204이고 동영상은 그대로다. 비로그인은 401, 일반 회원은 403이다
- [ ] Given 저장에 실패한 지 24시간 안인 다시보기, When "다시 시도"를 두 번 누른다, Then 다시보기는 하나만 생긴다. 24시간이 지났으면 녹화 폴더가 지워지고 버튼이 없으며 API는 409 `VIDEO_NOT_RETRYABLE`이다
- [ ] Given 다시보기 한도가 거의 찬 상태, When 앱 두 대에서 다시보기 두 개를 함께 저장한다, Then 어느 순간에도 행 크기의 합과 저장소에 있는 객체의 합이 한도를 넘지 않는다. 만든 지 오래된 것부터 필요한 만큼만 지워지고, 자리를 기다린 횟수와 관계없이 둘 다 저장된다
- [ ] Given 새 영상을 다시 담지 못했다, When 저장 작업이 실패한다, Then 오래된 다시보기는 하나도 지워지지 않는다
- [ ] Given 녹화 자리 6개가 찬 상태, When 두 방송이 함께 시작한다, Then 둘 다 녹화되지 않고 스튜디오에 "동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다"가 보이며 방송은 그대로 된다. 자리가 하나 남았으면 하나만 녹화된다
- [ ] Given 어느 행에도 속하지 않는 녹화 폴더, 2시간 지난 객체와 대표 이미지, When 정리 회차가 돈다, Then 그것들만 지워지고 쓰이는 파일은 남는다. DB를 읽지 못하면 아무것도 지우지 않는다

PRD: docs/result/prd/video.md

---

## #195 동영상을 여러 목록에서 찾고, 조회수와 보던 곳이 남는다

예시 데이터나 빈 화면이던 팔로잉, 전체 방송, 내 채널, 최근 시청 영상에 진짜 동영상을 보인다.
재생이 시작되면 같은 사람을 24시간에 한 번만 세고, 회원은 보던 곳부터 이어 본다.

**선행**: #194

## 건드리는 것
- 저장 구조: 테이블 `watch_history` 추가, `video`의 인기순 인덱스. Redis 키 `video:view:{동영상ID}:{사람의 해시}`(만료 24시간), 모아 둔 조회수, 1분 회차의 잠금
- API: `POST /api/videos/{id}/views`, `GET /api/videos?categoryId=&sort=&offset=`, `GET /api/me/following/videos?offset=`, `GET /api/me/watch-history?offset=`, `PUT /api/me/watch-history/{videoId}`, `DELETE /api/me/watch-history/{videoId}`, `DELETE /api/me/watch-history` 추가. `GET /api/channels/{id}/videos`에 `sort`, `GET /api/videos/{id}` 응답에 이어 볼 곳 추가
- 고칠 기존 파일: #193에서 만든 조회 서비스와 동영상 화면, #194의 삭제 작업(시청 기록을 먼저 지운다), `SecurityConfig.java`, `infra/nginx/nginx.conf`(첫 묶음 1초 캐시), `ChannelVideos.tsx`, `VideoCard.tsx`, `FollowingPage.tsx`, `LivesPage.tsx`, `MyChannelPage.tsx`, `WatchHistoryPage.tsx`, `CLAUDE.md`(전제 표의 "아직 구현 전"을 뺀다), 관련 테스트. `sampleVideos.ts`·`sampleAccount.ts`·`sampleAccount.test.ts`는 지우고, 날짜·길이·숫자 표시 함수와 그 테스트는 옮긴다
- 기대값을 바꿔도 되는 기존 테스트: `FollowingPage.test.tsx`에서 예시 동영상이 보이기를 기대하는 것

## 이 이슈에서 정한 것
- 기술 결정은 PRD VD7, "API" 절의 캐시 규칙, 작은 결정 "이어 볼 곳 저장"·"끝까지 본 것"을 따른다
- 브라우저 번호는 라이브 시청 주소에 쓰는 것(`watchUrl.ts`)을 함께 쓴다
- PR을 차례로 볼 수 있게 커밋을 조회수, 목록, 이어 보기 순서로 나눈다

## Acceptance Criteria
- [ ] Given 공개 동영상, When 같은 회원이 24시간 안에 세 번, 비로그인 브라우저 두 개가 한 번씩 재생한다, Then 조회수는 1분 안에 3 는다. 앱 두 대가 1분 회차를 함께 돌아도 두 번 더하지 않는다. 채널 주인이 본 것은 204이고 세지 않으며, 볼 수 없는 동영상이면 404다
- [ ] Given 조회를 센 뒤, When Redis 키를 본다, Then 회원 번호와 브라우저 번호가 그대로 남아 있지 않고 24시간 안에 사라진다. 번호의 모양이 틀리면 400이다
- [ ] Given Redis가 멈췄거나 시청 기록 저장이 실패한다, When 동영상을 본다, Then 조회 알림은 204이고 재생은 끊기지 않는다
- [ ] Given 동영상이 9개인 채널, When 채널 페이지를 연다, Then 4개가 보이고 "더보기"에 8개, "전체보기"에 9개가 보인다. 인기순은 조회수가 많은 순이고 같으면 최신순이다
- [ ] Given 공개 동영상 21개, When 전체 방송 > 동영상 탭을 열고 더 본다, Then 20개와 1개로 나뉘어 겹치지 않게 보이고, 카테고리로 거르고 인기순으로 볼 수 있다
- [ ] Given 팔로우한 채널의 동영상 6개, When 팔로잉 화면을 연다, Then 전체 탭에 최신 5개, 최근 동영상 탭에 6개가 보인다. 팔로우하지 않은 채널의 것은 보이지 않고 비로그인이면 401이다
- [ ] Given 내 채널, When 동영상 탭을 연다, Then 내 채널의 공개 동영상이 20개씩 보인다. 동영상이 없으면 네 화면 모두 "아직 동영상이 없습니다"가 보이고, 조회에 실패하면 그 칸만 실패를 알리고 다시 시도할 수 있다
- [ ] Given 같은 목록 주소, When 1초 안에 여러 번 부른다, Then 앱은 한 번만 불리고, 정렬이나 카테고리가 다르면 응답이 섞이지 않는다. 정해지지 않은 값이 든 주소는 담지 않는다
- [ ] Given 회원이 10분 영상을 3분까지 봤다, When 다른 기기에서 최근 시청 영상을 열고 누른다, Then 카드에 30% 막대가 보이고 3분 근처부터 재생된다. 끝까지 10초 남기고 본 동영상은 처음부터, 11초 남기고 본 것은 보던 곳부터 재생된다
- [ ] Given 시청 기록이 100개인 회원, When 새 동영상을 본다, Then 가장 오래전에 본 것이 지워지고 100개가 남는다. 이미 본 동영상을 다시 보면 맨 앞으로 오고 한 번만 나온다
- [ ] Given 시청 기록에 있는 동영상, When 비공개로 바뀐다, Then 목록에서 빠지고 다시 공개되면 보던 곳과 함께 돌아온다. 동영상이 지워지면 기록도 지워진다
- [ ] Given 두 회원의 시청 기록, When 한 회원이 하나를 지우거나 모두 지운다, Then 그 회원의 목록에서만 사라지고 그 동영상은 처음부터 재생된다. 없는 것을 지워도 204이고, 비로그인이면 401이며 재생 중 기록을 보내지 않는다
- [ ] Given 길이가 600초인 동영상, When 보던 곳을 -1, 700으로 보낸다, Then 앞은 400, 뒤는 600으로 저장된다. 볼 수 없는 동영상이면 404다

AC가 10개를 넘는 이유: 조회수, 목록, 이어 보기가 같은 동영상 화면과 조회 API를 고친다. 이어 보기는 테이블과 화면이 하나씩이라 PR 하나로 볼 수 있다.

PRD: docs/result/prd/video.md

---

## #196 스튜디오에서 동영상 파일을 올린다

스트리머가 MP4 파일을 골라 제목·카테고리·태그를 정하고 올린다. 파일은 브라우저가 저장소로 바로 올리고, 서버가 실제 파일을 확인한 뒤 공개한다.
데모 채널의 짧은 동영상도 이 길로 넣는다.

**선행**: #194

## 건드리는 것
- 저장 구조: 채널마다 `UPLOADING`을 하나만 두는 유니크 인덱스. Redis 키: 채널별 하루 올리기 횟수. 로컬 저장소의 CORS 설정
- API: `POST /api/studio/videos/uploads`, `POST /api/studio/videos/{id}/complete` 추가. `DELETE /api/studio/videos/{id}`가 올리기 취소도 맡는다. 새 오류 코드 `VIDEO_TOO_LARGE`(400), `VIDEO_STORAGE_FULL`(409), `VIDEO_UPLOAD_IN_PROGRESS`(409), `VIDEO_UPLOAD_LIMITED`(429), `VIDEO_STORE_UNAVAILABLE`(503)
- 고칠 기존 파일: #193의 저장 작업과 저장소 클라이언트, #194의 한도·삭제·정리 회차, `ErrorCode.java`, `application.yml`, `compose.yml`, `StudioVideosPage.tsx`, `StudioDashboardPage.tsx`, `VideoCard.tsx`, `demo/setup.mjs`, 관련 테스트

## 이 이슈에서 정한 것
- 기술 결정은 PRD VD6과 VD3의 업로드 부분을 따른다
- 먼저 로컬 저장소에서 서명 주소의 `If-None-Match`와 크기 제한이 지켜지는지 확인해 PRD "확인 안 함"을 고친다. `If-None-Match`가 안 되면 확인한 객체를 새 이름으로 복사한다
- 데모 영상은 `demo/setup.mjs`가 ffmpeg로 직접 만든 것만 쓴다

## Acceptance Criteria
- [ ] Given 2분짜리 MP4(H.264, AAC), When 스튜디오에서 제목을 정하고 올린다, Then 진행률이 보이고, 확인이 끝나면 공개되어 채널 페이지에서 재생된다. "다시보기" 표시는 없다. 소리가 없는 MP4도 된다
- [ ] Given 확장자만 `.mp4`인 다른 파일, H.264가 아닌 MP4, 30분을 넘는 MP4, 신고한 크기와 다른 파일, When 올리기를 마친다, Then 공개되지 않고 객체가 바로 지워져 자리가 비며 스튜디오에 이유가 보이고 "다시 시도"는 없다. 300MB를 넘는 크기로 시작하면 400 `VIDEO_TOO_LARGE`다
- [ ] Given 다른 주소나 서버의 파일을 가리키게 만든 영상 파일, When 서버가 확인한다, Then 그 주소와 파일을 읽지 않고 거절한다
- [ ] Given 확인이 끝난 동영상, When 같은 서명 주소로 다른 파일을 올린다, Then 재생되는 영상은 바뀌지 않는다
- [ ] Given 한 채널, When 시작 요청을 동시에 두 번 보낸다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_UPLOAD_IN_PROGRESS`다. "이전 것을 취소하고 올리기"를 누르면 이전 것이 지워지고 새로 시작된다. 완료를 두 번 알려도 동영상은 하나다
- [ ] Given 업로드 자리가 파일 하나만큼 남았다, When 두 채널이 동시에 시작한다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_STORAGE_FULL`이며 이미 있는 동영상은 지워지지 않는다
- [ ] Given 24시간 안에 10번 시작한 채널, When 또 시작한다, Then 429다. 취소한 것은 세고, 자리가 없거나 이미 올리는 중이라 거절된 것은 세지 않는다. Redis가 멈추면 횟수만 건너뛰고 나머지 한도는 지켜진다
- [ ] Given 올리는 중, When 취소하거나 화면을 닫는다, Then 1분 안에 자리가 비고 새로 올릴 수 있다. 연결이 끊겨 취소가 오지 못했으면 1시간 10분 뒤 자리가 빈다. 어느 쪽이든 올라간 파일은 24시간 안에 지워진다
- [ ] Given 확인하는 동안 저장소가 멈췄다, When 저절로 다시 해도 5번 실패한다, Then "저장하지 못했습니다. 다시 시도해 주세요"가 보이고 24시간 안에 "다시 시도"로 끝낼 수 있다
- [ ] Given 데모 준비 스크립트, When 두 번 돌린다, Then 데모 채널마다 짧은 동영상이 하나씩만 있다. 저장소 설정이 비어 있으면 올리기는 503이고 스크립트는 그 이유를 알린다

PRD: docs/result/prd/video.md

---

# 최근 채팅과 채팅 다시보기 (#190, #197·#198)

> 상태: **확정, GitHub 등록 완료** (2026-12-28). 검토 이슈였던 #190을 큰 이슈로 바꾸고 그 아래에 #197·#198을 둔다. 라벨 `chat`(#198은 `video`도).
> 규칙의 원본은 확정 사양 13절, 기술 결정은 PRD chat C6~C9와 "채팅 다시보기 조회"다.

| 이슈 | 끝나면 할 수 있는 것 | 따로 둔 이유 |
| --- | --- | --- |
| #197 | 방송에 들어오면 최근 채팅 50개가 보인다 | 다시보기(#193·#194)를 기다리지 않고 먼저 할 수 있다 |
| #198 | 다시보기에서 방송 때의 채팅과 후원 알림이 영상에 맞춰 흐른다 | 다시보기가 있어야 저장할 방송과 볼 화면이 생긴다 |

채팅을 저장하는 일과 다시보기에서 보는 일은 나누지 않는다. 저장만 하면 볼 수 있는 것이 없다.

## #197 방송에 들어오면 최근 채팅 50개가 보인다

채널 페이지와 스튜디오 방송하기의 채팅 칸이 빈 칸 대신 지금 방송의 마지막 채팅과 후원 알림 50개로 시작한다. 연결이 끊겼다 다시 붙어도 놓친 채팅을 50개 안에서 채운다.
채팅은 Redis 스트림에 방송마다 마지막 100개만 두고 방송이 끝나면 지운다. DB에는 저장하지 않는다.

**선행**: 없음

## 건드리는 것
- 저장 구조: Redis 스트림 `chat:log:{방송ID}` 추가. 테이블은 없음
- API: `GET /ws/chat`에 `recent=true` 추가. 새 메시지 종류 `RECENT`, `CHAT`·`DONATION`·`HIDE`에 `id` 추가
- 고칠 기존 파일: `ChatService.java`(보내기 스크립트, `publishDonation`, `publishHide`), `ChatWebSocketHandler.java`, `ChatHandshakeInterceptor.java`, `DonationService.java`(방송 ID 넘기기), `BroadcastService.java`(여는·닫는 스크립트), `useChat.ts`, `ChatPanel.tsx`, `StudioBroadcastPage.tsx`, 관련 테스트
- 기대값을 바꿔도 되는 기존 테스트: 채팅·후원·가리기 메시지의 JSON 전체를 견주는 단언(`id`가 늘어난다)

## 이 이슈에서 정한 것
- 기술 결정은 PRD chat C8과 C6의 "남기기"·"후원과 가리기"·"최근 채팅만 먼저 낼 때"를 따른다. 10초 회차, `chat:logs`, DB 저장, 4,000바이트 제한은 #198에서 한다
- OBS 화면 세 개는 `recent`를 붙이지 않는다
- 측정은 넣지 않는다(PRD chat "하지 않을 것")

## Acceptance Criteria
- [ ] Given 채팅과 후원이 합쳐 60개 오간 방송, When 비로그인으로 채널 페이지를 연다, Then 마지막 50개가 쓴 순서대로 보이고 새 채팅이 그 아래로 이어진다. 스튜디오 방송하기의 채팅 칸도 같다. 3개만 오갔으면 3개가 보인다
- [ ] Given 앱 두 대에 나뉘어 붙은 시청자, When 한 명이 들어오는 동안 다른 회원들이 채팅을 계속 보낸다, Then 들어온 화면에는 읽은 것 중 가장 앞선 채팅부터 마지막까지 빠지거나 두 번 보이는 것이 없고 순서가 같다
- [ ] Given 채팅이 보이던 화면의 연결이 끊긴 동안 채팅 10개가 오갔다, When 다시 붙는다, Then 그 10개가 제자리에 보이고 이미 보이던 것은 두 번 보이지 않는다
- [ ] Given 연결 200개가 같은 채팅방에 한꺼번에 붙는다, When 최근 채팅을 보낸다, Then 모두 받고, 스트림을 읽은 횟수는 연결 수가 아니라 서버마다 몇 번이다. 읽는 중에 온 연결은 그다음 읽기의 결과를 받는다
- [ ] Given 활동을 제한한 회원의 채팅과 후원이 최근 50개 안에 있다, When 새로 들어온다, Then 그 회원이 제한 전에 쓴 것은 빠지고 그보다 앞선 채팅으로 채워진다. 제한이 풀린 뒤에 쓴 것은 보인다. `HIDE`가 `RECENT`보다 먼저 와도 가린 글이 되살아나지 않는다
- [ ] Given 방송을 끝내고 같은 채널이 다시 시작했다, When 새로 들어온다, Then 지난 방송의 채팅은 보이지 않는다. 방송 중이 아닌 채널은 비어 있고, 끝난 방송의 스트림은 Redis에 남지 않는다. 앞 방송을 닫기 전에 새 방송이 열려도 같다
- [ ] Given OBS 채팅창, 후원 알림, TTS 화면, When 방송 중에 새로 고친다, Then 지난 채팅과 후원 알림이 다시 나오지 않고 소리도 나지 않는다
- [ ] Given 스트림에 남기거나 읽는 것이 실패한다, When 회원이 채팅을 보내고 다른 사람이 들어온다, Then 채팅은 그대로 전달되고 들어온 화면은 최근 채팅 없이 시작한다. 연결은 끊기지 않는다
- [ ] Given 최근 채팅이 모두 4KB에 가까운 메시지다, When 새로 들어온다, Then 받는 것은 64KB를 넘지 않고 최신 것부터 남으며 연결이 끊기지 않는다. 채팅이 100개를 넘어도 스트림에는 100개만 남는다

PRD: docs/result/prd/chat.md

---

## #198 다시보기에서 방송 때의 채팅이 영상에 맞춰 흐른다

녹화하는 방송의 채팅을 DB에 저장하고, 동영상 화면 오른쪽에서 재생 위치에 맞춰 후원 알림과 함께 보여 준다. 영상을 옮기면 채팅도 그 시점으로 바뀐다.
활동을 제한하면 그 회원이 그때까지 쓴 글이 다시보기에서도 사라지고, 다시보기를 지우면 채팅도 지워진다.

**선행**: #197, #193, #194

## 건드리는 것
- 저장 구조: 테이블 `chat_message`, `chat_hidden` 추가(마이그레이션이 지금의 활동 제한으로 `chat_hidden`을 채운다). Redis 키: `chat:logs`, `chat:logs:lock`, `chat:log:stats:{방송ID}`. `chat:log:{방송ID}`의 상한이 100개에서 10,000개·8MB(모두 합쳐 40MB)로 바뀐다
- API: `GET /api/videos/{id}/chat?fromMs=&withBefore=` 추가. `chat`의 `INVALID_MESSAGE`에 4,000바이트 초과가 더해진다
- 고칠 기존 파일: `ChatService.java`(상한), `ChatWebSocketHandler.java`(4,000바이트), `ChatRestrictionService.java`·`ChatRestrictionMapper.java`·`ChatRestrictionMapper.xml`, `BroadcastService.java`(여는·닫는 스크립트), #193의 저장 작업(1분 미만 삭제), #194의 지우는 작업과 정리 회차, `SecurityConfig.java`, `application.yml`, #193의 동영상 화면, `RestrictMemberModal.tsx`, `StudioRestrictionsPage.tsx`, 관련 테스트
- 기대값을 바꿔도 되는 기존 테스트: #197의 "방송이 끝나면 스트림을 지운다"(지우는 때가 다음 회차로 바뀐다)와 "100개만 남는다"

## 이 이슈에서 정한 것
- 기술 결정은 PRD chat C6·C7·C9와 "채팅 다시보기 조회"를 따른다
- 녹화가 시작된 시각(`video.recorded_from`)은 #193이 남긴다
- `chat_message`를 인덱스로만 된 테이블로 만들지는 9만 행으로 크기와 실행 계획을 재고 정해 PRD C7에 적는다
- 겹치는 순서(두 대가 함께 옮기기, 옮기는 도중 죽기, 옮기는 중에 막기, 지우는 중에 옮기기)는 `defect-repro` 절차로 먼저 깨뜨려 본다
- 측정은 넣지 않는다(PRD chat "하지 않을 것")

## Acceptance Criteria
- [ ] Given 전체 스택에서 화면에 시계가 보이는 테스트 영상을 송출하며 채팅과 후원을 보냈다, When 방송을 끝내고 다시보기를 비로그인으로 재생한다, Then 채팅과 후원 알림이 `쓴 시각 − 3초`의 화면과 3초 안의 차이로 나온다. 일시정지하면 멈추고, 앞뒤로 옮기면 그 시점 앞의 50개를 채우고 이어진다. 옮기기 전에 보낸 요청의 답은 섞이지 않는다
- [ ] Given 녹화하는 방송에 채팅 1,200개가 쌓였다, When 앱 두 대가 회차를 함께 돌거나, 옮기는 도중 앱이 죽거나, DB가 잠시 멈췄다 돌아온다, Then DB에는 1,200개가 하나씩만 있고 스트림에는 마지막 100개가 남는다. 그동안 채팅은 그대로 전달된다
- [ ] Given 녹화하지 않는 방송과 녹화를 끈 지 10초가 지난 방송, When 채팅이 오가고 회차가 돈다, Then 그 채팅은 DB에 없고 최근 채팅은 그대로 보인다. 방송이 끝나면 남은 것을 처리한 뒤 스트림이 지워진다. #198을 띄울 때 이미 진행 중이던 방송도 1분 안에 같은 회차에 들어온다
- [ ] Given DB가 멈춘 동안 채팅이 10,000개를 넘거나, 스트림 하나가 8MB 또는 모두 합쳐 40MB를 넘었다, When 회차가 돈다, Then 오래된 것부터 버려지고 버린 수가 경고 로그에 남으며 채팅과 로그인은 그대로 된다. 로그에 닉네임과 내용은 없다
- [ ] Given 여러 다시보기에 채팅과 후원을 남긴 회원, When 스트리머가 그 회원의 활동을 제한한다, Then 그 채널의 모든 다시보기에서 그때까지의 글이 빠지고 제한을 풀어도 돌아오지 않는다. 막는 순간 Redis에만 있던 채팅도 빠진다. 풀린 뒤에 쓴 글과 다른 채널에 쓴 글은 보인다. 두 막기 화면에 "지난 다시보기의 글도 가려지며 되돌릴 수 없습니다"가 보인다
- [ ] Given 채팅이 있는 다시보기, When 스트리머가 지우거나, 저장 한도 때문에 지워지거나, 녹화가 1분 미만이거나, 저장에 실패하고 24시간이 지난다, Then `chat_message`의 행도 지워진다. 지우는 중에 회차가 돌아도 남는 행이 없다
- [ ] Given 비공개·저장 중·없는 동영상, When 주인이 아닌 사람이 채팅을 조회한다, Then 404 `VIDEO_NOT_FOUND`다. 주인은 자기 비공개 다시보기의 채팅을 본다. 응답에 회원 번호는 없다
- [ ] Given 60초 안에 채팅 2,500개가 있는 구간, When `untilMs`로 이어 부른다, Then 2,500개가 빠지거나 겹치지 않고 온다. 1,000개가 넘는 채팅이 같은 위치에 있어도 같은 자리에서 멈추지 않는다. `fromMs`가 음수면 400이다
- [ ] Given 채팅과 후원이 없는 다시보기, 이 기능 전에 만든 다시보기, 업로드 영상, When 연다, Then 차례로 "채팅이 없습니다", 후원 알림만, 채팅 칸 없음이다. 영상 길이 뒤에 온 후원만 있으면 "채팅이 없습니다"다. 불러오지 못하면 보이던 채팅은 남고 "다시 시도"로 지금 위치부터 이어진다
- [ ] Given 200자이지만 4,000바이트를 넘는 채팅, When 보낸다, Then "메시지가 너무 깁니다. 이모지를 줄여 주세요"가 보이고 전달되지 않는다. 한글 200자는 전달되고 저장된다. 회원이 닉네임을 바꿔도 다시보기에는 그때의 닉네임이 보인다

PRD: docs/result/prd/chat.md

---

# 동영상 댓글 (#191)

> 상태: **확정, GitHub 등록 완료** (2026-12-29). 기존 검토 이슈 #191을 구현 이슈로 전환했다. 라벨은 `video`, 루프는 `승인`이다.
> 확정 사양 14절과 PRD video VD8을 따른다. 원댓글과 답글은 같은 표·API·화면을 쓰고 원댓글 삭제 결과가 답글에 따라 달라진다. 한 PR에서 등록부터 영상 삭제까지 같은 데이터의 흐름을 검토하도록 묶고, 권한·동시성·실패 조건을 각각 검증하기 위해 AC를 10개 넘게 둔다.

## #191 다시보기와 업로드 영상에 댓글과 답글을 남기고 관리한다

동영상의 채널 정보 아래에서 누구나 공개 댓글을 읽고 회원은 원댓글과 한 단계 답글을 작성·수정·삭제한다. 스트리머는 자기 채널의 댓글을 지울 수 있다.
원댓글과 답글의 저장·권한·목록·화면을 한 PR에서 다룬다. 삭제한 글은 영상 삭제 때까지 보관하고 본문과 작성자를 숨긴다.

**선행**: #195, #196, #198

## 건드리는 것
- 저장 구조: Oracle에 `video_comment`(원댓글과 답글), `video_comment_request`(등록 결과와 성공 횟수)를 새 마이그레이션으로 추가한다. 등록 요청 번호가 있는 행에만 회원·요청 번호가 유일하다. Redis 키 추가 없음
- API: `/api/videos/{id}/comments`에 목록 GET(`parentId`, `cursor` 선택)과 등록 POST(`Idempotency-Key` 필수), 그 아래 `/{commentId}`에 단건 GET·수정 PATCH·삭제 DELETE 추가
- 고칠 기존 파일: `SecurityConfig.java`, `ErrorCode.java`, `GlobalExceptionHandler.java`(기간이 포함된 제한 안내), `ChatRestrictionService.java`·`ActiveRestriction.java`(제한 종료 시각과 안내), `VideoCleanup.java`(영상과 함께 정리), `VideoPage.tsx`·`VideoPage.module.css`, `RestrictMemberModal.tsx`, `StudioRestrictionsPage.tsx`, 관련 테스트
- 새 파일: video 패키지의 댓글 컨트롤러·서비스·매퍼와 SQL·요청/응답, 만료 기록 정리 작업, 프론트 댓글 API·입력 및 목록 부품·스타일과 테스트
- 기존 테스트 기대값 변경: `RestrictMemberModal.test.tsx`와 `StudioRestrictionsPage.test.tsx`에서 "지난 다시보기의 글"을 채팅·후원 알림으로 구체화하고 기존 댓글은 남는다는 안내도 확인한다(사양 13·14절)

## 이 이슈에서 정한 것
- API 응답·잠금 순서·오류·정리 주기는 PRD video VD8, 영상 영구 삭제는 VD3과 VD8을 따른다. 영상 권한은 재시도에도 먼저 확인한다. 수정은 대상·작성자 → 활동 제한 → 버전 → 횟수 순으로 확인한다. (기획 판단)
- 본문은 안쪽 줄바꿈을 유지하며 `MessageText.visibleLength`로 센다. `a` 뒤에 결합 문자 U+0301을 1,999개 붙이고 `b`를 더하면 4,000바이트, `c`까지 더하면 4,001바이트다. 글자 수와 바이트 상한을 따로 검증한다. (기획 판단)
- 같은 등록 재시도, 동시 여섯 건, 수정 충돌, 원댓글 삭제와 답글 등록, 영상 삭제와 쓰기의 경합은 `defect-repro` 절차로 실제 Oracle에서 검증한다
- 답글에 다시 답글 달기, 복원·수정 이력 열람, 좋아요·인기순·알림·영상별 댓글 허용 설정은 제외한다

## Acceptance Criteria
- [ ] Given 공개 다시보기와 업로드 영상에 원댓글 21개와 한 원댓글의 답글 21개가 있다, When 비로그인 시청자가 열고 각각 더보기를 누른다, Then 원댓글은 최신순, 답글은 오래된 순으로 각각 20개와 1개가 보인다. 같은 시각은 댓글 번호로 순서를 정하고 기준 글이 삭제되거나 앞에 글이 추가돼도 나머지가 빠지거나 겹치지 않는다. 다른 영상·원댓글의 커서와 잘못된 형식은 400이다. 입력칸 자리에는 로그인 링크가 보인다
- [ ] Given 로그인한 회원, When 원댓글과 답글을 등록한다, Then 원댓글은 맨 위에 보이고 답글은 해당 목록을 펼쳐 읽던 범위만 갱신한다. 범위 밖이면 등록 안내와 더보기가 보인다. 작성 시각과 현재 닉네임이 보이고 닉네임 변경 뒤 재조회하면 새 이름이 보인다. 다른 영상의 원댓글이나 답글에 답글을 달면 404다
- [ ] Given 원댓글·답글 작성 또는 수정, When 앞뒤 공백을 뺀 본문이 1~500자이고 UTF-8 4,000바이트 이하다, Then 줄바꿈을 유지한 일반 글로 저장한다. 공백뿐인 글·501자·4,001바이트는 400이고 입력칸에 이유가 보인다. 로그인 없이 변경하면 401이다
- [ ] Given 같은 회원의 같은 등록 번호, When 두 앱에 동시에 보내거나 성공 응답을 놓쳐 다시 보낸다, Then 201과 같은 댓글 번호를 받고 글·횟수는 한 건이다. 글이나 원댓글이 삭제된 뒤 재시도해도 되살리거나 본문·작성자를 보내지 않는다. 같은 번호로 본문·대상을 바꾸면 422, 번호 누락·형식 오류는 400이다. 성공 뒤 새 번호로 같은 내용을 쓰면 새 글이다
- [ ] Given 한 회원이 여러 영상에서 원댓글·답글 작성과 수정을 섞어 두 앱에 보낸다, When 직전 60초 안에 유효한 변경 6건이 겹친다, Then 5건만 성공하고 하나는 429다. 삭제해도 횟수는 유지하며 거절·재전송·저장 실패는 더하지 않는다. 가장 오래된 성공이 정확히 60초 전이면 다음 한 건이 된다
- [ ] Given 같은 글을 두 창에서 수정한다, When 같은 버전으로 저장한다, Then 작성자의 첫 수정만 204이고 순서가 유지되며 "수정됨"이 붙는다. 둘째는 409와 함께 단건 조회한 최신 글과 입력을 본다. 이미 5회 쓴 경우에도 오래된 버전이면 409, 작성자가 아니면 채널 주인도 404다. 삭제와 겹쳐도 글은 되살아나지 않는다
- [ ] Given 공개 영상의 원댓글과 답글, When 삭제한다, Then 작성자와 해당 채널 주인만 확인 후 204로 지울 수 있고 재삭제해도 같다. 타인·운영자·다른 사람의 답글을 지우려는 원댓글 작성자는 별도 권한이 없으면 404다. 삭제 시각과 마지막 본문·작성자는 DB에 남고 목록·단건·충돌 응답에는 삭제한 본문과 작성자가 없다
- [ ] Given 원댓글 삭제와 새 답글 등록이 겹친다, When 답글이 먼저 저장된다, Then 원댓글은 "삭제된 댓글입니다"로 보이고 답글 목록의 `canWrite`는 false다. 기존 답글은 읽고 권한에 따라 수정·삭제할 수 있다. 마지막 답글을 지우면 원댓글 자리도 사라진다. 원댓글 삭제가 먼저면 등록은 409다. 원댓글 자리가 사라져도 안내와 입력은 댓글 칸 상단에 남으며 횟수는 늘지 않는다
- [ ] Given 스트리머가 회원의 활동을 제한한다, When 그 회원이 해당 채널의 댓글을 열거나 열어 둔 화면에서 작성·수정한다, Then 기간·영구 안내가 보이고 작성·수정은 403이다. 기존 글 읽기·본인 삭제와 다른 채널 쓰기는 가능하다. 해제·만료 후 새 등록은 성공한다. 두 제한 화면은 지난 채팅·후원 알림이 가려지고 기존 댓글은 남는다고 안내한다
- [ ] Given 공개 동영상을 비공개로 바꾼다, When 댓글을 다시 요청한다, Then 주인만 조회·삭제할 수 있고 주인의 작성·수정은 403 VIDEO_COMMENT_CLOSED다. 공개 때 성공한 등록의 재시도도 같은 권한을 적용한다. 다른 사람은 404 VIDEO_NOT_FOUND를 받고 댓글 칸이 비며 다시 공개하면 남은 글이 보인다. 저장 중·실패·삭제 중·없는 영상은 주인도 접근할 수 없다
- [ ] Given 삭제한 글과 보이는 글이 섞인 영상, When 직접 삭제하거나 저장 한도로 다시보기가 자동 삭제된다, Then 동시에 들어온 쓰기를 포함해 답글·원댓글·영상에 연결된 요청 기록이 남지 않는다. 직전 60초의 성공은 회원과 시각만으로 계속 세며 정리 작업은 만료된 횟수와 24시간 지난 거절 기록을 지운다
- [ ] Given 원댓글 오류(404·409)·활동 제한(403)·횟수 초과(429)로 등록이 거절됐다, When 같은 번호와 내용으로 재시도한다, Then 거절 후 24시간 미만이면 최초 거절을 재현한다. 활동 제한은 최초 종료 시각으로 안내하고 현재 제한을 다시 읽는다. 24시간이 되면 정리 작업 실행 전에도 새 요청으로 처리한다
- [ ] Given 잠금 시간 초과나 활동 제한 판정 장애, When 글을 작성·수정한다, Then 503으로 거절하고 글 변경·요청 기록이 남지 않는다. 활동 제한 조회만 실패하면 읽기와 권한에 맞는 삭제는 가능하며 작성·수정 대신 재시도를 안내한다. 영상 조회 권한을 판정할 수 없으면 503이고 글은 보이지 않는다. 일시적 오류는 입력을 유지하고 결과를 받지 못한 등록은 같은 번호로 재시도한다
- [ ] Given 댓글을 읽거나 쓰는 중이다, When 조회 실패·영상 이동·삭제 응답과 늦은 조회가 겹친다, Then 실패한 목록만 다시 시도할 수 있고 읽던 글과 영상 재생·채팅 다시보기는 유지된다. 이전 영상의 목록·입력은 섞이지 않는다. 삭제한 화면은 즉시, 다른 화면은 다음 응답으로 삭제를 확인하면 숨긴다. 글이 없으면 "아직 댓글이 없습니다"를 보인다

PRD: docs/result/prd/video.md

---

# 커뮤니티·최근 소식·카테고리 팔로우 (#206, #207~#209)

> 상태: **확정, GitHub 등록 완료** (2026-12-30). 큰 이슈 #206 아래에 #207·#208·#209를 연결했다. [구현 순서](build-order.md) 85~87. #207은 viewer, #208·#209는 community다.

## 큰 이슈 #206 — 팔로잉에서 관심 카테고리와 스트리머의 커뮤니티 소식을 본다

스트리머가 올린 글에 회원이 반응하고, 팔로잉에서 소식과 관심 카테고리를 다시 찾는다. 이 이슈는 묶음이다. 아래 세 서브 이슈가 모두 닫히면 닫는다.

## 범위
- #207은 채널과 독립된 관심 카테고리를 저장한다. 게시글 구현을 기다리지 않고 쓸 수 있다.
- #208은 스트리머의 게시글과 좋아요를 만들고 팔로잉에서 현재 팔로우한 채널의 최신 글 10개를 읽는다.
- #209는 게시글에 원댓글과 답글을 연결한다. 남은 댓글 수를 목록·상세·최근 소식에 반영하고 게시글 영구 삭제까지 검증한다.

## 범위 밖
- 첨부·공지 고정·시청자 게시글·비밀 댓글·다단계 답글·댓글 좋아요·채팅 설정 적용·댓글에서 활동 제한 등록·새 글 알림·실시간 갱신·글 복제·복원·수정 이력은 제외한다. 카테고리 팔로우는 알림·팔로워 수·채널 권한에 영향을 주지 않는다.

PRD: docs/result/prd/community.md, docs/result/prd/viewer.md

## #207 관심 카테고리를 팔로우하고 팔로잉에서 해당 방송을 찾는다

카테고리 목록에서 관심 항목을 저장하고 팔로잉의 카테고리 탭에서 다시 열거나 취소한다.
크기 중. 기존 채널 팔로우 방식을 재사용하고 공개 카테고리 숫자와 회원별 선택은 따로 읽는다.

**선행**: #38, #166

## 건드리는 것
- 저장 구조: Oracle에 `category_follow` 추가. 회원·카테고리 복합 기본 키, 각각 외래 키, 카테고리 색인과 DB 등록 시각. Redis 변경 없음
- API: 회원 전용 `PUT·DELETE /api/categories/{id}/follow`, `GET /api/me/following/categories` 추가
- 고칠 기존 파일: `CategoriesPage.tsx`·`FollowingPage.tsx`와 각 CSS 모듈·테스트, `api/categories.ts`, `SecurityConfig.java`(회원 전용 경로 명시)
- 새 파일: 마이그레이션, follow 패키지의 카테고리 팔로우 컨트롤러·서비스·매퍼·응답과 SQL, 두 화면의 공통 팔로우 버튼·조회 및 테스트

## 이 이슈에서 정한 것
- viewer의 작은 결정 중 카테고리 팔로우를 따른다. 이름과 버튼은 별도 동작이다. 등록·취소는 해당 회원의 관계 한 행만 바꾼다. 동시 등록은 실제 Oracle에서 확인한다.

## 자율 루프를 멈추는 조건
- 위 목록 밖의 기존 파일·저장 구조·API가 필요하거나 채널 팔로우·채팅·알림을 바꿔야 한다
- `LiveCategoryService.java`, `useLiveCategories.ts`, `nginx.conf` 또는 공개 방송 목록 집계를 변경해야 한다
- 기존 테스트의 기대값을 바꿔야 한다. 예외는 `CategoriesPage.test.tsx`에서 행에 추가되는 버튼만 별도로 검증하는 변경이다. 기존 이름·숫자·순서·링크와 실패 후 재시도 검증은 유지한다

## Acceptance Criteria
- [ ] Given 카테고리 52개에 방송이 없는 항목도 있다, When 이름과 팔로우 버튼을 각각 누른다, Then 이름은 기존 필터로 이동하고 버튼만 등록한다. 비로그인 버튼은 로그인으로 이동하며 세 API는 비로그인에 401이다
- [ ] Given 회원 두 명과 같은 카테고리, When 한 회원이 두 앱에서 동시에 등록하고 나중에 다시 등록한다, Then 모두 204이고 처음 시각의 한 행만 남는다. 다른 회원 목록에는 없고 없는 카테고리의 등록과 취소는 404다
- [ ] Given 회원이 등록한 항목들, When 팔로잉 탭에서 조회·취소·재취소·재등록한다, Then 방송 유무와 무관하게 전부 최근 등록순이며 동률은 번호 내림차순이다. 두 취소 모두 204이고 재등록은 새 시각이다. 채널 팔로워 수·채팅 권한·알림 설정은 변하지 않는다
- [ ] Given 채널 팔로우 0건 또는 채널 조회 실패, When 카테고리 탭을 연다, Then 방송 숫자를 따로 요청하지 않고 이름 링크와 취소 버튼이 보이며 비면 카테고리 목록 링크가 보인다. 숫자만 실패해도 이름·이동·등록·취소는 유지한다
- [ ] Given 두 화면과 회원 전환, When 변경 중이거나 늦은 응답이 도착한다, Then 해당 버튼만 잠그고 성공 뒤 두 화면을 갱신한다. 다른 계정의 상태는 보이지 않고 공개 응답에 회원 상태가 없다
- [ ] Given 회원별 조회 또는 변경 실패, When 실패 안내에서 다시 시도한다, Then 공개 목록은 유지하고 선택 여부를 임의로 바꾸지 않는다. 변경 응답이 5초 안에 오지 않으면 변경을 반복하지 않고 목록을 다시 읽는다. 재조회 실패 시 204를 받은 항목은 변경값, 불명확한 항목은 마지막 확인값을 보이고 재조회 성공까지 해당 버튼을 잠근다

PRD: docs/result/prd/viewer.md

## #208 커뮤니티에 글을 올리고 좋아요를 누르며 팔로잉에서 최근 소식을 본다

내 채널에서 글을 관리하고 공개 채널과 공유 주소에서 읽는다. 회원은 좋아요를 누르거나 취소한다.
팔로잉에서 최신 글 10개를 보고 원문을 연다. 크기 대. 최근 소식은 같은 게시글과 저장된 개수를 읽는 조회 하나를 더한다. 별도 저장·쓰기가 없어 게시글 변경과 카드 반영을 한 PR에서 검토한다.

**선행**: #207, #38, #169, #191, #195

## 건드리는 것
- 저장 구조: 새 Oracle 마이그레이션으로 `community_post`, `community_post_like`, `community_request` 추가. PRD CM2의 두 개수와 회원·종류·등록 번호 고유 제약을 둔다
- API: 공개 `GET /api/channels/{channelId}/posts`, `GET /api/posts/{id}`, 스트리머 `POST /api/studio/posts`·`PATCH·DELETE /api/studio/posts/{id}`, 회원 `PUT·DELETE /api/posts/{id}/like`, 회원 전용 `GET /api/me/following/posts`(최대 10개)
- 고칠 기존 파일: `SecurityConfig.java`, `ErrorCode.java`, `router.tsx`, `MyChannelPage.tsx`·`useStudioEntry.tsx`(약관 동의 뒤 복귀), `ChannelPage.tsx`, `RestrictMemberModal.tsx`, `StudioRestrictionsPage.tsx`, `FollowingPage.tsx`, `FollowButton.tsx`, 관련 스타일·테스트. 예시 글 `samplePosts.ts`는 제거한다
- 새 파일: community 패키지의 게시글·좋아요·요청 기록 처리, 매퍼와 SQL, 정리 작업, `api/community.ts`, `CommunityPage.tsx`, `CommunityPostPage.tsx`와 목록·입력 부품, 스타일·테스트
- 기존 테스트 기대값 변경: 활동 제한 안내 두 곳에서 기존 댓글 안내와 함께 새 좋아요 제한도 확인한다. 팔로잉의 예시 카드를 실제 글로 교체하고 채널 0건·실패 시에도 소식 칸을 독립적으로 검증한다. 기존 탭 순서와 다른 칸의 빈 상태는 유지한다

## 이 이슈에서 정한 것
- PRD CM2와 작은 결정의 변경 순서·정리 주기를 따른다. 기존 스튜디오 접근 권한만으로 다른 채널이나 운영자에게 게시글 관리 권한을 주지 않는다. 등록은 회원, 수정은 회원 → 게시글, 삭제·좋아요는 게시글부터 잠근다. 중복·삭제 경쟁과 중간 실패는 실제 Oracle에서 검증한다.
- 최근 소식은 #195의 최근 동영상처럼 현재 회원의 전체 채널 팔로우를 기준으로 한 번에 읽는다. 회원별 복제나 새 캐시는 없다. 댓글 수는 게시글에 저장된 초기값 0을 읽고 후속 댓글 이슈에서 갱신한다. 아직 없는 댓글 테이블은 참조하지 않는다.

## Acceptance Criteria
- [ ] Given 비로그인 또는 회원, When 방송이 꺼진 공개 채널이나 공유 주소를 연다, Then 글을 읽고 목록에서 상세로 이동한다. 관리 버튼은 스트리머 본인의 내 채널 탭에만 있다. 비로그인 변경은 401, 일반 회원과 운영자 역할만으로 글 관리는 403, 다른 스트리머의 글 변경은 404다. 약관 미동의 스트리머는 관리 요청이 403이고 안내에서 동의하면 같은 탭에서 관리한다. 취소해도 공개 글은 읽을 수 있다
- [ ] Given 같은 시각을 포함한 게시글 21개, When 더보기 전후로 글이 추가되거나 기준 글이 삭제된다, Then 작성 시각·번호 내림차순으로 최초 20개와 남은 한 개를 중복 없이 읽고 마지막 커서는 null이다. 다른 채널·잘못된 커서는 400이다
- [ ] Given 자기 채널, When 앞뒤 공백을 빼고 줄바꿈이 있는 1~2,000자 글을 등록·수정한다, Then 한글 2,000자도 잘리지 않고 일반 글로 표시된다. 빈 글·2,001자는 400이며 이유와 입력을 유지한다
- [ ] Given 등록 요청 번호, When 동시 등록과 응답 유실 후 재시도가 겹친다, Then 201과 같은 글 번호를 받고 한 글과 성공 한 건만 남는다. 누락·형식 오류는 400, 내용 변경은 422, 새 번호는 새 글이다. 글 삭제 뒤 같은 번호는 404이고 글이 생기지 않는다. 이때도 빈 본문·2,001자는 400이 우선이다. 같은 화면에서만 입력과 번호를 재사용하고 새로고침·이동 후에는 복원하지 않는다
- [ ] Given 한 회원의 유효한 게시글 등록·수정 여섯 건이 두 앱에 겹친다, When 직전 60초 안에 처리한다, Then 다섯 건만 성공하고 여섯째는 429다. 삭제로 횟수가 줄지 않고 정확히 60초가 지난 성공은 빠진다. 등록 거절은 같은 번호로 24시간 미만 재현하고 이후 새로 판정한다
- [ ] Given 같은 버전을 편집한 두 창, When 첫 저장 뒤 두 번째 저장을 시도한다, Then 첫 수정만 204로 반영되고 순서는 유지된다. 두 번째는 409로 최신 글과 내 입력을 본다. 수정 도중 좋아요가 바뀌어도 본문 버전·수정 시각은 영향받지 않는다
- [ ] Given 한 글과 여러 회원, When 같은 회원의 좋아요·취소를 중복 또는 동시에 보내고 다른 회원도 반응한다, Then 각 요청은 204이고 회원당 최대 한 행이며 목록·상세의 수는 실제 행 수와 같다. 비로그인 버튼은 로그인으로 이동한다
- [ ] Given 활동 제한이 있는 회원, When 같은 채널의 글에 새 좋아요를 누른다, Then 403과 기간·영구 안내를 받는다. 이미 누른 글의 반복 등록과 취소는 204다. 제한 해제·만료 뒤와 다른 채널에서는 새 등록이 된다. 두 제한 화면은 이 효과를 안내한다
- [ ] Given 좋아요가 있는 글, When 삭제 안내를 확인하고 수정·좋아요와 동시에 삭제한다, Then 먼저 저장한 반응도 함께 없어지고 삭제 뒤 요청은 404다. 목록·상세에 내용이 없고 최초 등록에는 재생성 방지용 최소 기록만 남는다. 만료 정리 뒤에도 재생성되지 않는다
- [ ] Given 저장 중 실패·잠금 시간 초과·제한 확인 장애 또는 늦은 조회, When 변경하거나 재시도한다, Then 부분 저장·개수 차이가 없고 잠금·판정 장애는 503이다. 제한 조회만 실패해도 읽기·취소는 된다. 실패 시 입력을 유지하고 성공 뒤 옛 결과가 덮지 않으며 계정 전환 시 이전 입력과 좋아요 상태를 숨긴다
- [ ] Given 현재 팔로우한 여러 채널의 글이 합쳐 11개 이상이다, When 전체 탭을 연다, Then 작성 시각·글 번호 내림차순으로 최신 10개만 한 번에 조회한다. 한 채널이 10개를 차지할 수 있고 팔로우 전 작성·알림 꺼짐·방송 종료·채널 목록 두 번째 페이지도 포함한다
- [ ] Given 채널 팔로우와 카테고리 팔로우가 섞여 있다, When 채널을 추가·취소하고 다시 조회한다, Then 현재 팔로우한 채널만 보인다. 관심 카테고리로 방송하더라도 팔로우하지 않은 채널과 다른 회원의 선택은 보이지 않는다. 비로그인은 401이며 화면은 로그인으로 이동한다
- [ ] Given 좋아요가 있는 글, When 카드를 연다, Then 채널 이름·작성 시각·이모지와 결합 문자를 쪼개지 않은 본문 앞 최대 120자·좋아요 수·댓글 수(최초 0)가 상세와 일치하고 누르면 해당 글을 연다. 예시 글과 그림 자리는 없다
- [ ] Given 팔로잉과 원문을 오간다, When 게시글 수정·삭제 또는 반응 변경 뒤 다시 연다, Then 갱신한 본문·개수가 보이고 삭제한 글은 빠진다. 이미 삭제된 카드를 누르면 삭제 안내와 목록으로 돌아가는 길이 보인다. 이전 계정·삭제 전 응답이 덮지 않는다
- [ ] Given 채널 목록이 비었거나 실패한다, When 전체 탭을 연다, Then 최근 소식은 독립적으로 조회하고 0건이면 빈 상태를 보인다. 반대로 최근 소식만 실패하면 그 칸만 재시도하고 라이브·최근 동영상·오프라인과 카테고리 탭을 계속 쓴다

PRD: docs/result/prd/community.md

## #209 커뮤니티 게시글에 댓글과 답글을 남기고 관리한다

공개 게시글에서 회원이 댓글과 한 단계 답글을 작성하고 고치거나 지운다. 원댓글이 없어져도 다른 사람의 답글을 읽는다.
크기 대. 원댓글과 답글이 같은 목록·권한·삭제 규칙과 개수를 공유하므로 함께 검증한다.

**선행**: #208, #191

## 건드리는 것
- 저장 구조: Oracle에 `community_comment` 추가. #208에서 만든 `community_request`에 댓글 종류를 사용하고 `community_post.comment_count`를 증감한다. 영상 댓글 저장 구조는 그대로 둔다
- API: `/api/posts/{id}/comments`에 공개 GET(선택 조건 `parentId`·`cursor`)과 회원 POST, 그 아래 `/{commentId}`에 공개 GET·회원 PATCH·DELETE 추가
- 고칠 기존 파일: #208에서 만든 게시글 삭제·요청 기록 정리·매퍼와 SQL, `SecurityConfig.java`·`ErrorCode.java`, `api/community.ts`·`CommunityPostPage.tsx`, 게시글 목록·`FollowingPage.tsx`와 관련 갱신 처리·스타일·테스트
- 새 파일: community 패키지의 댓글 컨트롤러·서비스·매퍼·SQL·요청/응답, 댓글 목록·입력·답글 부품과 테스트

## 이 이슈에서 정한 것
- PRD CM1 A와 CM2 B를 함께 따른다. 영상 댓글과 같은 동작을 검증하되 영상 권한이나 영상 삭제를 바꾸지 않는다. 잠금 순서와 등록 결과 보관은 #208과 같다. 게시글 삭제 시 댓글 요청 정리와 답글 → 원댓글 삭제를 좋아요·게시글 삭제와 함께 처리한다. 동시 요청은 실제 Oracle에서 검증한다. 등록·삭제 성공 후 게시글 목록·상세·최근 소식의 이전 조회를 취소하고 갱신한다.

## Acceptance Criteria
- [ ] Given 원댓글 21개와 한 원댓글의 답글 21개, When 비로그인으로 열고 각각 더본다, Then 원댓글은 최신순, 답글은 오래된 순으로 각각 20개와 1개를 본다. 동률은 번호로 정하고 기준 행 삭제에도 건너뛰거나 반복하지 않는다. 잘못된 게시글·부모 범위 커서는 400, 비로그인 입력 자리는 로그인 링크다
- [ ] Given 회원, When 앞뒤 공백을 뺀 일반 글을 작성·수정한다, Then 1~500자와 UTF-8 4,000바이트 이내에서 줄바꿈이 유지되고 현재 닉네임과 작성 시각이 보인다. 공백뿐인 글·501자·4,001바이트는 400, 비로그인 변경은 401이다. 등록마다 게시글 목록·상세·최근 소식의 댓글 수가 한 번씩 늘어난다. 원댓글은 맨 위, 답글은 펼친 범위를 갱신하고 범위 밖이면 등록 안내와 더보기를 보인다
- [ ] Given 같은 등록 번호, When 두 앱으로 재전송한다, Then 원댓글·답글 각각 같은 201과 번호를 받고 저장·횟수·개수는 한 번만 늘어난다. 번호 누락·형식 오류는 400, 존재하는 글에서 본문·부모·대상을 바꾸면 422이고 게시글 자체가 삭제됐으면 404가 우선이다. 입력과 번호는 같은 화면에서만 재사용하고 새로고침·이동 후에는 복원하지 않는다. 숨긴 댓글의 재시도도 본문이나 작성자를 노출하거나 글을 복원하지 않는다
- [ ] Given 여러 게시글에서 한 회원의 원댓글·답글 작성과 수정이 여섯 번 겹친다, When 직전 60초를 센다, Then 다섯 건만 성공하고 나머지는 429다. 게시글 작성과 영상 댓글 횟수는 독립이다. 삭제로 횟수가 줄지 않고 정확히 60초 전 성공은 빠진다. 등록의 부모 오류·제한·횟수 거절은 24시간 미만만 재현한다
- [ ] Given 다른 게시글의 원댓글 또는 답글, When 그 아래 답글을 등록한다, Then 404다. 같은 게시글에서 원댓글 삭제가 먼저면 409와 입력을 유지하고 횟수·개수는 늘지 않는다. 답글이 먼저면 답글과 원댓글 삭제 안내만 보이고 새 답글은 막힌다
- [ ] Given 같은 댓글을 두 창에서 수정한다, When 같은 버전으로 저장한다, Then 작성자의 첫 변경만 204이고 순서와 개수는 유지한다. 두 번째는 409로 최신 글과 입력을 보며 다른 회원은 채널 주인이라도 수정할 수 없다. 삭제와 겹쳐도 복원되지 않는다
- [ ] Given 원댓글과 답글 하나로 댓글 수가 2다, When 작성자 또는 채널 주인이 원댓글을 두 번 삭제하고 마지막 답글도 지운다, Then 204로 수가 1·1·0이 되고 안내 자리도 사라진다. 본문·회원 번호와 삭제 시각은 DB에만 남는다. 단건·목록에 삭제한 본문과 작성자가 노출되지 않고 권한 없는 삭제는 404다. 게시글 목록·상세·최근 소식 모두 남은 답글을 포함해 같은 1·1·0을 표시한다
- [ ] Given 활동 제한 중인 회원, When 작성·수정을 시도한다, Then 해당 채널만 403이고 기간·영구 안내가 보인다. 기존 글 읽기와 본인 삭제는 된다. 이미 검사를 통과한 요청은 완료될 수 있고 이후 검사부터 막는다. 해제·만료 뒤 새 요청은 성공한다
- [ ] Given 삭제한 댓글과 보이는 답글이 있는 게시글, When 댓글 변경과 게시글 영구 삭제가 겹친다, Then 삭제 뒤 관련 댓글·좋아요·연결된 요청은 남지 않고 이후 변경은 404다. 최근 성공 시각은 횟수 계산에만 남는다. 중간 실패 시 전부 돌아오며 실제 미삭제 행 수와 저장한 댓글 수가 같다
- [ ] Given 제한 확인 장애·잠금 시간 초과 또는 목록 실패, When 읽기와 변경을 다시 시도한다, Then 변경 장애는 503으로 부분 저장이 없고 제한 확인만 실패하면 읽기·허용된 삭제는 된다. 입력·읽던 글을 유지하며 삭제·계정 전환·다른 글 이동 뒤 늦은 응답이 섞이지 않는다

PRD: docs/result/prd/community.md
