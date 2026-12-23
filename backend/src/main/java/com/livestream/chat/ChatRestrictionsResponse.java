package com.livestream.chat;

import java.util.List;

public record ChatRestrictionsResponse(List<ChatRestrictionItem> items, boolean hasMore) {
}
