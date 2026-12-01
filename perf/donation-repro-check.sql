-- 재현(#81 AC 1) 뒤 재현 회원별 보유 포인트·원장 합·원장 줄 수. 재현 3은 DONATE_LINES = 1이어야 한다
SELECT m.email,
       a.balance,
       NVL(SUM(l.amount), 0) AS ledger_sum,
       COUNT(CASE WHEN l.kind = 'DONATE' THEN 1 END) AS donate_lines,
       COUNT(CASE WHEN l.kind = 'CHARGE' THEN 1 END) AS charge_lines
FROM member m
JOIN point_account a ON a.member_id = m.id AND a.type = 'HOLD'
LEFT JOIN point_ledger l ON l.account_id = a.id
WHERE m.email LIKE 'repro%@perf.local'
GROUP BY m.email, a.balance
ORDER BY m.email;
