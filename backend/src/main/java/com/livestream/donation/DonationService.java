package com.livestream.donation;

import com.livestream.channel.ChannelMapper;
import com.livestream.member.MemberMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 방송 중인 채널에 후원(#73, PRD donation D1·D3)
@Service
public class DonationService {

    public static final long DONATION_MIN = 100;
    public static final long DONATION_UNIT = 100;
    public static final int MESSAGE_MAX = 100;
    public static final int MESSAGE_MAX_CODE_POINTS = 1_000;

    private final PointMapper pointMapper;
    private final DonationMapper donationMapper;
    private final ChannelMapper channelMapper;
    private final MemberMapper memberMapper;

    public DonationService(PointMapper pointMapper, DonationMapper donationMapper, ChannelMapper channelMapper,
                           MemberMapper memberMapper) {
        this.pointMapper = pointMapper;
        this.donationMapper = donationMapper;
        this.channelMapper = channelMapper;
        this.memberMapper = memberMapper;
    }

    @Transactional
    public DonationResponse donate(long memberId, long channelId, long amount, String message) {
        throw new UnsupportedOperationException("not implemented");
    }
}
