package com.khoaphamlee.wallet.payment.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import com.khoaphamlee.wallet.payment.application.PaymentGateway;
import com.khoaphamlee.wallet.payment.infra.PaymentOrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** The mock gateway gives away money, so it must never exist in plain {@code prod}. */
class MockGatewayProfileTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MockPackage.class)
            .withBean(PaymentOrderRepository.class, () -> mock(PaymentOrderRepository.class))
            .withBean(PaymentCallbackService.class, () -> mock(PaymentCallbackService.class))
            .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
            .withPropertyValues(
                    "app.payment.mock-gateway.base-url=https://wallet.test",
                    "app.payment.mock-gateway.secret=test-secret-test-secret-test-secret");

    @Test
    void doesNotExistInProd() {
        withProfiles("prod")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(PaymentGateway.class)
                        .doesNotHaveBean(MockGatewayController.class)
                        .doesNotHaveBean(MockCallbackController.class)
                        .doesNotHaveBean(MockCallbackSender.class)
                        .doesNotHaveBean(MockGatewaySigner.class)
                        .doesNotHaveBean(MockGatewayProperties.class));
    }

    @Test
    void existsWhenDemoIsAddedToProd() {
        withProfiles("prod", "demo")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(PaymentGateway.class)
                        .hasSingleBean(MockGatewayController.class)
                        .hasSingleBean(MockCallbackController.class));
    }

    private ApplicationContextRunner withProfiles(String... profiles) {
        return runner.withInitializer(context -> context.getEnvironment().setActiveProfiles(profiles));
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = MockPaymentGateway.class)
    @ConfigurationPropertiesScan(basePackageClasses = MockPaymentGateway.class)
    static class MockPackage {}
}
