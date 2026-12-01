package com.khoaphamlee.wallet.payment.mock;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The mock payment page, opened without an access token like in a browser. MockMvc starts no HTTP
 * server, so the callback sender is mocked here and tested on its own in {@link MockGatewayTests}.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MockGatewayPageTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TopupService topupService;

    @MockitoBean
    private MockCallbackSender callbackSender;

    private MockMvc mockMvc;
    private PaymentOrder order;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        UUID userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        order = topupService.create(userId, UUID.randomUUID(), 50_000).order();
    }

    @Test
    void paymentUrlOpensAPageWithBothChoices() throws Exception {
        URI paymentUrl = URI.create(order.getPaymentUrl());
        assertThat(paymentUrl.getPath()).isEqualTo(pagePath(order.getId()));

        mockMvc.perform(get(paymentUrl.getPath()).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("50000 VND")))
                .andExpect(content().string(containsString("value=\"SUCCESS\"")))
                .andExpect(content().string(containsString("value=\"FAILED\"")));
    }

    @Test
    void choosingAResultSendsTheCallback() throws Exception {
        for (PaymentResult result : PaymentResult.values()) {
            given(callbackSender.send(order.getId(), 50_000, result)).willReturn(HttpStatus.OK);

            mockMvc.perform(post(pagePath(order.getId())).param("result", result.name()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("HTTP 200")));

            verify(callbackSender).send(order.getId(), 50_000, result);
        }
    }

    @Test
    void unknownResultIsRejected() throws Exception {
        mockMvc.perform(post(pagePath(order.getId())).param("result", "PAID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        verify(callbackSender, never()).send(any(), anyLong(), any());
    }

    @Test
    void unknownOrderIsNotFound() throws Exception {
        mockMvc.perform(get(pagePath(UUID.randomUUID())).accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(pagePath(UUID.randomUUID())).param("result", "SUCCESS"))
                .andExpect(status().isNotFound());

        verify(callbackSender, never()).send(any(), anyLong(), any());
    }

    private static String pagePath(UUID orderId) {
        return "/mock-gateway/pay/" + orderId;
    }
}
