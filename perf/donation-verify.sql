-- 측정 뒤 보유·적립 포인트 = 원장의 합을 확인한다(#81 AC 3). 한 행: accounts(검사한 계정 수), mismatched(어긋난 계정 수).
-- PointMapper.findLedgerMismatches와 같은 식을 전체 계정(HOLD·EARN)에. 원장 줄이 없는 계정은 합 0으로 본다.
-- 한 문장이라 Oracle이 같은 시점으로 읽는다. sqlplus와 JDBC(DonationPerfSqlTest)가 같이 읽는다
SELECT COUNT(*) AS accounts,
       NVL(SUM(CASE WHEN balance <> ledger_sum THEN 1 ELSE 0 END), 0) AS mismatched
FROM (SELECT a.id, a.balance, NVL(SUM(l.amount), 0) AS ledger_sum
      FROM point_account a
      LEFT JOIN point_ledger l ON l.account_id = a.id
      GROUP BY a.id, a.balance);
