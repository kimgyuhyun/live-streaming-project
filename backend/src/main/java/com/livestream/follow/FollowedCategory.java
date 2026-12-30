package com.livestream.follow;

import java.time.OffsetDateTime;

record FollowedCategory(long id, String name, OffsetDateTime followedAt) {
}
