package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The payment page of the mock gateway. It plays the role of an external website, so it is public (a
 * browser opening the payment URL has no access token) and is not part of the API contract.
 *
 * <p>The buttons always work, even for an order that is already paid or expired. This makes it easy to
 * send duplicate and late callbacks by hand.
 *
 * <p>The HTML only contains ids, numbers and enum names, never text typed by a user, so there is
 * nothing to escape.
 */
@RestController
@RequestMapping(MockGatewayController.PAY_PATH)
@Profile({"local", "demo"})
class MockGatewayController {

    static final String PAY_PATH = "/mock-gateway/pay";

    private final PaymentOrderRepository orders;
    private final MockCallbackSender callbackSender;

    MockGatewayController(PaymentOrderRepository orders, MockCallbackSender callbackSender) {
        this.orders = orders;
        this.callbackSender = callbackSender;
    }

    @GetMapping(path = "/{orderId}", produces = MediaType.TEXT_HTML_VALUE)
    String showPage(@PathVariable UUID orderId) {
        PaymentOrder order = findOrder(orderId);
        return page("""
                <p>Order: <code>%s</code></p>
                <p>Amount: <strong>%d VND</strong></p>
                <p>Status: %s, expires at %s</p>
                <form method="post">
                  <button name="result" value="SUCCESS">Pay successfully</button>
                  <button name="result" value="FAILED">Fail the payment</button>
                </form>
                """.formatted(order.getId(), order.getAmount(), order.getStatus(), order.getExpiresAt()));
    }

    @PostMapping(path = "/{orderId}", produces = MediaType.TEXT_HTML_VALUE)
    String pay(@PathVariable UUID orderId, @RequestParam PaymentResult result) {
        PaymentOrder order = findOrder(orderId);
        HttpStatusCode answer = callbackSender.send(order.getId(), order.getAmount(), result);
        return page("""
                <p>Sent a <strong>%s</strong> callback for order <code>%s</code>.</p>
                <p>The wallet answered with HTTP %d.</p>
                <p><a href="%s/%s">Back</a></p>
                """.formatted(result, order.getId(), answer.value(), PAY_PATH, order.getId()));
    }

    private PaymentOrder findOrder(UUID orderId) {
        return orders.findById(orderId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String page(String content) {
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>Mock payment gateway</title>
                </head>
                <body>
                <h1>Mock payment gateway</h1>
                <p>For testing only. No real money is involved.</p>
                %s
                </body>
                </html>
                """.formatted(content);
    }
}
