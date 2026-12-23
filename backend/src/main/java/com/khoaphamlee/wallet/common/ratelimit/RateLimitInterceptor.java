package com.khoaphamlee.wallet.common.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Checks {@link RateLimited} before the controller runs, so a refused request does no work: the body is
 * not even read. It runs after Spring Security, so the user is already known.
 */
class RateLimitInterceptor implements HandlerInterceptor {

    private static final int IPV6_NETWORK_BYTES = 8;

    private final RateLimiter rateLimiter;

    RateLimitInterceptor(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method) {
            RateLimited rateLimited = method.getMethodAnnotation(RateLimited.class);
            if (rateLimited != null) {
                RateLimit limit = rateLimited.value();
                String client =
                        switch (limit.scope()) {
                            case IP -> network(request.getRemoteAddr());
                            // The name of the principal is the subject of the token, the user id.
                            case USER -> request.getUserPrincipal().getName();
                        };
                rateLimiter.check(limit, client);
            }
        }
        return true;
    }

    /**
     * Behind the proxy, Tomcat already replaced the address with the one from {@code X-Forwarded-For}
     * ({@code server.forward-headers-strategy}). Never read that header here: anyone can send it.
     *
     * <p>A home connection with IPv6 usually has a whole /64 network and can use a new address for every
     * request, so all addresses of one /64 count as one client.
     */
    static String network(String address) {
        if (!address.contains(":")) {
            return address;
        }
        try {
            byte[] bytes = InetAddress.getByName(address).getAddress();
            // An IPv4 address in IPv6 notation (::ffff:1.2.3.4) has become 4 bytes long.
            if (bytes.length > IPV6_NETWORK_BYTES) {
                Arrays.fill(bytes, IPV6_NETWORK_BYTES, bytes.length, (byte) 0);
            }
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException ex) {
            return address;
        }
    }
}
