package com.livestream.video;

import java.time.Instant;

record SignedUrl(String url, Instant expiresAt) {}
