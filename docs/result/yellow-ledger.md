# 🟡 장부

코드 리뷰·보안 점검에서 고치지 않고 남긴 🟡. 묶어서 이슈로 올릴지는 사람이 정한다

| 이슈 | 출처 | 내용 | 파일 | 남긴 날짜 |
| --- | --- | --- | --- | --- |
| #176 | 코드 리뷰 🟡 1 | 로그아웃한 화면으로 바꾸며 조회 값을 비우는 규칙(`channel`만 남김)이 두 곳에 같은 조건문으로 있다. 한쪽만 바뀌면 나간 회원의 값이 다음 회원에게 보일 수 있다. 비우는 함수 하나로 합친다 | `frontend/src/components/NotificationBell.tsx`, `frontend/src/components/Header.tsx` | 2026-12-25 |
| #178 | 코드 리뷰 🟡 1 | 이미지를 읽지 못하면 기본 그림으로 바꾸는 코드(`failed` 상태, 판정, `onError`)가 부품 세 곳에 따로 있다. PRD C7은 부품 하나로 정했다. 기본 그림과 `alt`를 받는 부품 하나로 합친다 | `frontend/src/components/ChannelImagePicker.tsx`, `frontend/src/components/ProfileImage.tsx`, `frontend/src/components/ChannelBanner.tsx` | 2026-12-25 |
