package com.geopulse.provider.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record ServiceCategoryDto(
    UUID id,
    String slug,
    String name,
    String description,
    BigDecimal basePriceHint,
    String currency,
    boolean active
) {}
