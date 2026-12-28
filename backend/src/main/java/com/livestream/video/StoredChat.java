package com.livestream.video;

record StoredChat(long sentMs, long seq, long memberId, String nickname, String text, boolean streamer) {}
