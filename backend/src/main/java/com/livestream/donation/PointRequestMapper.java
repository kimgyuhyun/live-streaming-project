package com.livestream.donation;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// SQL은 resources/mapper/donation/PointRequestMapper.xml(#74)
@Mapper
public interface PointRequestMapper {

    // PROCESSING, lease_until = 지금 + 30초. 같은 회원·키가 있으면 DuplicateKeyException
    void insertProcessing(PointRequestCommand command);

    Optional<PointRequest> findByKey(@Param("memberId") long memberId, @Param("requestKey") String requestKey);

    // 만료된 PROCESSING을 넘겨받는다. 1이면 넘겨받음
    int takeOverExpired(@Param("memberId") long memberId, @Param("requestKey") String requestKey);

    int markDone(@Param("memberId") long memberId, @Param("requestKey") String requestKey,
                 @Param("responseStatus") int responseStatus, @Param("responseBody") String responseBody);

    // created_at < 지금 - 24시간인 것을 1,000행까지 지운다
    int deleteOlderThanDayBatch();

    // 남은 요청 기록 수(#80, 원장 대조 로그)
    long countAll();
}
