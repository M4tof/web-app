package com.example.app.repository;

import com.example.app.entity.Comment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface CommentRepository extends JpaRepository<Comment, Long> {
    List<Comment> findAllByPostIdAndIsDeletedFalseOrderByCreatedAtAsc(Long postId);
}