package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.chat.ChatBannedWordService;
import com.livestream.chat.ChatRestrictionService;
import com.livestream.chat.ChatService;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import com.livestream.member.Role;
import java.util.Optional;
import org.mockito.ArgumentCaptor;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class DonationServiceTest {

    private static final long DONOR_ID = 1L;
    private static final long STREAMER_ID = 2L;
    private static final long CHANNEL_ID = 10L;
    private static final long BROADCAST_ID = 50L;
    private static final long HOLD_ACCOUNT_ID = 30L;
    private static final long EARN_ACCOUNT_ID = 31L;
    private static final long TRANSFER_ID = 700L;
    private static final long DONATION_ID = 900L;
    private static final String NICKNAME = "후원자";

    private PointMapper pointMapper;
    private DonationMapper donationMapper;
    private ChannelMapper channelMapper;
    private MemberMapper memberMapper;
    private DonationService donationService;
    private final AtomicReference<Donation> inserted = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        pointMapper = mock(PointMapper.class);
        donationMapper = mock(DonationMapper.class);
        channelMapper = mock(ChannelMapper.class);
        memberMapper = mock(MemberMapper.class);
        donationService = new DonationService(pointMapper, donationMapper, channelMapper, memberMapper,
                mock(ChatService.class), mock(ChatRestrictionService.class), mock(ChatBannedWordService.class));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    private static Channel channel(long ownerId, Long liveBroadcastId) {
        Channel channel = new Channel(ownerId, "채널", "");
        channel.setId(CHANNEL_ID);
        channel.setLive(liveBroadcastId != null);
        channel.setLiveBroadcastId(liveBroadcastId);
        return channel;
    }

    // 방송 중인 남의 채널, 후원자 닉네임, 차감·적립 RETURNING, donation id까지 성공 경로를 흉내 낸다.
    // holdAfter가 null이면 차감이 0행(부족)
    private void liveChannelWith(Long holdAfter, long earnAfter) {
        given(channelMapper.findById(CHANNEL_ID)).willReturn(Optional.of(channel(STREAMER_ID, BROADCAST_ID)));
        Member donor = new Member("d@example.com", "hash", NICKNAME, Role.MEMBER);
        donor.setId(DONOR_ID);
        given(memberMapper.findById(DONOR_ID)).willReturn(Optional.of(donor));
        given(pointMapper.nextTransferId()).willReturn(TRANSFER_ID);
        willAnswer(invocation -> {
            HoldChange change = invocation.getArgument(0);
            if (holdAfter != null) {
                change.setAccountId(HOLD_ACCOUNT_ID);
                change.setBalance(holdAfter);
                change.setAvailableBalance(holdAfter);
            }
            return null;
        }).given(pointMapper).subtractFromHold(any(HoldChange.class));
        willAnswer(invocation -> {
            EarnChange change = invocation.getArgument(0);
            change.setAccountId(EARN_ACCOUNT_ID);
            change.setBalance(earnAfter);
            return null;
        }).given(pointMapper).addToEarn(any(EarnChange.class));
        willAnswer(invocation -> {
            Donation donation = invocation.getArgument(0);
            donation.setId(DONATION_ID);
            inserted.set(donation);
            return null;
        }).given(donationMapper).insert(any(Donation.class));
    }

    private void assertRejected(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(code);
    }

    // a + 결합 악센트 9개 = 코드 포인트 10개, 보이는 글자 1개
    private static String combined(int visible, int extraMarksOnLast) {
        String one = "a" + "́".repeat(9);
        return one.repeat(visible) + "́".repeat(extraMarksOnLast);
    }

    @Nested
    @DisplayName("DonationService.donate")
    class Donate {

        @Test
        @DisplayName("should return the donation id, the amount and the new hold balance when a member donates to a live channel")
        void returnsResult() {
            liveChannelWith(700L, 300L);

            DonationResponse response = donationService.donate(DONOR_ID, CHANNEL_ID, 300, "화이팅");

            assertThat(response).isEqualTo(new DonationResponse(DONATION_ID, 300, 700));
        }

        @Test
        @DisplayName("should write a DONATE line of minus the amount and a RECEIVE line of plus the amount with the same transfer id when the donation succeeds")
        void writesLedgerLines() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "화이팅");

            verify(pointMapper).insertLedger(HOLD_ACCOUNT_ID, TRANSFER_ID, "DONATE", -300, 700);
            verify(pointMapper).insertLedger(EARN_ACCOUNT_ID, TRANSFER_ID, "RECEIVE", 300, 300);
        }

        @Test
        @DisplayName("should record the donor's current nickname, the message and the live broadcast id when the donation succeeds")
        void recordsDonation() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "화이팅");

            Donation donation = inserted.get();
            assertThat(donation).extracting(Donation::getTransferId, Donation::getDonorMemberId, Donation::getChannelId,
                            Donation::getBroadcastId, Donation::getAmount, Donation::getMessage, Donation::getDonorNickname)
                    .containsExactly(TRANSFER_ID, DONOR_ID, CHANNEL_ID, BROADCAST_ID, 300L, "화이팅", NICKNAME);
        }

        @Test
        @DisplayName("should store the message with control characters replaced by spaces and surrounding spaces trimmed when the message has a line break and padding")
        void normalizesMessage() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "  안\n녕  ");

            assertThat(inserted.get().getMessage()).isEqualTo("안 녕");
        }

        @Test
        @DisplayName("should store an empty message when the message has only full-width and no-break spaces")
        void storesEmptyForUnicodeBlanks() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "\u3000\u00A0");

            assertThat(inserted.get().getMessage()).isEmpty();
        }

        @Test
        @DisplayName("should accept the donation when the amount is exactly 100")
        void acceptsMinimum() {
            liveChannelWith(900L, 100L);

            DonationResponse response = donationService.donate(DONOR_ID, CHANNEL_ID, 100, "");

            assertThat(response.amount()).isEqualTo(100L);
        }

        @Test
        @DisplayName("should accept the donation when the message has exactly 100 visible characters")
        void acceptsHundredCharacters() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "가".repeat(100));

            assertThat(inserted.get().getMessage()).isEqualTo("가".repeat(100));
        }

        @Test
        @DisplayName("should store an empty message when the message is missing")
        void storesEmptyForMissing() {
            liveChannelWith(700L, 300L);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, null);

            assertThat(inserted.get().getMessage()).isEmpty();
        }

        @Test
        @DisplayName("should accept the donation when the message has exactly 1,000 code points within 100 visible characters")
        void acceptsThousandCodePoints() {
            liveChannelWith(700L, 300L);
            String message = combined(100, 0);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, message);

            assertThat(inserted.get().getMessage()).isEqualTo(message);
        }

        @Test
        @DisplayName("should still donate when creating the streamer's earn account hits a duplicate key")
        void toleratesEarnAccountRace() {
            liveChannelWith(700L, 300L);
            given(pointMapper.createEarnAccountIfAbsent(STREAMER_ID)).willThrow(new DuplicateKeyException("uk"));

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "");

            verify(pointMapper).insertLedger(EARN_ACCOUNT_ID, TRANSFER_ID, "RECEIVE", 300, 300);
        }

        @Test
        @DisplayName("should add the received amount to exactly one earn slot between 0 and 15 when a member donates 300")
        void addsToOneEarnSlot() {
            liveChannelWith(700L, 300L);
            ArgumentCaptor<EarnChange> added = ArgumentCaptor.forClass(EarnChange.class);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "");

            verify(pointMapper).addToEarn(added.capture());
            assertThat(added.getAllValues()).singleElement()
                    .satisfies(change -> assertThat(change.getSlot()).isBetween(0, 15));
        }

        @Test
        @DisplayName("should create sixteen earn slots when this donation creates the streamer's earn account")
        void createsSlotsWithAccount() {
            liveChannelWith(700L, 300L);
            given(pointMapper.createEarnAccountIfAbsent(STREAMER_ID)).willReturn(1);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "");

            verify(pointMapper).createEarnSlots(STREAMER_ID, 16);
        }

        @Test
        @DisplayName("should not create earn slots when the streamer's earn account already exists")
        void skipsSlotsForExistingAccount() {
            liveChannelWith(700L, 300L);
            given(pointMapper.createEarnAccountIfAbsent(STREAMER_ID)).willReturn(0);

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "");

            verify(pointMapper, never()).createEarnSlots(anyLong(), anyInt());
        }

        @Test
        @DisplayName("should not create earn slots when another donation created the streamer's earn account first")
        void skipsSlotsAfterAccountRace() {
            liveChannelWith(700L, 300L);
            given(pointMapper.createEarnAccountIfAbsent(STREAMER_ID)).willThrow(new DuplicateKeyException("uk"));

            donationService.donate(DONOR_ID, CHANNEL_ID, 300, "");

            verify(pointMapper, never()).createEarnSlots(anyLong(), anyInt());
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching any account when the amount is 50")
        void rejectsBelowMinimum() {
            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 50, ""), ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching any account when the amount is 150")
        void rejectsNonUnit() {
            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 150, ""), ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching any account when the message has 101 visible characters")
        void rejectsLongMessage() {
            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, "가".repeat(101)),
                    ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw INVALID_INPUT without touching any account when the message has 1,001 code points")
        void rejectsTooManyCodePoints() {
            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, combined(100, 1)),
                    ErrorCode.INVALID_INPUT);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw CHANNEL_NOT_FOUND when the channel does not exist")
        void rejectsMissingChannel() {
            given(channelMapper.findById(CHANNEL_ID)).willReturn(Optional.empty());

            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, ""), ErrorCode.CHANNEL_NOT_FOUND);
        }

        @Test
        @DisplayName("should throw DONATION_OWN_CHANNEL without touching any account when the member donates to their own channel")
        void rejectsOwnChannel() {
            given(channelMapper.findById(CHANNEL_ID)).willReturn(Optional.of(channel(DONOR_ID, BROADCAST_ID)));

            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, ""), ErrorCode.DONATION_OWN_CHANNEL);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw DONATION_NOT_LIVE without touching any account when the channel has no live broadcast")
        void rejectsOffline() {
            given(channelMapper.findById(CHANNEL_ID)).willReturn(Optional.of(channel(STREAMER_ID, null)));

            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, ""), ErrorCode.DONATION_NOT_LIVE);
            verifyNoInteractions(pointMapper);
        }

        @Test
        @DisplayName("should throw POINT_INSUFFICIENT without adding to the streamer or writing ledger lines when the hold subtraction updates no row")
        void rejectsInsufficient() {
            liveChannelWith(null, 300L);

            assertRejected(() -> donationService.donate(DONOR_ID, CHANNEL_ID, 300, ""), ErrorCode.POINT_INSUFFICIENT);
            verify(pointMapper, never()).addToEarn(any(EarnChange.class));
            verify(pointMapper, never()).insertLedger(anyLong(), anyLong(), anyString(), anyLong(), anyLong());
        }
    }
}
