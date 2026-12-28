package com.livestream.donation;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.chat.ChatBannedWordService;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.chat.ChatService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.text.MessageText;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

// 방송 중인 채널에 후원(#73, PRD donation D1·D3)
@Service
public class DonationService {

    public static final long DONATION_MIN = 100;
    public static final long DONATION_UNIT = 100;
    public static final int MESSAGE_MAX = 100;
    // donation.message VARCHAR2(1000 CHAR). 결합 문자를 남용하면 보이는 100자 안에서도 넘을 수 있다
    public static final int MESSAGE_MAX_CODE_POINTS = 1_000;
    public static final int EARN_SLOTS = 16;

    private final PointMapper pointMapper;
    private final DonationMapper donationMapper;
    private final ChannelMapper channelMapper;
    private final MemberMapper memberMapper;
    private final ChatService chatService;
    private final ChatRestrictionService chatRestrictionService;
    private final ChatBannedWordService chatBannedWordService;

    public DonationService(PointMapper pointMapper, DonationMapper donationMapper, ChannelMapper channelMapper,
                           MemberMapper memberMapper, ChatService chatService,
                           ChatRestrictionService chatRestrictionService,
                           ChatBannedWordService chatBannedWordService) {
        this.pointMapper = pointMapper;
        this.donationMapper = donationMapper;
        this.channelMapper = channelMapper;
        this.memberMapper = memberMapper;
        this.chatService = chatService;
        this.chatRestrictionService = chatRestrictionService;
        this.chatBannedWordService = chatBannedWordService;
    }

    // 확인 순서(이슈 본문): 금액·메시지 → 채널 → 내 채널 → 방송 중 → 활동 제한 → 금칙어 → 후원자 HOLD 차감
    // → 스트리머 EARN 슬롯 하나에 더하기 → 원장 DONATE·RECEIVE와 donation(같은 transfer_id). 모두 한 트랜잭션이다
    @Transactional
    public DonationResponse donate(long memberId, long channelId, long amount, String message) {
        String text = message == null ? "" : MessageText.normalize(message);
        if (amount < DONATION_MIN || amount % DONATION_UNIT != 0
                || MessageText.visibleLength(text) > MESSAGE_MAX
                || text.codePointCount(0, text.length()) > MESSAGE_MAX_CODE_POINTS) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Channel channel = channelMapper.findById(channelId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        if (channel.getMemberId() == memberId) {
            throw new BusinessException(ErrorCode.DONATION_OWN_CHANNEL);
        }
        // 트랜잭션 안에서 DB로 다시 본다(ended_at IS NULL). 팝업을 연 사이에 끝났으면 여기서 거부된다
        Long broadcastId = channel.getLiveBroadcastId();
        if (broadcastId == null) {
            throw new BusinessException(ErrorCode.DONATION_NOT_LIVE);
        }
        chatRestrictionService.requireNotRestricted(channelId, memberId);
        chatBannedWordService.requireNoBannedWord(channelId, text);

        HoldChange hold = subtractHold(memberId, amount);
        long streamerId = channel.getMemberId();
        createEarnAccountIfAbsent(streamerId);
        EarnChange earn = new EarnChange(streamerId, amount, pickEarnSlot());
        pointMapper.addToEarn(earn);

        long transferId = pointMapper.nextTransferId();
        pointMapper.insertLedger(hold.getAccountId(), transferId, "DONATE", -amount, hold.getBalance());
        pointMapper.insertLedger(earn.getAccountId(), transferId, "RECEIVE", amount, earn.getBalance());
        String nickname = memberMapper.findById(memberId).map(Member::getNickname).orElseThrow();
        Donation donation = new Donation(transferId, memberId, channelId, broadcastId, amount, text, nickname);
        donationMapper.insert(donation);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                chatService.publishDonation(channelId, broadcastId, memberId, nickname, amount, text);
            }
        });
        return new DonationResponse(donation.getId(), amount, hold.getAvailableBalance());
    }

    // 인기 채널의 후원이 적립 행 하나의 잠금 앞에 줄을 서지 않게 슬롯을 고루 나눠 쓴다(PRD D4 대비책 B)
    private static int pickEarnSlot() {
        return ThreadLocalRandom.current().nextInt(EARN_SLOTS);
    }

    // 판정은 UPDATE의 WHERE가 한다(PRD D1). 0행이면 모자라거나 계정이 없다 — 둘 다 보유 부족이다
    private HoldChange subtractHold(long memberId, long amount) {
        HoldChange hold = new HoldChange(memberId, amount);
        pointMapper.subtractFromHold(hold);
        if (hold.getBalance() == null) {
            throw new BusinessException(ErrorCode.POINT_INSUFFICIENT);
        }
        return hold;
    }

    // 같은 스트리머의 첫 후원이 동시에 오면 늦은 MERGE가 유니크 키에 걸린다. 이미 있는 것과 같다.
    // 슬롯은 계정을 만든 트랜잭션이 함께 만든다 — 계정이 보이면(커밋됐으면) 슬롯 16개도 있다
    private void createEarnAccountIfAbsent(long streamerId) {
        boolean created;
        try {
            created = pointMapper.createEarnAccountIfAbsent(streamerId) == 1;
        } catch (DuplicateKeyException alreadyCreated) {
            created = false;
        }
        if (created) {
            pointMapper.createEarnSlots(streamerId, EARN_SLOTS);
        }
    }
}
