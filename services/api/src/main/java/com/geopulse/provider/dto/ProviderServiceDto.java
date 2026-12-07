package com.geopulse.provider.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record ProviderServiceDto(
    UUID id,
    UUID categoryId,
    String categoryName,
    BigDecimal baseRate,
    String currency,
    boolean active
) {}
