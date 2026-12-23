package com.khoaphamlee.wallet.payment.mock;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@Profile({"local", "demo"})
class MockGatewayConfig {

    /** With timeouts: without them, a callback that hangs would keep this request's thread forever. */
    @Bean
    MockCallbackSender mockCallbackSender(MockGatewayProperties properties, MockGatewaySigner signer) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(5));

        RestClient restClient = RestClient.builder()
                .baseUrl(properties.callbackBaseUrl())
                .requestFactory(requestFactory)
                .build();
        return new MockCallbackSender(restClient, signer);
    }
}
