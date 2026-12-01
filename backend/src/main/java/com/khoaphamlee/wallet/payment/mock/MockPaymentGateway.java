package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.payment.application.PaymentGateway;
import com.khoaphamlee.wallet.payment.domain.PaymentProvider;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Sends users to the mock payment page in this application.
 *
 * <p>It creates free money, so the whole {@code payment.mock} package only exists in the {@code local}
 * and {@code demo} profiles. Without one of them there is no {@link PaymentGateway} bean and the
 * application does not start, which is safer than offering top-ups that nobody can pay.
 */
@Component
@Profile({"local", "demo"})
class MockPaymentGateway implements PaymentGateway {

    private final MockGatewayProperties properties;

    MockPaymentGateway(MockGatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.MOCK;
    }

    @Override
    public String createPaymentUrl(UUID orderId, long amount, Instant expiresAt) {
        return properties.baseUrl() + MockGatewayController.PAY_PATH + "/" + orderId;
    }
}
