package com.geopulse.identity.dto;

import com.geopulse.identity.entity.UserRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank @Email @Size(max = 255) String email,
    @NotBlank @Size(min = 8, max = 100) String password,
    @NotBlank @Size(min = 2, max = 120) String fullName,
    @Pattern(regexp = "^\\+?[1-9]\\d{6,14}$", message = "Phone number must be valid E.164 format")
    String phoneNumber,
    @NotNull UserRole role
) {}
