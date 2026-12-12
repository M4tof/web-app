package com.example.app.repository;

import com.example.app.entity.UserRecoveryCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;

public interface UserRecoveryCodeRepository extends JpaRepository<UserRecoveryCode, Long> {
    List<UserRecoveryCode> findAllByUserIdAndUsedAtIsNull(Long userId);
    Optional<UserRecoveryCode> findByUserIdAndCodeHashAndUsedAtIsNull(Long userId, String codeHash);
    long countByUserIdAndUsedAtIsNull(Long userId);

    @Transactional
    void deleteByUserId(Long userId);
}