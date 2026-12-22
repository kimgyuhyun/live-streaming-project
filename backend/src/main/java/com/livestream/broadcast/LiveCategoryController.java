package com.livestream.broadcast;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// 메인·사이드바의 인기 카테고리(#165). 누구나 본다
@RestController
class LiveCategoryController {

    private final LiveCategoryService liveCategoryService;

    LiveCategoryController(LiveCategoryService liveCategoryService) {
        this.liveCategoryService = liveCategoryService;
    }

    @GetMapping("/api/broadcasts/categories")
    List<LiveCategory> liveCategories() {
        throw new UnsupportedOperationException("not implemented");
    }
}
