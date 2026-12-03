package com.livestream.donation;

import com.livestream.channel.ChannelMapper;
import org.springframework.stereotype.Service;

@Service
class DonationAlertSettingsService {

    DonationAlertSettingsService(ChannelMapper channelMapper, DonationAlertSettingsMapper settingsMapper) {
    }

    DonationAlertSettings get(long channelId) {
        throw new UnsupportedOperationException("not implemented");
    }

    DonationAlertSettings save(long memberId, DonationAlertSettings settings) {
        throw new UnsupportedOperationException("not implemented");
    }
}
