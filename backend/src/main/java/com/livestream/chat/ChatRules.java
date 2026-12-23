package com.livestream.chat;

import java.util.List;

// chat:rules 사본의 내용(PRD chat C4). bannedWords는 비교용으로 바꾼 단어다
record ChatRules(Audience audience, boolean slowModeEnabled, int slowModeSeconds, List<String> bannedWords) {
}
