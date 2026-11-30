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

# 이슈 목록 — 시청자 활동·방송 목록 (viewer)

> 상태: **확정, GitHub 등록 완료** (2026-11-26) — #37~#42, 라벨 `viewer`.
> 근거: `docs/result/spec-fixed.md` 7절·9절(방송 목록), `docs/result/prd/viewer.md`(V1·V2), `docs/spikes/infra-validation.md` 4절
> 번호는 GitHub 번호와 같다(마지막 이슈·PR이 #36).

| # | 제목 | 도메인 | 선행 | 크기 |
| --- | --- | --- | --- | --- |
| 37 | 채널을 팔로우하고 채널 페이지에서 팔로워 수를 본다 | viewer | #12 | 1일 |
| 38 | 팔로잉 화면에서 팔로우한 채널을 방송 중 먼저 본다 | viewer | #37 | 반나절 |
| 39 | 채널 페이지에서 동시 시청자 수를 본다 | viewer | #11, #12 | 1일 |
| 40 | 한 곳(IP)에서 시청을 많이 열어도 5개까지만 센다 | viewer | #39 | 반나절 |
| 41 | 메인 화면에서 방송 중 목록을 시청자 수 순으로 본다 | viewer | #39 | 1일 |
| 42 | 시청자 수 집계와 방송 목록을 규모별로 잰다 | viewer | #40, #41 | 1일 |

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

PRD viewer V1·V2의 측정 계획을 실행한다. 화면은 없고, 측정 결과가 데모다(#29·#31과 같은 방식). 1일.

**선행**: #40, #41

## 합격 기준 (측정 전에 정함, 바꾸지 않는다)

- 집계 한 번: 시청 세션 10,000개에서 5초 안
- 목록 API p95: 진행 중 방송 1,000개에서 100ms 안
- Redis 메모리: 판 전체(최대 약 24판)가 진행 중 방송 1,000개에서 10MB 안

## Acceptance Criteria
- [ ] Given 진행 중 방송 100·1,000개와 시청 세션 1,000·10,000개(가짜 MediaMTX 응답), When 집계를 돌리면, Then 회차마다 걸린 시간이 기록되고 합격 기준과 비교된다
- [ ] Given 같은 조건, When k6로 목록 API(첫 묶음·같은 판 다음 묶음)를 부르면, Then p95가 기록되고 합격 기준과 비교된다
- [ ] Given 같은 조건, When 판이 쌓인 뒤 Redis 메모리를 재면, Then 기록되고 합격 기준과 비교된다
- [ ] Given 측정, Then 시나리오·도구 버전·대상 커밋·원시 결과가 저장소(`perf/`)에 남고, 기준을 넘으면 원인과 다음 조치를 적는다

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

**루프 추천.** 승인 루프(`/harness:tdd-loop`): 잔액·상한(#72·#73), 같은 요청(#74), 원장 정합성(#80), 그리고 측정 조건을 측정 전에 확인받아야 하는 측정(#81). 단계마다 사람이 시나리오·방어 전 수치·리팩토링 대상을 보고 승인한다. 자율 루프(`/harness:tdd-auto-loop`): 돈 규칙을 새로 만들지 않고 이미 정한 경로(채팅 전달, Redis 횟수 세기, 조회)를 잇는 #75~#79.

**수직 슬라이스 예외.** #80과 #81은 화면이 없다. #80은 통합 테스트 결과가, #81은 측정 결과가 데모다(#42·#70과 같은 방식).

**대비책 이슈는 아직 없다.** #81에서 사양 기준을 넘으면 PRD D4의 대비책 B(적립 슬롯 나누기) 이슈를 그때 연다.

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
