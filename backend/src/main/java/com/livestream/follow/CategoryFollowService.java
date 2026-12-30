package com.livestream.follow;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CategoryFollowService {
    private final CategoryFollowMapper mapper;

    CategoryFollowService(CategoryFollowMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public void follow(long memberId, long categoryId) {
        requireCategory(categoryId);
        try {
            mapper.insert(memberId, categoryId);
        } catch (DuplicateKeyException alreadyFollowing) {
            // 유일한 고유 제약은 회원·카테고리 기본 키다. 기존 등록 시각을 유지한다.
        }
    }

    @Transactional
    public void unfollow(long memberId, long categoryId) {
        requireCategory(categoryId);
        mapper.delete(memberId, categoryId);
    }

    private void requireCategory(long categoryId) {
        if (!mapper.exists(categoryId)) {
            throw new BusinessException(ErrorCode.FOLLOW_CATEGORY_NOT_FOUND);
        }
    }

    FollowingCategories following(long memberId) {
        return new FollowingCategories(mapper.following(memberId));
    }
}
