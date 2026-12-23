package com.livestream.chat;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.text.MessageText;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

// 스트리머가 자기 채널에서 쓰지 못하게 한 단어(#171, PRD chat C4). 채팅과 후원 메시지에 적용한다
@Service
public class ChatBannedWordService {

    private static final int MAX_WORDS = 100;
    private static final int WORD_MAX = 20;
    // chat_banned_word.word VARCHAR2(200 CHAR). 결합 문자를 남용하면 보이는 20자 안에서도 넘을 수 있다
    private static final int WORD_MAX_CODE_POINTS = 200;
    private static final String WHITESPACE = "[\\s\\p{Z}]";
    private static final Pattern ALL_WHITESPACE = Pattern.compile(WHITESPACE + "+");
    private static final Pattern EDGE_WHITESPACE =
            Pattern.compile("\\A" + WHITESPACE + "+|(?<!" + WHITESPACE + ")" + WHITESPACE + "+\\z");

    private final ChatBannedWordMapper bannedWordMapper;
    private final ChatSettingsMapper settingsMapper;
    private final ChannelMapper channelMapper;
    private final ChatControlCopies copies;

    ChatBannedWordService(ChatBannedWordMapper bannedWordMapper, ChatSettingsMapper settingsMapper,
                          ChannelMapper channelMapper, ChatControlCopies copies) {
        this.bannedWordMapper = bannedWordMapper;
        this.settingsMapper = settingsMapper;
        this.channelMapper = channelMapper;
        this.copies = copies;
    }

    // 최근에 등록한 순
    List<BannedWord> list(long streamerMemberId) {
        return bannedWordMapper.findByChannelId(ownChannelId(streamerMemberId));
    }

    BannedWord register(long streamerMemberId, String input) {
        String word = wordOf(input);
        String normalizedWord = comparable(word);
        if (normalizedWord.isEmpty() || MessageText.visibleLength(word) > WORD_MAX
                || word.codePointCount(0, word.length()) > WORD_MAX_CODE_POINTS) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long channelId = ownChannelId(streamerMemberId);
        return copies.change(ChatSettingsService.rules(channelId), () -> save(channelId, word, normalizedWord));
    }

    // 이미 지웠거나 다른 채널의 금칙어여도 성공이고, 바뀌는 것은 없다
    void delete(long streamerMemberId, long bannedWordId) {
        long channelId = ownChannelId(streamerMemberId);
        copies.change(ChatSettingsService.rules(channelId), () -> bannedWordMapper.delete(channelId, bannedWordId));
    }

    // chat:rules 사본에 싣는 비교용 단어
    List<String> normalizedWords(long channelId) {
        return bannedWordMapper.findNormalizedWords(channelId);
    }

    // 후원이 포인트를 빼기 전에 부른다. 돈이 움직이는 판정이라 사본이 아니라 DB를 읽는다
    public void requireNoBannedWord(long channelId, String text) {
        if (text.isEmpty()) {
            return;
        }
        String message = comparable(text);
        if (normalizedWords(channelId).stream().anyMatch(message::contains)) {
            throw new BusinessException(ErrorCode.BANNED_WORD);
        }
    }

    // 공백을 먼저 빼야 자모 사이에 공백을 넣은 글도 NFC가 합친다
    static String comparable(String text) {
        String joined = ALL_WHITESPACE.matcher(text).replaceAll("");
        return Normalizer.normalize(joined, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    // 채널 행을 잠가 두 등록이 함께 세지 못하게 한다. 그래야 100개를 넘지 않는다
    private BannedWord save(long channelId, String word, String normalizedWord) {
        settingsMapper.lockChannel(channelId);
        if (bannedWordMapper.findByNormalizedWord(channelId, normalizedWord).isPresent()) {
            throw new BusinessException(ErrorCode.BANNED_WORD_DUPLICATED);
        }
        if (bannedWordMapper.count(channelId) >= MAX_WORDS) {
            throw new BusinessException(ErrorCode.BANNED_WORD_LIMIT);
        }
        bannedWordMapper.insert(channelId, word, normalizedWord);
        return bannedWordMapper.findByNormalizedWord(channelId, normalizedWord).orElseThrow();
    }

    // 제어 문자는 메시지와 같이 공백으로 본다
    private static String wordOf(String input) {
        return input == null ? "" : EDGE_WHITESPACE.matcher(MessageText.normalize(input)).replaceAll("");
    }

    private long ownChannelId(long streamerMemberId) {
        return channelMapper.findByMemberId(streamerMemberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
    }
}
