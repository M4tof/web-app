package com.example.app.repository;

import com.example.app.entity.Post;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PostRepository extends JpaRepository<Post, Long> {

    List<Post> findAllByIsPromotedFalseAndIsDeletedFalseOrderByCreatedAtDesc();

    List<Post> findAllByIsPromotedTrueAndIsDeletedFalseOrderByCreatedAtDesc();

    @org.springframework.data.jpa.repository.Query(
            "SELECT p FROM Post p JOIN p.tags t " +
                    "WHERE LOWER(t.name) = LOWER(:tagName) AND p.isDeleted = false " +
                    "ORDER BY p.createdAt DESC"
    )
    List<Post> findActivePostsByTag(@org.springframework.data.repository.query.Param("tagName") String tagName);
}