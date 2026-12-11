package com.facelab.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchEnrollRequest(
        @NotBlank String name,
        @NotEmpty
        @Size(min = 20, max = 30)
        List<@NotNull @NotBlank String> images
) {
}
