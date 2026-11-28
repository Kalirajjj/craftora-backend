package com.craftora.user.repository;

import com.craftora.user.model.CustomerActionToken;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerActionTokenRepository extends JpaRepository<CustomerActionToken, Long> {
    Optional<CustomerActionToken> findByTokenHashAndPurposeAndExpiresAtAfter(String tokenHash, String purpose, LocalDateTime now);
    void deleteByCustomerIdAndPurpose(Long customerId, String purpose);
    void deleteByTokenHash(String tokenHash);
    void deleteByCustomer_Id(Long customerId);
}
