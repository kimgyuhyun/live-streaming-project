package com.livestream.chat;

import com.livestream.channel.ChannelMapper;
import com.livestream.member.MemberMapper;
import org.springframework.stereotype.Service;

@Service
public class ChatRestrictionService {

    public ChatRestrictionService(ChatRestrictionMapper restrictionMapper, ChannelMapper channelMapper,
                                  MemberMapper memberMapper, ChatControlCopies copies, ChatService chatService) {
    }

    ChatRestrictionsResponse list(long streamerMemberId, int offset, String nickname) {
        throw new UnsupportedOperationException("not implemented");
    }

    ChatRestrictionItem restrict(long streamerMemberId, RestrictMemberRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    void release(long streamerMemberId, long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    public void requireNotRestricted(long channelId, long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
