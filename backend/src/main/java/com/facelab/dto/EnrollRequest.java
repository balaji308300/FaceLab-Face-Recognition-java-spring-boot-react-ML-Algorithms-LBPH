package com.facelab.dto;

import jakarta.validation.constraints.NotBlank;

public record EnrollRequest(
        @NotBlank String name,
        @NotBlank String imageData
) {
}
