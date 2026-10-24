package com.craftora.payment.repository;

import com.craftora.payment.model.PaymentTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, Long> {
    List<PaymentTransaction> findByOrderId(Long orderId);
    List<PaymentTransaction> findByCustomerAccountId(Long customerAccountId);
    Optional<PaymentTransaction> findByTransactionReference(String transactionReference);
    Optional<PaymentTransaction> findByPaymentOrderId(String paymentOrderId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT p FROM PaymentTransaction p WHERE p.paymentOrderId = :paymentOrderId")
    Optional<PaymentTransaction> findByPaymentOrderIdForUpdate(@org.springframework.data.repository.query.Param("paymentOrderId") String paymentOrderId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT p FROM PaymentTransaction p WHERE p.orderId = :orderId ORDER BY p.createdAt DESC")
    List<PaymentTransaction> findByOrderIdForUpdate(@org.springframework.data.repository.query.Param("orderId") Long orderId);

    Optional<PaymentTransaction> findFirstByOrderIdOrderByCreatedAtDesc(Long orderId);
}
