package com.livestream.follow;

import java.time.OffsetDateTime;

record FollowerItem(String nickname, OffsetDateTime followedAt) {
}
