package com.example.app.repository;

import com.example.app.entity.UserPasswordHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface UserPasswordHistoryRepository extends JpaRepository<UserPasswordHistory, Long> {

    // Retrieve the most recent 2 historical password hashes for this user
    List<UserPasswordHistory> findTop2ByUserIdOrderByCreatedAtDesc(Long userId);

    // Used for pruning old records beyond the max history
    List<UserPasswordHistory> findAllByUserIdOrderByCreatedAtAsc(Long userId);
}