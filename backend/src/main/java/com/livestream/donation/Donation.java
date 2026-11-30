package com.livestream.donation;

// donation 한 줄(PRD D3). 원장 두 줄과 같은 transferId. donorNickname은 후원할 때의 닉네임
public class Donation {

    private Long id;
    private long transferId;
    private long donorMemberId;
    private long channelId;
    private long broadcastId;
    private long amount;
    private String message;
    private String donorNickname;

    public Donation() {
    }

    public Donation(long transferId, long donorMemberId, long channelId, long broadcastId, long amount,
                    String message, String donorNickname) {
        this.transferId = transferId;
        this.donorMemberId = donorMemberId;
        this.channelId = channelId;
        this.broadcastId = broadcastId;
        this.amount = amount;
        this.message = message;
        this.donorNickname = donorNickname;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public long getTransferId() {
        return transferId;
    }

    public long getDonorMemberId() {
        return donorMemberId;
    }

    public long getChannelId() {
        return channelId;
    }

    public long getBroadcastId() {
        return broadcastId;
    }

    public long getAmount() {
        return amount;
    }

    public String getMessage() {
        return message;
    }

    public String getDonorNickname() {
        return donorNickname;
    }
}
