package com.livestream.channel;

import java.util.Set;

// 재발급 뒤 그 채널의 송출 연결을 끊는 쪽. 구현은 broadcast.MediaMtxClient.
// broadcast가 키 확인으로 channel을 부르므로, channel은 broadcast를 모르게 여기에 둔다
// 두 메서드 모두 연결 목록을 읽지 못하면 예외를 던지고, 연결 하나를 끊지 못한 것은 던지지 않고 경고 로그만 남긴다
public interface PublisherDisconnector {

    // 그 채널로 송출 중인 연결을 끊고, 같은 목록에서 아직 송출을 시작하지 않은 연결의 ID를 돌려준다.
    // 시작 전에는 어느 채널로 송출할지 알 수 없어 다른 채널의 연결도 들어 있다
    Set<String> disconnect(long channelId);

    // connectionIds 가운데 그 채널로 송출 중인 연결만 끊는다
    void disconnect(long channelId, Set<String> connectionIds);
}
