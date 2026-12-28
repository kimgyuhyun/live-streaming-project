package com.livestream.channel;

import com.livestream.category.Category;
import java.util.List;

// live는 진행 중 방송이 있으면 true(#11). description은 저장값이 NULL(빈 소개)이면 "".
// title은 방송 제목, 정한 적 없으면 "{name}의 방송"(#13). demo는 운영자가 데모 표시를 붙였으면 true(#14).
// followerCount는 그 채널을 팔로우한 회원 수(#37). 내가 팔로우했는지는 넣지 않는다(nginx가 1초 캐시한다).
// images는 올린 이미지의 이름(#177).
// viewerCount는 지금 시청자 수(#39). 방송 중이 아니거나 판이 없으면 0
public record ChannelResponse(long id, String name, String description, boolean live, String title, boolean demo,
                              long followerCount, long viewerCount, Category category, List<String> tags,
                              List<String> links, ChannelImages images, ReplaySetting replaySetting) {
    public ChannelResponse(long id, String name, String description, boolean live, String title, boolean demo,
                           long followerCount, long viewerCount, Category category, List<String> tags,
                           List<String> links, ChannelImages images) {
        this(id, name, description, live, title, demo, followerCount, viewerCount, category, tags, links, images, null);
    }
}
