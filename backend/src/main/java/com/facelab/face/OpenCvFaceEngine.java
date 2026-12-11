package com.facelab.face;

import com.facelab.config.FaceProperties;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.Loader;
import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.global.opencv_imgcodecs;
import org.bytedeco.opencv.global.opencv_imgproc;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.RectVector;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_face.LBPHFaceRecognizer;
import org.bytedeco.opencv.opencv_objdetect.CascadeClassifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

@Component
public class OpenCvFaceEngine {

    private static final int FACE_WIDTH = 160;
    private static final int FACE_HEIGHT = 160;
    private static final int LBPH_RADIUS = 1;
    private static final int LBPH_NEIGHBORS = 8;
    private static final int LBPH_GRID_X = 8;
    private static final int LBPH_GRID_Y = 8;

    private final FaceProperties properties;
    private CascadeClassifier detector;
    private LBPHFaceRecognizer recognizer;

    public OpenCvFaceEngine(FaceProperties properties) {
        this.properties = properties;
    }

    public synchronized FaceCapture capture(byte[] encodedFrame) {
        ensureDetector();
        Mat gray = decodeGray(encodedFrame);
        if (gray == null) {
            return null;
        }

        RectVector faces = new RectVector();
        try {
            detector.detectMultiScale(gray, faces);
            if (faces.size() == 0) {
                return null;
            }

            Rect best = largest(faces);
            Mat cropped = new Mat(gray, best);
            Mat normalized = new Mat();
            try {
                opencv_imgproc.resize(cropped, normalized, new Size(FACE_WIDTH, FACE_HEIGHT));
                return new FaceCapture(
                        encodeJpeg(normalized),
                        best.x(),
                        best.y(),
                        best.width(),
                        best.height(),
                        gray.cols(),
                        gray.rows());
            } finally {
                cropped.close();
                normalized.close();
            }
        } finally {
            gray.close();
            faces.close();
        }
    }

    public synchronized byte[] normalize(byte[] encodedFrame) {
        FaceCapture capture = capture(encodedFrame);
        return capture == null ? null : capture.normalizedImage();
    }

    public synchronized FacePrediction predict(byte[] normalizedFace) {
        if (!ensureModelLoaded()) {
            return null;
        }

        Mat face = decodeGray(normalizedFace);
        if (face == null) {
            return null;
        }
        Mat resized = new Mat();
        IntPointer label = new IntPointer(1);
        DoublePointer distance = new DoublePointer(1);
        try {
            opencv_imgproc.resize(face, resized, new Size(FACE_WIDTH, FACE_HEIGHT));
            recognizer.predict(resized, label, distance);
            return new FacePrediction(label.get(0), distance.get(0));
        } finally {
            face.close();
            resized.close();
            label.close();
            distance.close();
        }
    }

    public synchronized void train(List<LabeledFace> samples) {
        ensureDetector();
        if (samples.size() < 2) {
            throw new IllegalArgumentException("Capture at least two face samples before training.");
        }

        MatVector images = new MatVector(samples.size());
        Mat labels = new Mat(samples.size(), 1, opencv_core.CV_32SC1);
        LBPHFaceRecognizer trained = null;
        try {
            for (int i = 0; i < samples.size(); i++) {
                LabeledFace sample = samples.get(i);
                Mat face = decodeGray(sample.imageData());
                if (face == null || face.empty()) {
                    if (face != null) {
                        face.close();
                    }
                    throw new IllegalArgumentException("A saved face sample could not be decoded.");
                }

                Mat resized = new Mat();
                opencv_imgproc.resize(face, resized, new Size(FACE_WIDTH, FACE_HEIGHT));
                face.close();
                images.put(i, resized);
                labels.ptr(i, 0).putInt(sample.label());
            }

            trained = LBPHFaceRecognizer.create(
                    LBPH_RADIUS,
                    LBPH_NEIGHBORS,
                    LBPH_GRID_X,
                    LBPH_GRID_Y,
                    Double.MAX_VALUE);
            trained.train(images, labels);

            Path model = Path.of(properties.getModelPath());
            Path parent = model.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            trained.write(model.toAbsolutePath().toString());

            if (recognizer != null) {
                recognizer.close();
            }
            recognizer = trained;
            trained = null;
        } catch (IOException ex) {
            throw new IllegalStateException("Could not save the face-recognition model.", ex);
        } finally {
            if (trained != null) {
                trained.close();
            }
            labels.close();
            for (long i = 0; i < images.size(); i++) {
                Mat image = images.get(i);
                if (image != null) {
                    image.close();
                }
            }
            images.close();
        }
    }

    public synchronized boolean modelReady() {
        ensureDetector();
        return ensureModelLoaded();
    }

    public synchronized void invalidateModel() {
        if (recognizer != null) {
            recognizer.close();
            recognizer = null;
        }
        try {
            Files.deleteIfExists(Path.of(properties.getModelPath()));
        } catch (IOException ex) {
            throw new IllegalStateException("Could not remove the outdated face-recognition model.", ex);
        }
    }

    public double confidenceThreshold() {
        return properties.getConfidenceThreshold();
    }

    private boolean ensureModelLoaded() {
        if (recognizer != null) {
            return true;
        }
        Path model = Path.of(properties.getModelPath());
        if (!Files.isRegularFile(model) || fileSize(model) == 0) {
            return false;
        }
        LBPHFaceRecognizer loaded = LBPHFaceRecognizer.create(
                LBPH_RADIUS,
                LBPH_NEIGHBORS,
                LBPH_GRID_X,
                LBPH_GRID_Y,
                Double.MAX_VALUE);
        try {
            loaded.read(model.toAbsolutePath().toString());
            recognizer = loaded;
            return true;
        } catch (RuntimeException ex) {
            loaded.close();
            throw new IllegalStateException("Could not load the saved face-recognition model.", ex);
        }
    }

    private long fileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not inspect the face-recognition model.", ex);
        }
    }

    private void ensureDetector() {
        if (detector != null) {
            return;
        }
        Loader.load(opencv_core.class);
        try {
            Path cascade = Files.createTempFile("face-lab-cascade-", ".xml");
            cascade.toFile().deleteOnExit();
            ClassPathResource resource = new ClassPathResource("models/haarcascade_frontalface_default.xml");
            try (InputStream input = resource.getInputStream()) {
                Files.copy(input, cascade, StandardCopyOption.REPLACE_EXISTING);
            }
            detector = new CascadeClassifier(cascade.toAbsolutePath().toString());
            if (detector.empty()) {
                throw new IllegalStateException("The Haar Cascade face detector could not be loaded.");
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Could not load the Haar Cascade face detector.", ex);
        }
    }

    private Mat decodeGray(byte[] encoded) {
        if (encoded == null || encoded.length == 0) {
            return null;
        }
        BytePointer source = new BytePointer(encoded);
        Mat buffer = new Mat(1, encoded.length, opencv_core.CV_8U, source);
        try {
            Mat decoded = opencv_imgcodecs.imdecode(buffer, opencv_imgcodecs.IMREAD_COLOR);
            if (decoded == null || decoded.empty()) {
                if (decoded != null) {
                    decoded.close();
                }
                return null;
            }
            if (decoded.channels() == 1) {
                return decoded;
            }
            Mat gray = new Mat();
            opencv_imgproc.cvtColor(decoded, gray, opencv_imgproc.COLOR_BGR2GRAY);
            decoded.close();
            return gray;
        } finally {
            buffer.close();
            source.close();
        }
    }

    private byte[] encodeJpeg(Mat image) {
        BytePointer buffer = new BytePointer();
        try {
            opencv_imgcodecs.imencode(".jpg", image, buffer);
            byte[] encoded = new byte[(int) buffer.limit()];
            buffer.get(encoded);
            return encoded;
        } finally {
            buffer.close();
        }
    }

    private Rect largest(RectVector faces) {
        Rect best = faces.get(0);
        long bestArea = (long) best.width() * best.height();
        for (long i = 1; i < faces.size(); i++) {
            Rect candidate = faces.get(i);
            long area = (long) candidate.width() * candidate.height();
            if (area > bestArea) {
                best = candidate;
                bestArea = area;
            }
        }
        return best;
    }
}
