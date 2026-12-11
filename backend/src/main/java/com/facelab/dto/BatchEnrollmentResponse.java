package com.facelab.dto;

public record BatchEnrollmentResponse(
        PersonResponse person,
        int savedSampleCount,
        int skippedFrameCount
) {
}
