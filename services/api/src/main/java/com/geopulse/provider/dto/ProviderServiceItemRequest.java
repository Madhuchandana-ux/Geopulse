package com.geopulse.provider.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record ProviderServiceItemRequest(
    @NotNull UUID categoryId,
    @NotNull @DecimalMin("0.00") BigDecimal baseRate,
    @Size(min = 3, max = 3) String currency
) {}
