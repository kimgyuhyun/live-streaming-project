package com.livestream.video;

import java.util.List;

record VideoPatch(String title, Long categoryId, List<String> tags, Boolean isPublic) {}
