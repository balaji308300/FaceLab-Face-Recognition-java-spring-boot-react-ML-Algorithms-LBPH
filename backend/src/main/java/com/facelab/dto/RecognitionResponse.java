package com.facelab.dto;

public record RecognitionResponse(
        String status,
        boolean recognized,
        Integer label,
        String name,
        Double distance,
        BoundingBox box,
        int frameWidth,
        int frameHeight
) {
    public record BoundingBox(int x, int y, int width, int height) {
    }
}
