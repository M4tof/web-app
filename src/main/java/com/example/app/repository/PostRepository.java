package com.example.app.repository;

import com.example.app.entity.Post;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PostRepository extends JpaRepository<Post, Long> {

    List<Post> findAllByIsPromotedFalseAndIsDeletedFalseOrderByCreatedAtDesc();

    List<Post> findAllByIsPromotedTrueAndIsDeletedFalseOrderByCreatedAtDesc();
}