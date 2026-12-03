package com.livestream.donation;

record DonationAlertSettings(Boolean soundEnabled, Integer soundVolume, Boolean ttsEnabled, Integer ttsVolume,
                             TtsRate ttsRate) {
    enum TtsRate {
        NORMAL, FAST, FASTER
    }
}
