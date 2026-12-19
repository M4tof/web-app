package com.example.app.repository;

import com.example.app.entity.PostVote;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface PostVoteRepository extends JpaRepository<PostVote, Long> {
    Optional<PostVote> findByUserIdAndPostId(Long userId, Long postId);
}