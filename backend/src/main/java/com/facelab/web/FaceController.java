package com.facelab.web;

import com.facelab.dto.EnrollRequest;
import com.facelab.dto.BatchEnrollRequest;
import com.facelab.dto.BatchEnrollmentResponse;
import com.facelab.dto.FaceSampleResponse;
import com.facelab.dto.PersonResponse;
import com.facelab.dto.RecognitionResponse;
import com.facelab.dto.RecognizeRequest;
import com.facelab.dto.TrainingResponse;
import com.facelab.service.FaceRecognitionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class FaceController {

    private final FaceRecognitionService service;

    public FaceController(FaceRecognitionService service) {
        this.service = service;
    }

    @GetMapping("/people")
    public List<PersonResponse> people() {
        return service.people();
    }

    @GetMapping("/people/{id}/samples")
    public List<FaceSampleResponse> samples(@PathVariable Integer id) {
        return service.samplesForPerson(id);
    }

    @PostMapping("/faces/enroll")
    @ResponseStatus(HttpStatus.CREATED)
    public PersonResponse enroll(@Valid @RequestBody EnrollRequest request) {
        return service.enroll(request);
    }

    @PostMapping("/faces/enroll/batch")
    @ResponseStatus(HttpStatus.CREATED)
    public BatchEnrollmentResponse enrollBatch(@Valid @RequestBody BatchEnrollRequest request) {
        return service.enrollBatch(request);
    }

    @PostMapping("/faces/recognize")
    public RecognitionResponse recognize(@Valid @RequestBody RecognizeRequest request) {
        return service.recognize(request.imageData());
    }

    @PostMapping("/model/train")
    public TrainingResponse train() {
        return service.train();
    }

    @GetMapping("/model/status")
    public Map<String, Boolean> modelStatus() {
        return Map.of("ready", service.modelReady());
    }

    @DeleteMapping("/people/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePerson(@PathVariable Integer id) {
        service.deletePerson(id);
    }
}
