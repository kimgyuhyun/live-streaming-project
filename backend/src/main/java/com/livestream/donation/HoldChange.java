package com.livestream.donation;

// PointMapper.addToHold의 입력(memberId·amount)과 RETURNING 출력(accountId·balance·availableBalance).
// balance는 원장에 적는 잔액, availableBalance는 응답에 싣는 사용 가능 포인트(잔액 - 보류)다.
// 조건에 걸려 0행이면 출력은 모두 null로 남는다. subtractReservedHold는 availableBalance를 채우지 않는다
public class HoldChange {

    private final long memberId;
    private final long amount;
    private Long accountId;
    private Long balance;
    private Long availableBalance;

    public HoldChange(long memberId, long amount) {
        this.memberId = memberId;
        this.amount = amount;
    }

    public long getMemberId() {
        return memberId;
    }

    public long getAmount() {
        return amount;
    }

    public Long getAccountId() {
        return accountId;
    }

    public void setAccountId(Long accountId) {
        this.accountId = accountId;
    }

    public Long getBalance() {
        return balance;
    }

    public void setBalance(Long balance) {
        this.balance = balance;
    }

    public Long getAvailableBalance() {
        return availableBalance;
    }

    public void setAvailableBalance(Long availableBalance) {
        this.availableBalance = availableBalance;
    }
}
