package com.livestream.channel;

import java.util.List;

record ChannelSearchPage(List<ChannelSearchItem> items, boolean hasMore) {
}
