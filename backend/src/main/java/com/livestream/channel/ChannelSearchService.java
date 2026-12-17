package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
class ChannelSearchService {
    private static final int PAGE_SIZE = 20;
    // Match the edge whitespace removed by the browser's String.trim().
    private static final String WHITESPACE = "[\\s\\p{Z}\\uFEFF]";
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");

    private final ChannelMapper channelMapper;

    ChannelSearchService(ChannelMapper channelMapper) {
        this.channelMapper = channelMapper;
    }

    ChannelSearchPage searchChannels(String q, int offset) {
        String query = q == null ? "" : EDGE_WHITESPACE.matcher(q).replaceAll("");
        if (query.length() < 2 || query.length() > 30 || offset < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        List<ChannelSearchItem> rows = channelMapper.searchChannels(query, offset);
        boolean hasMore = rows.size() > PAGE_SIZE;
        return new ChannelSearchPage(hasMore ? rows.subList(0, PAGE_SIZE) : rows, hasMore);
    }
}
