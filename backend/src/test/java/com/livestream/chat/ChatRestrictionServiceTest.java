package com.livestream.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

// 막기 전에 걸러지는 입력. 걸러지면 "변경 중" 표시도 DB 쓰기도 없어야 한다
class ChatRestrictionServiceTest {

    private static final long STREAMER_ID = 2L;
    private static final long CHANNEL_ID = 10L;
    private static final long VIEWER_ID = 3L;

    private final ChatRestrictionMapper restrictionMapper = mock(ChatRestrictionMapper.class);
    private final ChannelMapper channelMapper = mock(ChannelMapper.class);
    private final MemberMapper memberMapper = mock(MemberMapper.class);
    private final ChatControlCopies copies = mock(ChatControlCopies.class);
    private final ChatService chatService = mock(ChatService.class);
    private final ChatRestrictionService service =
            new ChatRestrictionService(restrictionMapper, channelMapper, memberMapper, copies, chatService);

    @BeforeEach
    void setUp() {
        Channel channel = new Channel(STREAMER_ID, "채널", "");
        channel.setId(CHANNEL_ID);
        when(channelMapper.findByMemberId(STREAMER_ID)).thenReturn(Optional.of(channel));
        Member streamer = member(STREAMER_ID);
        Member viewer = member(VIEWER_ID);
        when(memberMapper.findById(STREAMER_ID)).thenReturn(Optional.of(streamer));
        when(memberMapper.findByNickname("스트리머")).thenReturn(Optional.of(streamer));
        when(memberMapper.findById(VIEWER_ID)).thenReturn(Optional.of(viewer));
        when(memberMapper.findByNickname("시청자")).thenReturn(Optional.of(viewer));
    }

    private static Member member(long id) {
        Member member = new Member();
        member.setId(id);
        return member;
    }

    private void assertRejected(ErrorCode code, String nickname, Long memberId, String reason) {
        BusinessException rejected = catchThrowableOfType(BusinessException.class, () -> service.restrict(STREAMER_ID,
                new RestrictMemberRequest(nickname, memberId, "TEN_MINUTES", reason)));

        assertThat(rejected.getCode()).isEqualTo(code);
        verifyNoInteractions(copies, restrictionMapper, chatService);
    }

    @Nested
    @DisplayName("ChatRestrictionService.restrict")
    class Restrict {

        @Test
        @DisplayName("should reject with CANNOT_RESTRICT_SELF when the nickname is my own")
        void rejectsOwnNickname() {
            assertRejected(ErrorCode.CANNOT_RESTRICT_SELF, "스트리머", null, null);
        }

        @Test
        @DisplayName("should reject with CANNOT_RESTRICT_SELF when the member id is my own")
        void rejectsOwnMemberId() {
            assertRejected(ErrorCode.CANNOT_RESTRICT_SELF, null, STREAMER_ID, null);
        }

        @Test
        @DisplayName("should reject with MEMBER_NOT_FOUND when no member has the nickname")
        void rejectsUnknownNickname() {
            assertRejected(ErrorCode.MEMBER_NOT_FOUND, "없는이름", null, null);
        }

        @Test
        @DisplayName("should reject with MEMBER_NOT_FOUND when no member has the id")
        void rejectsUnknownMemberId() {
            assertRejected(ErrorCode.MEMBER_NOT_FOUND, null, 999L, null);
        }

        @Test
        @DisplayName("should reject with INVALID_INPUT when both nickname and member id are given")
        void rejectsBothTargets() {
            assertRejected(ErrorCode.INVALID_INPUT, "시청자", VIEWER_ID, null);
        }

        @Test
        @DisplayName("should reject with INVALID_INPUT when neither nickname nor member id is given")
        void rejectsMissingTarget() {
            assertRejected(ErrorCode.INVALID_INPUT, null, null, null);
        }

        @Test
        @DisplayName("should reject with INVALID_INPUT when the reason has 101 visible characters")
        void rejectsLongReason() {
            assertRejected(ErrorCode.INVALID_INPUT, null, VIEWER_ID, "가".repeat(100) + "👍");
        }
    }

    @Nested
    @DisplayName("ChatRestrictionService.list")
    class ListRestrictions {

        @Test
        @DisplayName("should reject with INVALID_INPUT when the offset is negative")
        void rejectsNegativeOffset() {
            BusinessException rejected =
                    catchThrowableOfType(BusinessException.class, () -> service.list(STREAMER_ID, -1, null));

            assertThat(rejected.getCode()).isEqualTo(ErrorCode.INVALID_INPUT);
            verifyNoInteractions(restrictionMapper);
        }
    }
}
