package com.livestream.member;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/member/SocialAccountMapper.xml
@Mapper
interface SocialAccountMapper {

    void insert(@Param("memberId") long memberId, @Param("provider") SocialProvider provider,
                @Param("subject") String subject);

    Optional<Member> findMember(@Param("provider") SocialProvider provider, @Param("subject") String subject);

    // 회사 이름순
    List<SocialProvider> findProviders(long memberId);

    void delete(@Param("memberId") long memberId, @Param("provider") SocialProvider provider);
}
