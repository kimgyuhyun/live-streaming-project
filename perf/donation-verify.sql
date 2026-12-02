-- 측정 뒤 보유·적립 포인트 = 원장의 합을 확인한다(#81 AC 3). 한 행: accounts(검사한 계정 수), mismatched(어긋난 계정 수).
-- PointMapper.findLedgerMismatches와 같은 식을 전체 계정(HOLD·EARN)에. 원장 줄이 없는 계정은 합 0으로 본다.
-- 잔액 = 계정 행 + 적립 슬롯 합(#97). 슬롯과 원장은 계정마다 따로 더한다(한 번에 조인하면 서로의 줄 수만큼 부푼다).
-- 한 문장이라 Oracle이 같은 시점으로 읽는다. sqlplus와 JDBC(DonationPerfSqlTest)가 같이 읽는다
SELECT COUNT(*) AS accounts,
       NVL(SUM(CASE WHEN balance <> ledger_sum THEN 1 ELSE 0 END), 0) AS mismatched
FROM (SELECT a.id,
             a.balance + NVL((SELECT SUM(s.balance) FROM point_account_slot s WHERE s.account_id = a.id), 0) AS balance,
             NVL((SELECT SUM(l.amount) FROM point_ledger l WHERE l.account_id = a.id), 0) AS ledger_sum
      FROM point_account a);
