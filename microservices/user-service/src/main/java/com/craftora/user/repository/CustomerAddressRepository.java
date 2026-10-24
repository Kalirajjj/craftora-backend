package com.craftora.user.repository;

import com.craftora.user.model.CustomerAddress;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerAddressRepository extends JpaRepository<CustomerAddress, Long> {
    List<CustomerAddress> findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(Long customerId);
    Optional<CustomerAddress> findByIdAndCustomer_Id(Long id, Long customerId);
}
