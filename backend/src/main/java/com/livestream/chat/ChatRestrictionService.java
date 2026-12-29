package com.livestream.chat;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.text.MessageText;
import com.livestream.member.Member;
import com.livestream.member.MemberMapper;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

// 스트리머가 자기 채널에서 회원의 채팅과 후원을 막고 푼다(#169, PRD chat C4·C5)
@Service
public class ChatRestrictionService {

    private static final int PAGE_SIZE = 20;
    private static final int MAX_NICKNAME_LENGTH = 12;
    private static final int REASON_MAX = 100;
    // chat_restriction.reason VARCHAR2(1000 CHAR). 결합 문자를 남용하면 보이는 100자 안에서도 넘을 수 있다
    private static final int REASON_MAX_CODE_POINTS = 1_000;

    private final ChatRestrictionMapper restrictionMapper;
    private final ChannelMapper channelMapper;
    private final MemberMapper memberMapper;
    private final ChatControlCopies copies;
    private final ChatService chatService;

    public ChatRestrictionService(ChatRestrictionMapper restrictionMapper, ChannelMapper channelMapper,
                                  MemberMapper memberMapper, ChatControlCopies copies, ChatService chatService) {
        this.restrictionMapper = restrictionMapper;
        this.channelMapper = channelMapper;
        this.memberMapper = memberMapper;
        this.copies = copies;
        this.chatService = chatService;
    }

    // 21개를 물어 20개를 돌려주고, 21번째가 있으면 hasMore true
    ChatRestrictionsResponse list(long streamerMemberId, int offset, String nickname) {
        if (offset < 0 || (nickname != null && nickname.length() > MAX_NICKNAME_LENGTH)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<ChatRestrictionItem> rows = restrictionMapper.findActiveItems(ownChannelId(streamerMemberId), nickname,
                offset, PAGE_SIZE + 1);
        return new ChatRestrictionsResponse(rows.stream().limit(PAGE_SIZE).toList(), rows.size() > PAGE_SIZE);
    }

    // 이미 막힌 회원이면 지금부터 새 기간으로 바뀐다. 커밋된 뒤에만 지난 글을 가린다
    ChatRestrictionItem restrict(long streamerMemberId, RestrictMemberRequest request) {
        RestrictionDuration duration = durationOf(request.duration());
        String reason = reasonOf(request.reason());
        boolean hasNickname = request.nickname() != null && !request.nickname().isBlank();
        if (hasNickname == (request.memberId() != null)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long channelId = ownChannelId(streamerMemberId);
        Optional<Member> target = hasNickname
                ? memberMapper.findByNickname(request.nickname()) : memberMapper.findById(request.memberId());
        long memberId = target.orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND)).getId();
        if (memberId == streamerMemberId) {
            throw new BusinessException(ErrorCode.CANNOT_RESTRICT_SELF);
        }

        ChatRestrictionItem item = copies.change(ChatControlCopies.Copy.access(channelId, memberId),
                () -> save(channelId, memberId, duration, reason));
        chatService.publishHide(channelId, memberId);
        return item;
    }

    // 막혀 있지 않아도 성공이다
    void release(long streamerMemberId, long memberId) {
        long channelId = ownChannelId(streamerMemberId);
        copies.change(ChatControlCopies.Copy.access(channelId, memberId),
                () -> restrictionMapper.delete(channelId, memberId));
    }

    // 후원이 포인트를 빼기 전에 부른다. 돈이 움직이는 판정이라 사본이 아니라 DB를 읽는다
    public void requireNotRestricted(long channelId, long memberId) {
        findActive(channelId, memberId).ifPresent(restriction -> {
            throw restriction.rejection();
        });
    }

    public Optional<ActiveRestriction> findActive(long channelId, long memberId) {
        return restrictionMapper.findActive(channelId, memberId);
    }

    // 같은 회원을 처음 막는 요청이 동시에 오면 늦은 MERGE가 기본 키에 걸린다. 그때는 행이 있으므로 다시 하면 덮어쓴다
    private ChatRestrictionItem save(long channelId, long memberId, RestrictionDuration duration, String reason) {
        try {
            restrictionMapper.merge(channelId, memberId, duration, reason);
        } catch (DuplicateKeyException alreadyRestricted) {
            restrictionMapper.merge(channelId, memberId, duration, reason);
        }
        restrictionMapper.hide(channelId, memberId);
        return restrictionMapper.findItem(channelId, memberId).orElseThrow();
    }

    private long ownChannelId(long streamerMemberId) {
        return channelMapper.findByMemberId(streamerMemberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
    }

    private static RestrictionDuration durationOf(String name) {
        for (RestrictionDuration duration : RestrictionDuration.values()) {
            if (duration.name().equals(name)) {
                return duration;
            }
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT);
    }

    // 비었으면 사유 없음(null)
    private static String reasonOf(String input) {
        String reason = input == null ? "" : MessageText.normalize(input);
        if (MessageText.visibleLength(reason) > REASON_MAX
                || reason.codePointCount(0, reason.length()) > REASON_MAX_CODE_POINTS) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return reason.isEmpty() ? null : reason;
    }
}
