package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.payment.application.PaymentCallback;
import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives the mock gateway's callback. It is public, because a gateway has no access token: the
 * signature proves who sent the request.
 *
 * <p>This is the wallet's side of the mock gateway, so it has the same profiles. The rest of the work
 * is in {@link PaymentCallbackService}, which real gateways can share.
 */
@RestController
@Profile({"local", "demo"})
class MockCallbackController {

    private static final Logger log = LoggerFactory.getLogger(MockCallbackController.class);

    record CallbackAck(boolean received) {}

    private final MockGatewaySigner signer;
    private final PaymentCallbackService callbackService;
    private final JsonMapper jsonMapper;

    MockCallbackController(MockGatewaySigner signer, PaymentCallbackService callbackService, JsonMapper jsonMapper) {
        this.signer = signer;
        this.callbackService = callbackService;
        this.jsonMapper = jsonMapper;
    }

    @PostMapping(MockCallbackSender.CALLBACK_PATH)
    CallbackAck receive(@Valid @RequestBody MockCallbackRequest request) {
        // Check the signature before anything else, so a forged request cannot even find out whether an
        // order exists.
        if (!signer.isValid(
                request.signature(), request.orderId(), request.providerRef(), request.amount(), request.status())) {
            // Log only the order id: it is a parsed UUID. providerRef is untrusted text, which could
            // contain line breaks and fake other log lines.
            log.warn("Rejected a payment callback with an invalid signature for order {}", request.orderId());
            throw new BusinessException(ErrorCode.INVALID_SIGNATURE);
        }

        callbackService.handle(new PaymentCallback(
                request.orderId(),
                request.providerRef(),
                request.amount(),
                request.status(),
                jsonMapper.writeValueAsString(request)));
        return new CallbackAck(true);
    }
}
