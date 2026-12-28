package com.livestream.channel;

import jakarta.validation.constraints.NotNull;

record ReplaySettingRequest(@NotNull ReplaySetting setting) {}
