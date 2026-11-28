package com.craftora.user.controller;

import com.craftora.user.controller.CustomerAuthController.CustomerResponse;
import com.craftora.user.model.CustomerAccount;
import com.craftora.user.model.CustomerAddress;
import com.craftora.user.repository.CustomerAccountRepository;
import com.craftora.user.repository.CustomerAddressRepository;
import com.craftora.user.service.CustomerDeletionService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/customer")
public class CustomerAccountController {
    private final CustomerAccountRepository accounts;
    private final CustomerAddressRepository addresses;
    private final CustomerDeletionService deletion;

    public CustomerAccountController(CustomerAccountRepository accounts, CustomerAddressRepository addresses,
                                     CustomerDeletionService deletion) {
        this.accounts = accounts;
        this.addresses = addresses;
        this.deletion = deletion;
    }

    /** Customer deletes their own account (refused while an order or custom print request is in progress). */
    @DeleteMapping("/account")
    public ResponseEntity<Void> deleteAccount(Authentication auth) {
        deletion.deleteAccount(customer(auth));
        return ResponseEntity.noContent().build();
    }

    /** Send the reason as {"message": "..."} so the account page can show it. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> onStatus(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode())
                .body(Map.of("message", ex.getReason() == null ? "Request failed." : ex.getReason()));
    }

    @GetMapping("/profile")
    public CustomerResponse profile(Authentication auth) {
        return response(customer(auth));
    }

    @PutMapping("/profile")
    @Transactional
    public CustomerResponse updateProfile(Authentication auth, @RequestBody ProfileUpdate update) {
        CustomerAccount account = customer(auth);
        if (update.fullName() == null || update.fullName().isBlank() || update.fullName().trim().length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter your name (up to 120 characters).");
        }
        if (update.phone() != null && update.phone().length() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone number is too long.");
        }
        account.setFullName(update.fullName().trim());
        account.setPhone(update.phone() == null ? null : update.phone().trim());
        return response(accounts.save(account));
    }

    @GetMapping("/addresses")
    public List<AddressResponse> getAddresses(Authentication auth) {
        return addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(customer(auth).getId()).stream()
                .map(this::addressResponse).toList();
    }

    @PostMapping("/addresses")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public AddressResponse addAddress(Authentication auth, @RequestBody AddressRequest input) {
        CustomerAccount account = customer(auth);
        if (addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(account.getId()).size() >= 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can save up to 10 addresses.");
        }
        validateAddress(input);
        List<CustomerAddress> current = addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(account.getId());
        boolean makeDefault = input.defaultAddress() || current.isEmpty();
        if (makeDefault) {
            current.forEach(address -> address.setDefaultAddress(false));
        }
        CustomerAddress saved = addresses.save(new CustomerAddress(account, input.label().trim(), input.recipientName().trim(),
                input.phone().trim(), input.addressLine1().trim(), clean(input.addressLine2()), input.city().trim(),
                input.state().trim(), input.pincode().trim(), makeDefault));
        return addressResponse(saved);
    }

    @DeleteMapping("/addresses/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAddress(Authentication auth, @PathVariable Long id) {
        Long customerId = customer(auth).getId();
        CustomerAddress address = addresses.findByIdAndCustomer_Id(id, customerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found."));
        boolean wasDefault = address.isDefaultAddress();
        addresses.delete(address);
        if (wasDefault) {
            addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(customerId).stream().findFirst()
                    .ifPresent(next -> {
                        next.setDefaultAddress(true);
                        addresses.save(next);
                    });
        }
    }

    @PutMapping("/addresses/{id}/default")
    @Transactional
    public List<AddressResponse> setDefaultAddress(Authentication auth, @PathVariable Long id) {
        Long customerId = customer(auth).getId();
        List<CustomerAddress> all = addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(customerId);
        boolean found = false;
        for (CustomerAddress address : all) {
            if (address.getId().equals(id)) {
                address.setDefaultAddress(true);
                found = true;
            } else {
                address.setDefaultAddress(false);
            }
        }
        if (!found) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found.");
        }
        addresses.saveAll(all);
        return addresses.findAllByCustomer_IdOrderByDefaultAddressDescIdDesc(customerId).stream()
                .map(this::addressResponse).toList();
    }

    private CustomerAccount customer(Authentication auth) {
        return (CustomerAccount) auth.getPrincipal();
    }

    private CustomerResponse response(CustomerAccount a) {
        return new CustomerResponse(a.getId(), a.getEmail(), a.getFullName(), a.getPhone(), a.isVerified());
    }

    private AddressResponse addressResponse(CustomerAddress a) {
        return new AddressResponse(a.getId(), a.getLabel(), a.getRecipientName(), a.getPhone(), a.getAddressLine1(),
                a.getAddressLine2(), a.getCity(), a.getState(), a.getPincode(), a.isDefaultAddress());
    }

    private void validateAddress(AddressRequest a) {
        if (a.label() == null || a.label().isBlank() || a.label().length() > 60
                || a.recipientName() == null || a.recipientName().isBlank() || a.recipientName().length() > 120
                || a.phone() == null || a.phone().isBlank() || a.phone().length() > 40
                || a.addressLine1() == null || a.addressLine1().isBlank() || a.addressLine1().length() > 180
                || (a.addressLine2() != null && a.addressLine2().length() > 180)
                || a.city() == null || a.city().isBlank() || a.city().length() > 80
                || a.state() == null || a.state().isBlank() || a.state().length() > 80
                || a.pincode() == null || !a.pincode().matches("[A-Za-z0-9 -]{3,12}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Complete the address fields with valid lengths.");
        }
    }

    private String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record ProfileUpdate(String fullName, String phone) {}
    public record AddressRequest(String label, String recipientName, String phone, String addressLine1, String addressLine2,
            String city, String state, String pincode, boolean defaultAddress) {}
    public record AddressResponse(Long id, String label, String recipientName, String phone, String addressLine1,
            String addressLine2, String city, String state, String pincode, boolean defaultAddress) {}
}
