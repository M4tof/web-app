package com.example.app.repository;

import com.example.app.entity.User;
import com.example.app.entity.UserLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);

    // Used for account activation:
    Optional<User> findByEmailAndActivationTokenHash(String email, String activationTokenHash);

    Optional<User> findByEmailAndResetTokenHash(String email, String resetTokenHash);
}