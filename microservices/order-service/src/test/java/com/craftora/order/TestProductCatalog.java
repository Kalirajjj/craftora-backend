package com.craftora.order;

import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

/**
 * Stand-in for product-service in tests. Checkout now looks up every price from the product
 * service instead of trusting the browser, so tests that exercise checkout need a catalogue.
 * Every product id returns the same in-stock product at {@link #PRICE}.
 */
final class TestProductCatalog {
    static final BigDecimal PRICE = new BigDecimal("100.00");

    private TestProductCatalog() {}

    static RestClient client() {
        return RestClient.builder()
                .baseUrl("http://product-service.test")
                .requestFactory((uri, method) -> {
                    MockClientHttpRequest request = new MockClientHttpRequest(method, uri);
                    String id = uri.getPath().replaceAll(".*/", "");
                    String json = "{\"id\":" + id + ",\"name\":\"Test product " + id + "\",\"price\":" + PRICE + ",\"inStock\":true}";
                    MockClientHttpResponse response = new MockClientHttpResponse(json.getBytes(), HttpStatus.OK);
                    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    request.setResponse(response);
                    return request;
                })
                .build();
    }
}
