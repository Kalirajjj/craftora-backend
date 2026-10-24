package com.craftora.user;

import com.craftora.user.model.AdminUser;
import com.craftora.user.model.CustomerAccount;
import com.craftora.user.repository.AdminUserRepository;
import com.craftora.user.repository.CustomerAccountRepository;
import com.craftora.user.repository.CustomerAddressRepository;
import com.craftora.user.service.CustomerAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class UserServiceApplicationTests {

    @Autowired
    private CustomerAccountRepository customerAccountRepository;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private CustomerAddressRepository customerAddressRepository;

    @Autowired
    private CustomerAccountService customerAccountService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void contextLoads() {
        assertNotNull(customerAccountRepository, "CustomerAccountRepository should be injected.");
        assertNotNull(adminUserRepository, "AdminUserRepository should be injected.");
        assertNotNull(customerAddressRepository, "CustomerAddressRepository should be injected.");
        assertNotNull(customerAccountService, "CustomerAccountService should be injected.");
        assertNotNull(passwordEncoder, "PasswordEncoder should be injected.");
    }

    @Test
    void testPasswordEncoding() {
        String rawPassword = "ComplexPassword123!";
        String encoded = passwordEncoder.encode(rawPassword);
        assertNotNull(encoded);
        assertTrue(passwordEncoder.matches(rawPassword, encoded));
        assertFalse(passwordEncoder.matches("WrongPassword", encoded));
    }

    @Test
    void testAdminUserQuerying() {
        List<AdminUser> admins = adminUserRepository.findAll();
        assertNotNull(admins, "Admins list should not be null.");
        assertTrue(admins.size() >= 0, "Admin repository should query without error.");
    }

    @Test
    void testCustomerAccountQuerying() {
        List<CustomerAccount> accounts = customerAccountRepository.findAll();
        assertNotNull(accounts, "Customer accounts list should not be null.");
        assertTrue(accounts.size() >= 0, "Customer accounts should query without error.");
    }
}
