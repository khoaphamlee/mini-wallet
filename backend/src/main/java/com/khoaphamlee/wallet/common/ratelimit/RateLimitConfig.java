package com.khoaphamlee.wallet.common.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** On by default. Most tests turn it off, because all their requests come from one IP address. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.rate-limit.enabled", matchIfMissing = true)
class RateLimitConfig implements WebMvcConfigurer {

    private final RateLimiter rateLimiter;

    RateLimitConfig(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitInterceptor(rateLimiter));
    }
}
