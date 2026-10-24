package com.craftora.order;

import com.craftora.order.model.ContactMessage;
import com.craftora.order.model.CustomQuoteRequest;
import com.craftora.order.model.Order;
import com.craftora.order.model.OrderItem;
import com.craftora.order.model.QuoteStatus;
import com.craftora.order.repository.ContactMessageRepository;
import com.craftora.order.repository.CustomQuoteRequestRepository;
import com.craftora.order.repository.OrderItemRepository;
import com.craftora.order.repository.OrderRepository;
import com.craftora.order.service.QuoteAttachmentStorageService;
import com.craftora.order.service.QuoteStatusEmailService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class OrderServiceApplicationTests {

    @Autowired
    private CustomQuoteRequestRepository quoteRepository;

    @Autowired
    private ContactMessageRepository contactMessageRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private QuoteAttachmentStorageService attachmentStorageService;

    @Autowired
    private QuoteStatusEmailService quoteStatusEmailService;

    @Test
    void contextLoads() {
        assertNotNull(quoteRepository, "Quote repository should be loaded.");
        assertNotNull(contactMessageRepository, "Contact message repository should be loaded.");
        assertNotNull(orderRepository, "Order repository should be loaded.");
        assertNotNull(orderItemRepository, "Order item repository should be loaded.");
        assertNotNull(attachmentStorageService, "Attachment storage service should be loaded.");
        assertNotNull(quoteStatusEmailService, "Quote status email service should be loaded.");
    }

    @Test
    void testContactMessageSaveAndQuery() {
        ContactMessage msg = new ContactMessage("Test User", "test@craftora.com", "1234567890", "Test message content");
        ContactMessage saved = contactMessageRepository.save(msg);
        assertNotNull(saved.getId());
        assertFalse(saved.isRead());

        List<ContactMessage> unread = contactMessageRepository.findByIsReadOrderByCreatedAtDesc(false);
        assertTrue(unread.stream().anyMatch(m -> m.getId().equals(saved.getId())));
    }

    @Test
    void testCustomQuoteRequestCreation() {
        CustomQuoteRequest quote = new CustomQuoteRequest();
        quote.setName("Alice");
        quote.setEmail("alice@craftora.com");
        quote.setPhone("9876543210");
        quote.setProductType("Figurine");
        quote.setDescription("Custom figurine printing");
        quote.setQuantity(2);

        CustomQuoteRequest saved = quoteRepository.save(quote);
        assertNotNull(saved.getId());
        assertNotNull(saved.getReferenceCode());
        assertEquals(QuoteStatus.PENDING, saved.getStatus());
        assertFalse(saved.isDeleted());
    }

    @Test
    void testOrderCreationWithItems() {
        Order order = new Order("Bob", "bob@craftora.com", "123 Craft Lane", new BigDecimal("1500.00"));
        order.addItem(new OrderItem(1L, 2, new BigDecimal("750.00")));

        Order saved = orderRepository.save(order);
        assertNotNull(saved.getId());
        assertEquals(1, saved.getItems().size());
        assertEquals(com.craftora.order.model.OrderStatus.PENDING, saved.getOrderStatus());
        assertEquals(com.craftora.order.model.OrderPaymentStatus.PENDING, saved.getPaymentStatus());
    }
}
