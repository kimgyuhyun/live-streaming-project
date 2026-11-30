package com.livestream.chat;

record ChatMessage(String type, String nickname, String text, String badge, long sentAt) {
}
