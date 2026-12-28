package com.livestream.channel;

import com.livestream.category.Category;
import com.livestream.category.CategoryMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {

    private final ChannelMapper channelMapper;
    private final ViewerCountReader viewerCountReader;
    private final CategoryMapper categoryMapper;

    public ChannelService(ChannelMapper channelMapper, ViewerCountReader viewerCountReader, CategoryMapper categoryMapper) {
        this.channelMapper = channelMapper;
        this.viewerCountReader = viewerCountReader;
        this.categoryMapper = categoryMapper;
    }

    @Transactional
    public ChannelResponse updateReplaySetting(long memberId, ReplaySetting setting) {
        channelMapper.updateReplaySetting(memberId, setting);
        return findMine(memberId);
    }

    public ChannelResponse find(long channelId) {
        return toResponse(findChannel(channelId));
    }

    // 스튜디오가 내 채널 id와 지금 값을 읽는다
    public ChannelResponse findMine(long memberId) {
        Channel channel = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        return toStudioResponse(channel);
    }

    // 주인만 고친다. 채널마다 주인이 달라 경로 규칙(SecurityConfig)으로는 막을 수 없다
    public ChannelResponse update(long channelId, long memberId, UpdateChannelRequest request) {
        Channel channel = findChannel(channelId);
        if (channel.getMemberId() != memberId) {
            throw new BusinessException(ErrorCode.CHANNEL_NOT_OWNER);
        }
        channelMapper.update(channelId, request.name(), request.description());
        channel.setName(request.name());
        channel.setDescription(request.description());
        return toResponse(channel);
    }

    // 내 채널의 방송 제목을 바꾼다. 방송 중이면 다음 조회부터 새 제목이 보인다
    public ChannelResponse updateTitle(long memberId, UpdateTitleRequest request) {
        Channel channel = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        channelMapper.updateTitle(channel.getId(), request.title());
        channel.setTitle(request.title());
        return toStudioResponse(channel);
    }

    public ChannelResponse updateCategory(long memberId, UpdateCategoryRequest request) {
        Channel channel = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        Long categoryId = request.categoryId();
        Category category = categoryId == null ? null : categoryMapper.findById(categoryId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CATEGORY_NOT_FOUND));
        channelMapper.updateCategory(channel.getId(), categoryId);
        channel.setCategory(category);
        return toStudioResponse(channel);
    }

    @Transactional
    public ChannelResponse updateTags(long memberId, UpdateTagsRequest request) {
        List<String> tags = request.tags();
        Set<String> normalized = new HashSet<>();
        for (String tag : tags) {
            if (!normalized.add(tag.toLowerCase(Locale.ROOT))) {
                throw new BusinessException(ErrorCode.TAG_DUPLICATED);
            }
        }

        Channel channel = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        long channelId = channel.getId();
        // 태그가 아직 없어도 채널 행을 잠가 같은 채널의 교체가 한 번에 하나씩 실행되게 한다.
        channelMapper.lockForTagUpdate(channelId);
        channelMapper.deleteTags(channelId);
        for (int index = 0; index < tags.size(); index++) {
            channelMapper.insertTag(channelId, index + 1, tags.get(index));
        }
        channel.setTags(tags);
        return toStudioResponse(channel);
    }

    @Transactional
    public ChannelResponse updateLinks(long memberId, UpdateLinksRequest request) {
        Channel channel = channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        long channelId = channel.getId();
        List<String> links = request.links();
        // 태그 교체와 같은 채널 행 잠금으로 링크 목록이 비어 있어도 교체를 직렬화한다.
        channelMapper.lockForTagUpdate(channelId);
        channelMapper.deleteLinks(channelId);
        for (int index = 0; index < links.size(); index++) {
            channelMapper.insertLink(channelId, index + 1, links.get(index));
        }
        channel.setLinks(links);
        return toStudioResponse(channel);
    }

    // 운영자가 채널에 데모 표시를 붙인다(PRD channel C3). 이미 데모 채널이어도 같은 응답
    public ChannelResponse markDemo(long channelId) {
        Channel channel = findChannel(channelId);
        channelMapper.markDemo(channelId);
        channel.setDemo(true);
        return toResponse(channel);
    }

    private Channel findChannel(long channelId) {
        return channelMapper.findById(channelId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
    }

    // live는 진행 중 방송이 있는지(ChannelMapper가 broadcast에서 함께 읽는다). 빈 소개는 Oracle에서 NULL로 읽힌다.
    // 제목을 정한 적 없으면 "{채널 이름}의 방송"(확정 사양 4절). demo는 운영자가 붙인 데모 표시(#14). followerCount는 팔로워 수(#37)
    private ChannelResponse toStudioResponse(Channel channel) {
        return toResponse(channel, channelMapper.replaySetting(channel.getId()));
    }

    private ChannelResponse toResponse(Channel channel) {
        return toResponse(channel, null);
    }

    private ChannelResponse toResponse(Channel channel, ReplaySetting setting) {
        return new ChannelResponse(channel.getId(), channel.getName(),
                Objects.requireNonNullElse(channel.getDescription(), ""), channel.isLive(),
                Objects.requireNonNullElse(channel.getTitle(), channel.getName() + "의 방송"), channel.isDemo(),
                channel.getFollowerCount(), viewerCountOf(channel), channel.getCategory(), channel.getTags(), channel.getLinks(),
                new ChannelImages(channel.getProfileImage(), channel.getPreviewImage(), channel.getBannerImage()), setting);
    }

    // 방송 중일 때만 판을 읽는다(#39). 읽는 쪽은 MediaMTX를 부르지 않는다(PRD viewer V1)
    private long viewerCountOf(Channel channel) {
        Long liveBroadcastId = channel.getLiveBroadcastId();
        return liveBroadcastId == null ? 0 : viewerCountReader.viewerCount(liveBroadcastId);
    }
}

