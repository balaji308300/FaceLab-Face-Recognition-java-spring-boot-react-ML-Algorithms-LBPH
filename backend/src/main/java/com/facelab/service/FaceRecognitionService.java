package com.facelab.service;

import com.facelab.config.FaceProperties;
import com.facelab.domain.FaceSample;
import com.facelab.domain.Person;
import com.facelab.dto.BatchEnrollRequest;
import com.facelab.dto.BatchEnrollmentResponse;
import com.facelab.dto.EnrollRequest;
import com.facelab.dto.FaceSampleResponse;
import com.facelab.dto.PersonResponse;
import com.facelab.dto.RecognitionResponse;
import com.facelab.dto.TrainingResponse;
import com.facelab.face.FaceCapture;
import com.facelab.face.FacePrediction;
import com.facelab.face.LabeledFace;
import com.facelab.face.OpenCvFaceEngine;
import com.facelab.repository.FaceSampleRepository;
import com.facelab.repository.PersonRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class FaceRecognitionService {

    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    private final PersonRepository people;
    private final FaceSampleRepository samples;
    private final OpenCvFaceEngine engine;
    private final FaceProperties properties;

    public FaceRecognitionService(PersonRepository people, FaceSampleRepository samples,
                                  OpenCvFaceEngine engine, FaceProperties properties) {
        this.people = people;
        this.samples = samples;
        this.engine = engine;
        this.properties = properties;
    }

    @Transactional
    public PersonResponse enroll(EnrollRequest request) {
        String name = request.name().trim();
        if (name.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name must be 100 characters or fewer.");
        }
        byte[] frame = decodeImage(request.imageData());
        byte[] normalizedFace = engine.normalize(frame);
        if (normalizedFace == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "No face was detected. Center your face and try again.");
        }

        Person person = people.findByNameIgnoreCase(name)
                .orElseGet(() -> people.save(new Person(name)));
        samples.save(new FaceSample(person, normalizedFace));
        engine.invalidateModel();
        return toResponse(person);
    }

    @Transactional
    public BatchEnrollmentResponse enrollBatch(BatchEnrollRequest request) {
        String name = request.name().trim();
        if (name.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name must be 100 characters or fewer.");
        }

        List<byte[]> normalizedFaces = request.images().stream()
                .map(this::decodeImage)
                .map(engine::normalize)
                .filter(face -> face != null)
                .toList();
        if (normalizedFaces.size() < 20) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Only " + normalizedFaces.size() + " faces were detected. Keep your face centered and retry; at least 20 samples are required.");
        }

        Person person = people.findByNameIgnoreCase(name)
                .orElseGet(() -> people.save(new Person(name)));
        List<FaceSample> newSamples = normalizedFaces.stream()
                .map(face -> new FaceSample(person, face))
                .toList();
        samples.saveAll(newSamples);
        engine.invalidateModel();

        return new BatchEnrollmentResponse(
                toResponse(person),
                normalizedFaces.size(),
                request.images().size() - normalizedFaces.size());
    }

    @Transactional(readOnly = true)
    public List<PersonResponse> people() {
        return people.findAllByOrderByNameAsc().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FaceSampleResponse> samplesForPerson(Integer personId) {
        if (!people.existsById(personId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Person was not found.");
        }
        return samples.findAllByPersonIdOrderByIdAsc(personId).stream()
                .map(sample -> new FaceSampleResponse(
                        sample.getId(),
                        "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(sample.getImageData()),
                        sample.getCreatedAt()))
                .toList();
    }

    @Transactional
    public TrainingResponse train() {
        List<FaceSample> allSamples = samples.findAllByOrderByIdAsc();
        Set<Integer> labels = allSamples.stream()
                .map(sample -> sample.getPerson().getId())
                .collect(Collectors.toSet());
        if (labels.size() < 2) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Enroll at least two different people before training the model.");
        }

        List<LabeledFace> trainingData = allSamples.stream()
                .map(sample -> new LabeledFace(sample.getPerson().getId(), sample.getImageData()))
                .toList();
        engine.train(trainingData);
        return new TrainingResponse(true, trainingData.size(), labels.size(), "Model trained successfully.");
    }

    public RecognitionResponse recognize(String imageData) {
        byte[] frame = decodeImage(imageData);
        FaceCapture capture = engine.capture(frame);
        if (capture == null) {
            return new RecognitionResponse("NO_FACE", false, null, "No face detected", null, null, 0, 0);
        }

        FacePrediction prediction = engine.predict(capture.normalizedImage());
        RecognitionResponse.BoundingBox box = new RecognitionResponse.BoundingBox(
                capture.x(), capture.y(), capture.width(), capture.height());
        if (prediction == null) {
            return new RecognitionResponse(
                    "MODEL_NOT_TRAINED", false, null, "Train the model", null, box,
                    capture.frameWidth(), capture.frameHeight());
        }

        boolean accepted = prediction.distance() <= properties.getConfidenceThreshold();
        String name = accepted
                ? people.findById(prediction.label()).map(Person::getName).orElse("Unknown")
                : "Unknown";
        boolean recognized = accepted && !"Unknown".equals(name);
        return new RecognitionResponse(
                recognized ? "RECOGNIZED" : "UNKNOWN",
                recognized,
                recognized ? prediction.label() : null,
                name,
                prediction.distance(),
                box,
                capture.frameWidth(),
                capture.frameHeight());
    }

    public boolean modelReady() {
        return engine.modelReady();
    }

    @Transactional
    public void deletePerson(Integer id) {
        Person person = people.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Person was not found."));
        samples.deleteByPersonId(person.getId());
        people.delete(person);
        engine.invalidateModel();
    }

    private PersonResponse toResponse(Person person) {
        return new PersonResponse(
                person.getId(),
                person.getName(),
                samples.countByPersonId(person.getId()));
    }

    private byte[] decodeImage(String imageData) {
        String encoded = imageData.trim();
        if (encoded.startsWith("data:")) {
            int comma = encoded.indexOf(',');
            if (comma < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image data.");
            }
            encoded = encoded.substring(comma + 1);
        }
        try {
            byte[] image = Base64.getDecoder().decode(encoded);
            if (image.length == 0 || image.length > MAX_IMAGE_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image must be between 1 byte and 5 MB.");
            }
            return image;
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image data must be valid Base64.", ex);
        }
    }
}
