-- 측정 사이 초기화(#81 결정 6). 측정 전용 compose 프로젝트(live-streaming-perf)의 DB에서만 돌린다 — 포인트 기록을 모두 지운다.
-- 회원·채널·방송은 남긴다. 외래 키 순서로 지운다
DELETE FROM donation;
DELETE FROM point_ledger;
DELETE FROM point_request;
DELETE FROM point_account_slot;
DELETE FROM point_account;
COMMIT;
