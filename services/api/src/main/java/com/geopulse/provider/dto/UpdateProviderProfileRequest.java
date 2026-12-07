package com.geopulse.provider.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

public record UpdateProviderProfileRequest(
    @NotBlank @Size(min = 2, max = 120) String displayName,
    @Size(max = 2000) String bio,
    @NotNull @DecimalMin("1.0") @DecimalMax("100.0") BigDecimal serviceRadiusKm,
    @NotEmpty @Valid List<ProviderServiceItemRequest> services
) {}
