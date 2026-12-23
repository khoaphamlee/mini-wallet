package com.khoaphamlee.wallet.payment.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;

import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Signature and callback of the mock gateway, without Spring and without a real network call. */
class MockGatewayTests {

    private static final String SECRET = "test-secret-test-secret-test-secret";
    private static final UUID ORDER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private final MockGatewaySigner signer =
            new MockGatewaySigner(new MockGatewayProperties("http://wallet.test", null, SECRET));

    /**
     * The expected value comes from another tool, not from our code:
     * {@code printf '%s' '<orderId>|MOCK-1|50000|SUCCESS' | openssl dgst -sha256 -hmac '<secret>'}.
     */
    @Test
    void signatureMatchesOpenssl() {
        assertThat(signer.sign(ORDER_ID, "MOCK-1", 50_000, PaymentResult.SUCCESS))
                .isEqualTo("ec290cc62d4d5e57ee91dc962ddd4133fb6fc9bdb2472adba0a67a71d7e03056");
    }

    @Test
    void changingAnyFieldChangesTheSignature() {
        String original = signer.sign(ORDER_ID, "MOCK-1", 50_000, PaymentResult.SUCCESS);

        assertThat(signer.sign(UUID.randomUUID(), "MOCK-1", 50_000, PaymentResult.SUCCESS))
                .isNotEqualTo(original);
        assertThat(signer.sign(ORDER_ID, "MOCK-2", 50_000, PaymentResult.SUCCESS))
                .isNotEqualTo(original);
        assertThat(signer.sign(ORDER_ID, "MOCK-1", 50_001, PaymentResult.SUCCESS))
                .isNotEqualTo(original);
        assertThat(signer.sign(ORDER_ID, "MOCK-1", 50_000, PaymentResult.FAILED))
                .isNotEqualTo(original);
    }

    /** Also checks that an error answer is returned, not thrown. */
    @Test
    void sendsASignedCallbackAndReturnsTheAnswer() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://wallet.test");
        MockRestServiceServer wallet = MockRestServiceServer.bindTo(builder).build();
        String providerRef = "MOCK-" + ORDER_ID;
        wallet.expect(requestTo("http://wallet.test/api/v1/payments/mock-gateway/callback"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.orderId").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.providerRef").value(providerRef))
                .andExpect(jsonPath("$.amount").value(50_000))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(
                        jsonPath("$.signature").value(signer.sign(ORDER_ID, providerRef, 50_000, PaymentResult.FAILED)))
                .andRespond(withBadRequest());

        int status = new MockCallbackSender(builder.build(), signer)
                .send(ORDER_ID, 50_000, PaymentResult.FAILED)
                .value();

        assertThat(status).isEqualTo(400);
        wallet.verify();
    }

    @Test
    void weakSecretIsRejectedAndSecretIsNeverPrinted() {
        assertThatThrownBy(() -> new MockGatewayProperties("http://wallet.test", null, "short"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(new MockGatewayProperties("http://wallet.test", null, SECRET).toString())
                .doesNotContain(SECRET);
    }
}
