package com.craftora.cart;

import com.craftora.cart.controller.CartController;
import com.craftora.cart.model.CustomerCartItem;
import com.craftora.cart.repository.CustomerCartItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Field;
import java.net.SocketTimeoutException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
class CartTimeoutHardeningTests {

    @Autowired
    private CustomerCartItemRepository cartRepository;

    @BeforeEach
    void setUp() {
        cartRepository.deleteAll();
    }

    @Test
    void test1_restClientTimeoutConfiguration_connectAndReadTimeouts() throws Exception {
        ClientHttpRequestFactory factory = CartController.createClientHttpRequestFactory();
        assertInstanceOf(SimpleClientHttpRequestFactory.class, factory);

        Field connectField = SimpleClientHttpRequestFactory.class.getDeclaredField("connectTimeout");
        connectField.setAccessible(true);
        int connectTimeout = (int) connectField.get(factory);
        assertEquals(3000, connectTimeout, "CartController connect timeout must be 3 seconds (3000ms)");

        Field readField = SimpleClientHttpRequestFactory.class.getDeclaredField("readTimeout");
        readField.setAccessible(true);
        int readTimeout = (int) readField.get(factory);
        assertEquals(5000, readTimeout, "CartController read timeout must be 5 seconds (5000ms)");
    }

    @Test
    void test2_productServiceTimeout_gracefulFallback() {
        cartRepository.save(new CustomerCartItem(1001L, 42L, 2, "Blue"));

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8082");
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();

        mockServer.expect(requestTo("http://localhost:8082/api/products/42"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        CartController controller = new CartController(cartRepository, "http://localhost:8082", builder.build());

        List<CartController.CartLineResponse> response = controller.getCart(1001L);

        assertNotNull(response);
        assertEquals(1, response.size());
        assertEquals(42L, response.get(0).product().id());
        assertEquals("Product #42", response.get(0).product().name(), "Should fall back gracefully on downstream timeout");
        assertEquals(2, response.get(0).quantity());

        mockServer.verify();
    }
}
