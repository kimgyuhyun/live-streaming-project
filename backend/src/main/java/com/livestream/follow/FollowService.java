package com.livestream.follow;

import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.chat.ChatControlCopies;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

// 팔로우·취소·팔로우 여부(#37, PRD viewer 작은 결정). 세 가지 모두 없는 채널은 CHANNEL_NOT_FOUND,
// 자기 채널은 CANNOT_FOLLOW_OWN_CHANNEL(화면은 팔로우 여부의 이 400으로 내 채널 버튼을 숨긴다)
@Service
public class FollowService {

    public static final int FOLLOWING_PAGE_SIZE = 20;
    private static final int FOLLOWER_PAGE_SIZE = 20;
    private static final int MAX_NICKNAME_LENGTH = 12;

    private final FollowMapper followMapper;
    private final ChannelMapper channelMapper;
    private final ChatControlCopies copies;

    public FollowService(FollowMapper followMapper, ChannelMapper channelMapper, ChatControlCopies copies) {
        this.followMapper = followMapper;
        this.channelMapper = channelMapper;
        this.copies = copies;
    }

    // 새로 들어갔을 때만 팔로워 수 +1. 숫자는 DB가 더한다(읽고 더해 쓰면 동시 팔로우에서 잃는다 — defect-repro 기록은 issue-37.md)
    public void follow(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        copies.change(ChatControlCopies.Copy.access(channelId, memberId), () -> {
            if (insertIfAbsent(memberId, channelId)) {
                channelMapper.increaseFollowerCount(channelId);
            }
            return null;
        });
    }

    // 실제로 지웠을 때만 팔로워 수 -1. 팔로우하지 않았으면 아무것도 바뀌지 않는다(0 아래로 내려가지 않는다)
    public void unfollow(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        copies.change(ChatControlCopies.Copy.access(channelId, memberId), () -> {
            if (followMapper.delete(memberId, channelId) == 1) {
                channelMapper.decreaseFollowerCount(channelId);
            }
            return null;
        });
    }

    public boolean isFollowing(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        return followMapper.exists(memberId, channelId);
    }

    FollowStatusResponse status(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        return followMapper.status(memberId, channelId);
    }

    void enableNotifications(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        if (followMapper.enableNotifications(memberId, channelId) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOLLOWING);
        }
    }

    void disableNotifications(long memberId, long channelId) {
        checkFollowable(memberId, channelId);
        if (followMapper.disableNotifications(memberId, channelId) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOLLOWING);
        }
    }

    // 21개를 물어 20개를 돌려주고, 21번째가 있으면 hasMore true. offset이 음수면 INVALID_INPUT(#38)
    public FollowingResponse following(long memberId, int offset) {
        if (offset < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<FollowingChannel> rows = followMapper.findFollowing(memberId, offset, FOLLOWING_PAGE_SIZE + 1);
        List<FollowingChannel> items = rows.stream()
                .limit(FOLLOWING_PAGE_SIZE)
                .map(FollowService::withDefaultTitle)
                .toList();
        return new FollowingResponse(items, rows.size() > FOLLOWING_PAGE_SIZE);
    }

    FollowersResponse followers(long memberId, int offset, String nickname) {
        if (offset < 0 || (nickname != null && nickname.length() > MAX_NICKNAME_LENGTH)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long channelId = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
        List<FollowerItem> rows = followMapper.findFollowers(channelId, nickname, offset, FOLLOWER_PAGE_SIZE + 1);
        return new FollowersResponse(rows.stream().limit(FOLLOWER_PAGE_SIZE).toList(), rows.size() > FOLLOWER_PAGE_SIZE);
    }

    // 제목을 정한 적 없으면 "{채널 이름}의 방송"(확정 사양 4절, ChannelService.find와 같은 규칙)
    private static FollowingChannel withDefaultTitle(FollowingChannel row) {
        return new FollowingChannel(row.channelId(), row.name(), row.live(),
                Objects.requireNonNullElse(row.title(), row.name() + "의 방송"), row.profileImage(), row.previewImage());
    }

    private void checkFollowable(long memberId, long channelId) {
        Channel channel = channelMapper.findById(channelId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        if (channel.getMemberId() == memberId) {
            throw new BusinessException(ErrorCode.CANNOT_FOLLOW_OWN_CHANNEL);
        }
    }

    // 같은 회원의 팔로우가 동시에 두 번 오면 늦은 쪽의 MERGE가 기본 키에 걸린다. 이미 팔로우한 것과 같다
    private boolean insertIfAbsent(long memberId, long channelId) {
        try {
            return followMapper.insertIfAbsent(memberId, channelId) == 1;
        } catch (DuplicateKeyException alreadyFollowing) {
            return false;
        }
    }
}
