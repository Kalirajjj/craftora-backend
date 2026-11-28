package com.craftora.user.repository;

import com.craftora.user.model.AdminUser;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AdminUserRepository extends JpaRepository<AdminUser, Long> {
    Optional<AdminUser> findByUsername(String username);
    boolean existsByUsername(String username);
    boolean existsByEmailIgnoreCase(String email);
    Optional<AdminUser> findByEmailIgnoreCase(String email);
    /** Enabled admins that have an email address (new-order notifications filter on the flag too). */
    List<AdminUser> findAllByEnabledTrueAndEmailIsNotNull();
}
