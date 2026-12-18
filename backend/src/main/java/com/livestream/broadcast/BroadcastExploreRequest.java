package com.livestream.broadcast;

import java.util.List;

record BroadcastExploreRequest(String categoryId, List<String> tags, String sort, String cursor) {
}
