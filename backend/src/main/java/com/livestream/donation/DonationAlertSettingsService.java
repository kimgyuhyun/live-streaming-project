package com.livestream.donation;

import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DonationAlertSettingsService {

    private static final DonationAlertSettings DEFAULT_SETTINGS =
            new DonationAlertSettings(true, 70, true, 70, DonationAlertSettings.TtsRate.NORMAL);

    private final ChannelMapper channelMapper;
    private final DonationAlertSettingsMapper settingsMapper;

    DonationAlertSettingsService(ChannelMapper channelMapper, DonationAlertSettingsMapper settingsMapper) {
        this.channelMapper = channelMapper;
        this.settingsMapper = settingsMapper;
    }

    DonationAlertSettings get(long channelId) {
        if (channelMapper.findById(channelId).isEmpty()) {
            throw new BusinessException(ErrorCode.CHANNEL_NOT_FOUND);
        }
        return settingsMapper.findByChannelId(channelId).orElse(DEFAULT_SETTINGS);
    }

    @Transactional
    public DonationAlertSettings save(long memberId, DonationAlertSettings settings) {
        if (settings.soundEnabled() == null || !validVolume(settings.soundVolume())
                || settings.ttsEnabled() == null || !validVolume(settings.ttsVolume()) || settings.ttsRate() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long channelId = settingsMapper.findOwnedChannelForUpdate(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND));
        settingsMapper.merge(channelId, settings);
        return settings;
    }

    private static boolean validVolume(Integer volume) {
        return volume != null && volume >= 0 && volume <= 100;
    }
}
