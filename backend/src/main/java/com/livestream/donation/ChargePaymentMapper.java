package com.livestream.donation;

import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ChargePaymentMapper {

    void insert(@Param("memberId") long memberId, @Param("paymentId") String paymentId,
                @Param("request") StartPaymentRequest request);

    Optional<ChargePayment> find(@Param("paymentId") String paymentId);

    void markRegistered(@Param("id") long id);

    int claimCredit(@Param("id") long id, @Param("status") PaymentStatus status);

    int rejectMismatch(@Param("id") long id, @Param("status") PaymentStatus status);

    void rejectLimit(@Param("id") long id);

    int markFailed(@Param("id") long id, @Param("status") PaymentStatus status);
}
