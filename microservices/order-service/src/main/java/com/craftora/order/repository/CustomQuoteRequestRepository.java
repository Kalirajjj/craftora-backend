package com.craftora.order.repository;

import com.craftora.order.model.CustomQuoteRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomQuoteRequestRepository extends JpaRepository<CustomQuoteRequest, Long> {
    List<CustomQuoteRequest> findAllByDeletedFalseOrderByCreatedAtDesc();
    List<CustomQuoteRequest> findAllByDeletedTrueOrderByDeletedAtDesc();
    Optional<CustomQuoteRequest> findByReferenceCodeIgnoreCaseAndEmailIgnoreCaseAndDeletedFalse(String referenceCode, String email);
    List<CustomQuoteRequest> findAllByCustomerAccountIdAndDeletedFalseOrderByCreatedAtDesc(Long customerAccountId);
    List<CustomQuoteRequest> findAllByEmailIgnoreCaseAndCustomerAccountIdIsNull(String email);
}
