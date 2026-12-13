-- 포트원 상태 변경 시각으로 동시에 도착한 확정 결과의 순서를 가린다.
ALTER TABLE charge_payment ADD gateway_status_changed_at TIMESTAMP(9) WITH TIME ZONE;
