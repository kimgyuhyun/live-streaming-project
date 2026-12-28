package com.livestream.video;

import java.time.Instant;
import java.util.Map;

record UploadTicket(long videoId, String uploadUrl, Map<String, String> headers, Instant expiresAt) {}
