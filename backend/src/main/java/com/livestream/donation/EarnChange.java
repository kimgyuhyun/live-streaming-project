package com.livestream.donation;

// PointMapper.addToEarn의 입력(memberId·amount·slot)과 출력(accountId, balance = 갱신 뒤 적립 슬롯 합)
public class EarnChange {

    private final long memberId;
    private final long amount;
    private final int slot;
    private Long accountId;
    private Long balance;

    public EarnChange(long memberId, long amount, int slot) {
        this.memberId = memberId;
        this.amount = amount;
        this.slot = slot;
    }

    public long getMemberId() {
        return memberId;
    }

    public long getAmount() {
        return amount;
    }

    public int getSlot() {
        return slot;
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
}
