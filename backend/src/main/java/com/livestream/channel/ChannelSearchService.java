package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
class ChannelSearchService {
    private static final int PAGE_SIZE = 20;

    private final ChannelMapper channelMapper;

    ChannelSearchService(ChannelMapper channelMapper) {
        this.channelMapper = channelMapper;
    }

    ChannelSearchPage searchChannels(String q, int offset) {
        String query = q == null ? "" : q.strip();
        if (query.length() < 2 || query.length() > 30 || offset < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        List<ChannelSearchItem> rows = channelMapper.searchChannels(query, offset);
        boolean hasMore = rows.size() > PAGE_SIZE;
        return new ChannelSearchPage(hasMore ? rows.subList(0, PAGE_SIZE) : rows, hasMore);
    }
}
