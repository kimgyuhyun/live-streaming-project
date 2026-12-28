package com.livestream.video;

import java.time.Instant;

record Claim(long videoId, String token, Instant expiresAt) {}
