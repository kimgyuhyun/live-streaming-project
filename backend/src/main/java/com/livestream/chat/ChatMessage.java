package com.livestream.chat;

record ChatMessage(String type, long memberId, String nickname, String text, String badge, long sentAt) {
}
