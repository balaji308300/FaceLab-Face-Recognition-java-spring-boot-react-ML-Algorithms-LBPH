package com.facelab.repository;

import com.facelab.domain.FaceSample;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FaceSampleRepository extends JpaRepository<FaceSample, Long> {

    List<FaceSample> findAllByOrderByIdAsc();

    List<FaceSample> findAllByPersonIdOrderByIdAsc(Integer personId);

    long countByPersonId(Integer personId);

    void deleteByPersonId(Integer personId);
}
