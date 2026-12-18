package com.livestream.broadcast;

import java.util.List;

record BroadcastExploreFilter(Long categoryId, List<String> tags, String sort) {
}
