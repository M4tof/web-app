package com.example.app.repository;

import com.example.app.entity.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, Long> {
    Optional<UserSession> findBySessionTokenHash(String sessionTokenHash);

    List<UserSession> findAllByUserIdOrderByLastAccessedAtDesc(Long userId);

    // Purges old abandoned sessions from the same browser/device
    @Modifying
    @Transactional
    void deleteByUserIdAndIpAddressAndUserAgent(Long userId, String ipAddress, String userAgent);

    @Modifying
    @Transactional
    void deleteByUserId(Long userId);
}