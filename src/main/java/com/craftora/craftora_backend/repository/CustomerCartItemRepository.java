package com.craftora.craftora_backend.repository;

import com.craftora.craftora_backend.model.CustomerCartItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CustomerCartItemRepository extends JpaRepository<CustomerCartItem, Long> {
    List<CustomerCartItem> findAllByCustomerId(Long customerId);

    @Modifying
    @Transactional
    @Query("DELETE FROM CustomerCartItem c WHERE c.customer.id = :customerId")
    void deleteAllByCustomerId(@Param("customerId") Long customerId);

    @Modifying
    @Transactional
    @Query("DELETE FROM CustomerCartItem c WHERE c.product.id = :productId")
    void deleteAllByProductId(@Param("productId") Long productId);
}
