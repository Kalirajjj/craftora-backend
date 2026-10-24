package com.craftora.cart.repository;

import com.craftora.cart.model.CustomerCartItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface CustomerCartItemRepository extends JpaRepository<CustomerCartItem, Long> {
    List<CustomerCartItem> findAllByCustomerId(Long customerId);

    @Transactional
    void deleteAllByCustomerId(Long customerId);
}
