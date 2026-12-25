package com.livestream.channel;

// 채널 이미지의 이름(#177). 올린 것이 없으면 null. 화면이 이름으로 /images/{이름}.jpg 주소를 만든다
public record ChannelImages(String profile, String preview, String banner) {
}
