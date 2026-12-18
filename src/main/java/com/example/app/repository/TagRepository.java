package com.example.app.repository;

import com.example.app.entity.Tag;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TagRepository extends JpaRepository<Tag, Long> {
    Optional<Tag> findByName(String name);

    // Fast prefix lookup for autocomplete (e.g. 'metal' -> 'metal_gear', 'metallurgy')
    List<Tag> findTop5ByNameStartingWithIgnoreCase(String prefix);
}