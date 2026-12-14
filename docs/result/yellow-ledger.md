# 🟡 장부

코드 리뷰·보안 점검에서 고치지 않고 남긴 🟡. 묶어서 이슈로 올릴지는 사람이 정한다

| 이슈 | 출처 | 내용 | 파일 | 남긴 날짜 |
| --- | --- | --- | --- | --- |
| #132 | 코드 리뷰 🟡 1 | 취소 시도 5회 기준이 ERROR 로깅과 재확인 간격 SQL에 각각 있다. | `PaymentService.java`, `ChargePaymentMapper.xml` | 2026-12-14 |
| #133 | 코드 리뷰 🟡 1 | 충전 조회 통합 뒤 미사용 상태인 `findHoldAccountId` 선언과 쿼리가 남았다. | `PointMapper.java`, `PointMapper.xml` | 2026-12-14 |
| #134 | 코드 리뷰 🟡 1 | 응답용 사용 가능 포인트와 원장 잔액을 명시적으로 분리한다. 기존 매퍼 대역 두 곳에서 사용 가능 포인트도 채우도록 바꾼 뒤 잔액 대체 분기를 제거한다. | `HoldChange.java`, `PointServiceTest.java`, `DonationServiceTest.java` | 2026-12-14 |
