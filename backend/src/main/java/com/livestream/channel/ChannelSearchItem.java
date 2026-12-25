package com.livestream.channel;

record ChannelSearchItem(long channelId, String name, long followerCount, boolean live, String profileImage) {
}
