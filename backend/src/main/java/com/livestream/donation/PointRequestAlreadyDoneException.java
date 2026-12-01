package com.livestream.donation;

// 결과를 저장하려 했는데 같은 키 기록이 이미 DONE이다 — 만료를 넘겨받은 다른 요청이 먼저 끝냈다(#74).
// 던지면 그 트랜잭션의 돈 이동이 롤백되고, PointRequestGuard가 먼저 끝난 결과를 재생한다
class PointRequestAlreadyDoneException extends RuntimeException {
}
