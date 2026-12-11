package com.facelab.dto;

import jakarta.validation.constraints.NotBlank;

public record RecognizeRequest(@NotBlank String imageData) {
}
