package com.livestream.video;

import java.util.List;

record ReplayChatPage(List<ReplayChatItem> items, long untilMs, boolean hasAny) {}
