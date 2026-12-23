package com.livestream.chat;

record ChatSettings(Audience audience, boolean slowModeEnabled, int slowModeSeconds) {
}
