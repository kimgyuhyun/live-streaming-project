package com.livestream.donation;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ChargePaymentMapper {

    void insert(@Param("memberId") long memberId, @Param("paymentId") String paymentId,
                @Param("request") StartPaymentRequest request);

    Optional<ChargePayment> find(@Param("paymentId") String paymentId);
    Optional<ChargePayment> lockForCancellation(@Param("id") long id);

    void markRegistered(@Param("id") long id);

    int claimCredit(@Param("id") long id, @Param("changedAt") OffsetDateTime changedAt,
                    @Param("confirmable") List<PaymentStatus> confirmable);

    int rejectMismatch(@Param("id") long id, @Param("changedAt") OffsetDateTime changedAt,
                       @Param("confirmable") List<PaymentStatus> confirmable);

    void rejectLimit(@Param("id") long id);

    int markFailed(@Param("id") long id, @Param("changedAt") OffsetDateTime changedAt,
                   @Param("confirmable") List<PaymentStatus> confirmable);

    void recordFailedObservation(@Param("id") long id, @Param("changedAt") OffsetDateTime changedAt);

    LocalDateTime databaseNow();

    List<RecheckCandidate> findRecheckCandidates(@Param("now") LocalDateTime now);

    void markRechecked(@Param("paymentId") String paymentId, @Param("checkedAt") LocalDateTime checkedAt);

    int expireReady(@Param("paymentId") String paymentId, @Param("checkedAt") LocalDateTime checkedAt);

    int recordCancellationAttempt(@Param("id") long id, @Param("previousAttempts") int previousAttempts,
                                  @Param("recheckAt") LocalDateTime recheckAt);

    int finishRejection(@Param("id") long id, @Param("changedAt") OffsetDateTime changedAt);

    int startMemberCancellation(@Param("payment") ChargePayment payment, @Param("now") LocalDateTime now);

    int recordMemberCancellationAttempt(@Param("payment") ChargePayment payment,
                                         @Param("recheckAt") LocalDateTime recheckAt);

    int finishMemberCancellation(@Param("payment") ChargePayment payment, @Param("changedAt") OffsetDateTime changedAt);

    int declineMemberCancellation(@Param("payment") ChargePayment payment, @Param("now") LocalDateTime now);
}
