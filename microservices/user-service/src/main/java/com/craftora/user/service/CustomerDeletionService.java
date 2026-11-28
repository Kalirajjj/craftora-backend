package com.craftora.user.service;

import com.craftora.user.config.InternalAuthFilter;
import com.craftora.user.model.CustomerAccount;
import com.craftora.user.repository.CustomerAccountRepository;
import com.craftora.user.repository.CustomerActionTokenRepository;
import com.craftora.user.repository.CustomerAddressRepository;
import com.craftora.user.repository.CustomerSessionRepository;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deletes a customer's account. Order-service is asked first: it refuses while an order or a custom
 * print request is still in progress, otherwise it hides the order history from the customer.
 */
@Service
public class CustomerDeletionService {
    private static final Logger log = LoggerFactory.getLogger(CustomerDeletionService.class);

    private final CustomerAccountRepository accounts;
    private final CustomerAddressRepository addresses;
    private final CustomerSessionRepository sessions;
    private final CustomerActionTokenRepository actionTokens;
    private final RestClient orderClient;

    public CustomerDeletionService(CustomerAccountRepository accounts, CustomerAddressRepository addresses,
                                   CustomerSessionRepository sessions, CustomerActionTokenRepository actionTokens,
                                   @Value("${services.order.url:http://localhost:8084}") String orderServiceUrl) {
        this.accounts = accounts;
        this.addresses = addresses;
        this.sessions = sessions;
        this.actionTokens = actionTokens;
        this.orderClient = RestClient.builder()
                .baseUrl(orderServiceUrl)
                .requestInterceptor(InternalAuthFilter.outgoingInterceptor())
                .build();
    }

    @Transactional
    public void deleteAccount(CustomerAccount account) {
        try {
            orderClient.post()
                    .uri("/api/internal/account-deletion")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("email", account.getEmail(), "accountId", account.getId()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Conflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You have an order or custom print request in progress. You can delete your account once it's completed.");
        } catch (RestClientException ex) {
            log.warn("Account deletion: order service check failed for customer {}: {}", account.getId(), ex.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "We couldn't check your orders right now, so your account wasn't deleted. Please try again in a few minutes.");
        }

        Long id = account.getId();
        addresses.deleteAll(addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(id));
        sessions.deleteByCustomerId(id);
        actionTokens.deleteByCustomer_Id(id);
        accounts.deleteById(id);
        log.info("Customer account {} deleted by the customer", id);
    }
}
