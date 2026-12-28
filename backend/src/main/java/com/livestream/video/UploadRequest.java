package com.livestream.video;

import java.util.List;

record UploadRequest(String title, Long categoryId, List<String> tags, long sizeBytes, boolean replacePrevious) {}
