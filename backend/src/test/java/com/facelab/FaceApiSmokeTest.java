package com.facelab;

import com.facelab.domain.FaceSample;
import com.facelab.domain.Person;
import com.facelab.face.OpenCvFaceEngine;
import com.facelab.face.FacePrediction;
import com.facelab.dto.BatchEnrollmentResponse;
import com.facelab.dto.RecognitionResponse;
import com.facelab.dto.FaceSampleResponse;
import com.facelab.dto.TrainingResponse;
import com.facelab.repository.FaceSampleRepository;
import com.facelab.repository.PersonRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class FaceApiSmokeTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PersonRepository people;

    @Autowired
    private FaceSampleRepository samples;

    @SpyBean
    private OpenCvFaceEngine engine;

    @BeforeEach
    void clearDataset() {
        engine.invalidateModel();
        samples.deleteAll();
        people.deleteAll();
    }

    @AfterEach
    void removeTestModel() {
        engine.invalidateModel();
    }

    @Test
    void peopleEndpointUsesTheDatabase() {
        var response = rest.getForEntity("/api/people", Object[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().isEmpty();
    }

    @Test
    void modelStatusLoadsTheFaceDetector() {
        var response = rest.getForEntity("/api/model/status", ModelStatus.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().ready()).isFalse();
    }

    @Test
    void recognitionReportsWhenTheFrameContainsNoFace() throws Exception {
        String imageData = blankImageData();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        var response = rest.postForEntity(
                "/api/faces/recognize",
                new HttpEntity<>(Map.of("imageData", imageData), headers),
                RecognitionResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("NO_FACE");
        assertThat(response.getBody().recognized()).isFalse();
    }

    @Test
    void batchEnrollmentRejectsFramesWithoutEnoughDetectedFaces() throws Exception {
        String blankFrame = blankImageData();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        var response = rest.postForEntity(
                "/api/faces/enroll/batch",
                new HttpEntity<>(Map.of(
                        "name", "Test Person",
                        "images", Collections.nCopies(25, blankFrame)), headers),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(people.count()).isZero();
        assertThat(samples.count()).isZero();
    }

    @Test
    void batchEnrollmentStoresAndListsTwentyFiveDetectedCrops() throws Exception {
        BufferedImage blank = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(blank, "jpg", output);
        byte[] normalizedFace = output.toByteArray();
        doReturn(normalizedFace).when(engine).normalize(any(byte[].class));

        var response = rest.postForEntity(
                "/api/faces/enroll/batch",
                Map.of(
                        "name", "Batch Person",
                        "images", Collections.nCopies(25, blankImageData())),
                BatchEnrollmentResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().savedSampleCount()).isEqualTo(25);
        assertThat(response.getBody().skippedFrameCount()).isZero();

        var gallery = rest.getForEntity(
                "/api/people/{id}/samples",
                FaceSampleResponse[].class,
                response.getBody().person().id());
        assertThat(gallery.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(gallery.getBody()).hasSize(25);
    }

    @Test
    void sampleGalleryReturnsStoredImagesAsDataUrls() throws Exception {
        Person person = people.saveAndFlush(new Person("Gallery Person"));
        BufferedImage blank = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(blank, "jpg", output);
        byte[] image = output.toByteArray();
        samples.saveAndFlush(new FaceSample(person, image));

        var response = rest.getForEntity(
                "/api/people/{id}/samples",
                FaceSampleResponse[].class,
                person.getId());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        assertThat(response.getBody()[0].imageData()).startsWith("data:image/jpeg;base64,");
    }

    @Test
    void trainingAndPredictionSupportFivePeopleWithTwentySamplesEach() throws Exception {
        List<Person> enrolledPeople = new ArrayList<>();
        for (int personNumber = 1; personNumber <= 5; personNumber++) {
            Person person = people.saveAndFlush(new Person("Training Person " + personNumber));
            enrolledPeople.add(person);
            for (int sampleNumber = 0; sampleNumber < 20; sampleNumber++) {
                samples.save(new FaceSample(person, syntheticFace(personNumber, sampleNumber)));
            }
        }
        samples.flush();

        var response = rest.postForEntity("/api/model/train", null, TrainingResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().peopleCount()).isEqualTo(5);
        assertThat(response.getBody().sampleCount()).isEqualTo(100);
        assertThat(samples.count()).isEqualTo(100);

        for (int index = 0; index < enrolledPeople.size(); index++) {
            FacePrediction prediction = engine.predict(syntheticFace(index + 1, 21));
            assertThat(prediction).isNotNull();
            assertThat(prediction.label()).isEqualTo(enrolledPeople.get(index).getId());
            assertThat(samples.countByPersonId(enrolledPeople.get(index).getId())).isEqualTo(20);

            var gallery = rest.getForEntity(
                    "/api/people/{id}/samples",
                    FaceSampleResponse[].class,
                    enrolledPeople.get(index).getId());
            assertThat(gallery.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(gallery.getBody()).hasSize(20);
        }
    }

    private String blankImageData() throws Exception {
        BufferedImage blank = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(blank, "png", output);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
    }

    private byte[] syntheticFace(int personNumber, int sampleNumber) throws Exception {
        BufferedImage image = new BufferedImage(160, 160, BufferedImage.TYPE_BYTE_GRAY);
        Random sampleVariation = new Random(personNumber * 1000L + sampleNumber);
        int lightVariation = sampleVariation.nextInt(9) - 4;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int dx = x - 80;
                int dy = y - 80;
                boolean insideFace = (dx * dx) / 3000.0 + (dy * dy) / 4300.0 <= 1;
                int value = insideFace
                        ? 112 + personNumber * 4 + stableTexture(personNumber, x, y)
                        : 28;
                value += lightVariation + sampleVariation.nextInt(7) - 3;

                int eyeOffset = personNumber - 3;
                if (insideFace && y >= 57 && y <= 68
                        && (Math.abs(x - (57 + eyeOffset)) <= 6 || Math.abs(x - (103 - eyeOffset)) <= 6)) {
                    value = 24 + sampleVariation.nextInt(5);
                } else if (insideFace && y >= 70 && y <= 98 && Math.abs(x - 80) <= 3 + personNumber / 2) {
                    value -= 24;
                } else if (insideFace && y >= 108 + personNumber && y <= 113 + personNumber
                        && Math.abs(x - 80) <= 18 + personNumber * 2) {
                    value = 36;
                }

                image.getRaster().setSample(x, y, 0, Math.max(0, Math.min(255, value)));
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

    private int stableTexture(int personNumber, int x, int y) {
        int cellX = x / 5;
        int cellY = y / 5;
        int hash = personNumber * 0x45d9f3b + cellX * 0x27d4eb2d + cellY * 0x165667b1;
        hash ^= hash >>> 16;
        hash *= 0x45d9f3b;
        hash ^= hash >>> 16;
        return (hash & 0x0f) - 7;
    }

    private record ModelStatus(boolean ready) {
    }
}
