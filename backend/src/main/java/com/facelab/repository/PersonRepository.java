package com.facelab.repository;

import com.facelab.domain.Person;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PersonRepository extends JpaRepository<Person, Integer> {

    Optional<Person> findByNameIgnoreCase(String name);

    List<Person> findAllByOrderByNameAsc();
}
