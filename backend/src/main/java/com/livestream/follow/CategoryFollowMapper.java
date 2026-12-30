package com.livestream.follow;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface CategoryFollowMapper {
    boolean exists(long categoryId);

    int insert(@Param("memberId") long memberId, @Param("categoryId") long categoryId);

    int delete(@Param("memberId") long memberId, @Param("categoryId") long categoryId);

    List<FollowedCategory> following(long memberId);
}
