package com.facelab.dto;

import java.time.Instant;

public record FaceSampleResponse(Long id, String imageData, Instant createdAt) {
}
