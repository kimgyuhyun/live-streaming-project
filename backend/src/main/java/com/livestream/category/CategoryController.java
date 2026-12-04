package com.livestream.category;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CategoryController {

    private final CategoryMapper categoryMapper;

    CategoryController(CategoryMapper categoryMapper) {
        this.categoryMapper = categoryMapper;
    }

    @GetMapping("/api/categories")
    List<Category> categories() {
        return categoryMapper.findAll();
    }
}
