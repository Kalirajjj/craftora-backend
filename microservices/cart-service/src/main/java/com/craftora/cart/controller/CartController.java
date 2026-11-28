package com.craftora.cart.controller;

import com.craftora.cart.model.CartCustomizationValue;
import com.craftora.cart.model.CustomerCartItem;
import java.util.ArrayList;
import com.craftora.cart.repository.CustomerCartItemRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/customer/cart")
public class CartController {
    private static final Logger log = LoggerFactory.getLogger(CartController.class);

    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final CustomerCartItemRepository cartRepository;
    private final RestClient restClient;
    private final String productServiceUrl;

    public static ClientHttpRequestFactory createClientHttpRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    public static RestClient createRestClient(String productServiceUrl) {
        return RestClient.builder()
                .baseUrl(productServiceUrl.replaceAll("/$", ""))
                .requestFactory(createClientHttpRequestFactory())
                .requestInterceptor(com.craftora.cart.config.InternalAuthFilter.outgoingInterceptor())
                .build();
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CartController(CustomerCartItemRepository cartRepository,
            @Value("${services.product.url:http://localhost:8082}") String productServiceUrl) {
        this(cartRepository, productServiceUrl, createRestClient(productServiceUrl));
    }

    public CartController(CustomerCartItemRepository cartRepository,
            String productServiceUrl,
            RestClient restClient) {
        this.cartRepository = cartRepository;
        this.productServiceUrl = productServiceUrl.replaceAll("/$", "");
        this.restClient = restClient;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<CartLineResponse> getCart(
            @RequestHeader(value = "X-User-Id", required = false) Long customerId) {
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User authentication required.");
        }

        List<CustomerCartItem> items = cartRepository.findAllByCustomerId(customerId);
        return items.stream()
                .map(item -> new CartLineResponse(fetchProduct(item.getProductId()), item.getQuantity(), item.getSelectedColor(), toEntries(item.getCustomization())))
                .toList();
    }

    @PutMapping
    @Transactional
    public List<CartLineResponse> saveCart(
            @RequestHeader(value = "X-User-Id", required = false) Long customerId,
            @RequestBody List<CartLineRequest> updates) {
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User authentication required.");
        }
        if (updates.size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cart has too many items.");
        }

        cartRepository.deleteAllByCustomerId(customerId);
        cartRepository.flush();

        Map<String, CartLineRequest> uniqueLines = new LinkedHashMap<>();
        for (CartLineRequest line : updates) {
            if (line.productId() == null || line.productId() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product ID must be a positive integer.");
            }
            if (line.quantity() < 1 || line.quantity() > 99) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cart quantity must be between 1 and 99.");
            }
            String color = line.selectedColor() == null || line.selectedColor().isBlank() ? "Default" : line.selectedColor().trim();
            if (color.length() > 80) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected color is too long.");
            }
            List<CustomizationEntry> customization = cleanCustomization(line.customization());
            String key = line.productId() + "::" + color.toLowerCase() + "::" + CustomerCartItem.keyFor(toValues(customization));
            if (uniqueLines.containsKey(key)) {
                CartLineRequest existing = uniqueLines.get(key);
                uniqueLines.put(key, new CartLineRequest(line.productId(), Math.min(99, existing.quantity() + line.quantity()), color, customization));
            } else {
                uniqueLines.put(key, new CartLineRequest(line.productId(), line.quantity(), color, customization));
            }
        }

        for (CartLineRequest line : uniqueLines.values()) {
            cartRepository.save(new CustomerCartItem(customerId, line.productId(), line.quantity(), line.selectedColor(),
                    toValues(line.customization())));
        }
        cartRepository.flush();

        return cartRepository.findAllByCustomerId(customerId).stream()
                .map(item -> new CartLineResponse(fetchProduct(item.getProductId()), item.getQuantity(), item.getSelectedColor(), toEntries(item.getCustomization())))
                .toList();
    }

    @DeleteMapping
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearCart(
            @RequestHeader(value = "X-User-Id", required = false) Long customerId) {
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User authentication required.");
        }
        cartRepository.deleteAllByCustomerId(customerId);
    }

    private CartProductResponse fetchProduct(Long productId) {
        try {
            return restClient.get()
                    .uri("/api/products/{id}", productId)
                    .retrieve()
                    .body(CartProductResponse.class);
        } catch (Exception ex) {
            log.warn("Could not fetch product details for product ID {}: {}", productId, ex.getMessage());
            return new CartProductResponse(productId, "Product #" + productId, "General", BigDecimal.ZERO,
                    "", "", "", List.of(), List.of(), BigDecimal.ZERO, false, "", 0, true, "", "");
        }
    }

    /** Checks the personalisation sent with a cart line: at most 10 entries, sensible lengths. */
    private static List<CustomizationEntry> cleanCustomization(List<CustomizationEntry> raw) {
        List<CustomizationEntry> cleaned = new ArrayList<>();
        if (raw == null) return cleaned;
        if (raw.size() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many customization details on one cart item.");
        }
        for (CustomizationEntry entry : raw) {
            if (entry == null || entry.label() == null || entry.label().isBlank()) continue;
            String label = entry.label().trim();
            String value = entry.value() == null ? "" : entry.value().trim();
            if (value.isEmpty()) continue;
            if (label.length() > 60 || value.length() > 500) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Customization details are too long.");
            }
            Integer unit = entry.unit() != null && entry.unit() >= 1 && entry.unit() <= 99 ? entry.unit() : null;
            cleaned.add(new CustomizationEntry(label, value, unit));
        }
        return cleaned;
    }

    private static List<CartCustomizationValue> toValues(List<CustomizationEntry> entries) {
        if (entries == null) return List.of();
        return entries.stream().map(e -> new CartCustomizationValue(e.label(), e.value(), e.unit())).toList();
    }

    private static List<CustomizationEntry> toEntries(List<CartCustomizationValue> values) {
        if (values == null) return List.of();
        return values.stream().map(v -> new CustomizationEntry(v.getLabel(), v.getValue(), v.getUnit())).toList();
    }

    /** unit = which item of the line (1-based), or null when the value applies to every item. */
    public record CustomizationEntry(String label, String value, Integer unit) {}
    public record CartLineRequest(Long productId, int quantity, String selectedColor, List<CustomizationEntry> customization) {
        public CartLineRequest(Long productId, int quantity, String selectedColor) {
            this(productId, quantity, selectedColor, List.of());
        }
    }
    public record CartLineResponse(CartProductResponse product, int quantity, String selectedColor, List<CustomizationEntry> customization) {
        public CartLineResponse(CartProductResponse product, int quantity, String selectedColor) {
            this(product, quantity, selectedColor, List.of());
        }
    }
    public record CartProductImage(Long id, String url, int displayOrder) {}
    public record CartProductResponse(Long id, String name, String category, BigDecimal price, String description,
            String image, String imageUrl, List<CartProductImage> images, List<String> availableColors, BigDecimal rating,
            Boolean featured, String dimensions, Integer weightGrams, Boolean inStock, String slug, String badge) {}
}
