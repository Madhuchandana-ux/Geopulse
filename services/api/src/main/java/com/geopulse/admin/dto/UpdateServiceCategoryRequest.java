package com.geopulse.admin.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record UpdateServiceCategoryRequest(
    @Size(min = 1, max = 100) String name,
    @Size(max = 1000) String description,
    @DecimalMin("0.00") BigDecimal basePriceHint,
    @Size(min = 3, max = 3) String currency,
    Boolean active
) {}
