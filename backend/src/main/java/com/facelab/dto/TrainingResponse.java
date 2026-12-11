package com.facelab.dto;

public record TrainingResponse(boolean trained, int sampleCount, int peopleCount, String message) {
}
