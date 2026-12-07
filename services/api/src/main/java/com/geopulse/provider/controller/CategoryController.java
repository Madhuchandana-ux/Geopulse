package com.geopulse.provider.controller;

import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.service.CategoryService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public ResponseEntity<List<ServiceCategoryDto>> listCategories() {
        return ResponseEntity.ok(categoryService.listActiveCategories());
    }
}
