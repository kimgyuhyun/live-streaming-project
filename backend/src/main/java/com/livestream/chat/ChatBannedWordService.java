package com.livestream.chat;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class ChatBannedWordService {

    List<BannedWord> list(long streamerMemberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    BannedWord register(long streamerMemberId, String word) {
        throw new UnsupportedOperationException("not implemented");
    }

    void delete(long streamerMemberId, long bannedWordId) {
        throw new UnsupportedOperationException("not implemented");
    }

    List<String> normalizedWords(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    public void requireNoBannedWord(long channelId, String text) {
        throw new UnsupportedOperationException("not implemented");
    }

    static String comparable(String text) {
        throw new UnsupportedOperationException("not implemented");
    }
}
