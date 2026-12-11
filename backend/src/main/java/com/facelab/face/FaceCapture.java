package com.facelab.face;

public record FaceCapture(
        byte[] normalizedImage,
        int x,
        int y,
        int width,
        int height,
        int frameWidth,
        int frameHeight
) {
}
