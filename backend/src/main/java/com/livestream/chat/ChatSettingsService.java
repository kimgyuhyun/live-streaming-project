package com.livestream.chat;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.function.LongConsumer;
import org.springframework.stereotype.Service;

@Service
class ChatSettingsService {

    private static final ChatSettings DEFAULTS = new ChatSettings(Audience.ALL, false, 5);
    private final ChannelMapper channels;
    private final ChatSettingsMapper settings;
    private final ChatControlCopies copies;

    ChatSettingsService(ChannelMapper channels, ChatSettingsMapper settings, ChatControlCopies copies) {
        this.channels = channels;
        this.settings = settings;
        this.copies = copies;
    }

    ChatSettings get(long memberId) {
        return forChannel(channelId(memberId));
    }

    ChatSettings forChannel(long channelId) {
        return settings.findByChannelId(channelId).orElse(DEFAULTS);
    }

    static ChatControlCopies.Copy rules(long channelId) {
        return new ChatControlCopies.Copy("chat:rules:" + channelId, "chat:rules:changing:" + channelId);
    }

    ChatSettings updateAudience(long memberId, Audience audience) {
        return change(memberId, id -> settings.saveAudience(id, audience));
    }

    ChatSettings updateSlowMode(long memberId, boolean enabled, int seconds) {
        return change(memberId, id -> settings.saveSlowMode(id, enabled, seconds));
    }

    private ChatSettings change(long memberId, LongConsumer save) {
        long channelId = channelId(memberId);
        return copies.change(rules(channelId), () -> {
            settings.lockChannel(channelId);
            save.accept(channelId);
            return forChannel(channelId);
        });
    }

    private long channelId(long memberId) {
        return channels.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND)).getId();
    }
}
