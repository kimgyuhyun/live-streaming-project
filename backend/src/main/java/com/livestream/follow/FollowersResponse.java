package com.livestream.follow;

import java.util.List;

record FollowersResponse(List<FollowerItem> items, boolean hasMore) {
}
