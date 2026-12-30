package com.livestream.follow;

import org.springframework.stereotype.Service;

@Service
class CategoryFollowService {
    public void follow(long memberId, long categoryId) {
        throw new UnsupportedOperationException("not implemented");
    }

    public void unfollow(long memberId, long categoryId) {
        throw new UnsupportedOperationException("not implemented");
    }

    FollowingCategories following(long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
