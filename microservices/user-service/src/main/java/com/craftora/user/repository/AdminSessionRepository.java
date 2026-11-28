package com.craftora.user.repository;

import com.craftora.user.model.AdminSession;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface AdminSessionRepository extends JpaRepository<AdminSession, Long> {
    Optional<AdminSession> findByTokenHashAndExpiresAtAfter(String tokenHash, LocalDateTime now);

    @Transactional
    @Modifying
    @Query("DELETE FROM AdminSession s WHERE s.tokenHash = :tokenHash")
    int deleteByTokenHash(@Param("tokenHash") String tokenHash);

    @Transactional
    @Modifying
    @Query("DELETE FROM AdminSession s WHERE s.admin.id = :adminId")
    int deleteByAdminId(@Param("adminId") Long adminId);

    @Transactional
    @Modifying
    @Query("DELETE FROM AdminSession s WHERE s.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
