package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Sends the signed payment result to the wallet over HTTP, like a real gateway does. The browser never
 * sees the secret or the signature.
 */
class MockCallbackSender {

    static final String CALLBACK_PATH = "/api/v1/payments/mock-gateway/callback";

    /** {@code PaymentCallbackRequest} in {@code docs/openapi.yaml}. */
    record Callback(UUID orderId, String providerRef, long amount, PaymentResult status, String signature) {

        /** {@code RestClient} logs the body at DEBUG; keep the signature out, as in {@link MockCallbackRequest}. */
        @Override
        public String toString() {
            return "Callback[orderId=" + orderId + ", providerRef=" + providerRef + ", amount=" + amount + ", status="
                    + status + ", signature=***]";
        }
    }

    private final RestClient restClient;
    private final MockGatewaySigner signer;

    MockCallbackSender(RestClient restClient, MockGatewaySigner signer) {
        this.restClient = restClient;
        this.signer = signer;
    }

    /**
     * Returns the HTTP status of the wallet's answer, including 4xx and 5xx, so the page can show it.
     *
     * <p>{@code providerRef} depends only on the order, so clicking a button twice sends the same
     * payment twice, like a gateway that retries its callback.
     */
    HttpStatusCode send(UUID orderId, long amount, PaymentResult result) {
        String providerRef = "MOCK-" + orderId;
        Callback callback =
                new Callback(orderId, providerRef, amount, result, signer.sign(orderId, providerRef, amount, result));

        return restClient
                .post()
                .uri(CALLBACK_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(callback)
                .retrieve()
                // Do not throw on an error status: it is part of the result.
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toBodilessEntity()
                .getStatusCode();
    }
}
