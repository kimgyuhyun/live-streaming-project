package com.livestream.donation;

// point_request 한 행을 읽은 것(#74). expired = lease_until < SYSTIMESTAMP (DB가 계산한다)
public record PointRequest(String fingerprint, String status, boolean expired,
                           Integer responseStatus, String responseBody) {
}
