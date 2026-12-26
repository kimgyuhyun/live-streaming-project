package com.livestream.member;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/member/MemberMapper.xml
@Mapper
public interface MemberMapper {

    // 생성된 id를 member에 채운다
    void insert(Member member);

    // 소문자 이메일로 찾는다
    boolean existsByEmail(String email);

    boolean existsByNickname(String nickname);

    Optional<Member> findByEmail(String email);

    Optional<Member> findByNickname(String nickname);

    Optional<Member> findById(long id);

    // 트랜잭션이 끝날 때까지 이 회원의 행을 잠근다
    Optional<Member> findByIdForUpdate(long id);

    // 내 채널의 프로필 이미지 이름까지 함께 읽는다(#177)
    Optional<MyInfoResponse> findMyInfo(long id);

    void updateNickname(@Param("id") long id, @Param("nickname") String nickname);

    // 저장된 해시가 아직 currentHash일 때만 바꾼다. 그사이 다른 요청이 바꿨으면 0
    int updatePasswordHash(@Param("id") long id, @Param("currentHash") String currentHash,
                           @Param("newHash") String newHash);

    void updateRole(@Param("id") long id, @Param("role") Role role);
}
