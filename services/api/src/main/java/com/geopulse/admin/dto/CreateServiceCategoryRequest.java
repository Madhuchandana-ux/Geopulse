package com.geopulse.admin.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateServiceCategoryRequest(
    @NotBlank @Size(max = 64) @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$", message = "must be lowercase alphanumeric with hyphens")
    String slug,
    @NotBlank @Size(max = 100) String name,
    @Size(max = 1000) String description,
    @DecimalMin("0.00") BigDecimal basePriceHint,
    @Size(min = 3, max = 3) String currency,
    Boolean active
) {}
