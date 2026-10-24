package com.craftora.order.repository;

import com.craftora.order.model.ContactMessage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ContactMessageRepository extends JpaRepository<ContactMessage, Long> {
    List<ContactMessage> findAllByOrderByCreatedAtDesc();
    List<ContactMessage> findByIsReadOrderByCreatedAtDesc(boolean isRead);
    long countByIsRead(boolean isRead);
}
