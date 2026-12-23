package com.khoaphamlee.wallet.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class UserIdLogFilterTests {

    private final List<String> loggedUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** Tomcat uses its threads again, so the id must not stay for the next user. */
    @Test
    void userIdIsLoggedOnlyDuringTheRequest() throws Exception {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject("user-1")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        doFilter();

        assertThat(loggedUserIds).containsExactly("user-1");
        assertThat(MDC.get(UserIdLogFilter.MDC_KEY)).isNull();
    }

    @Test
    void requestWithoutLoginHasNoUserId() throws Exception {
        doFilter();

        assertThat(loggedUserIds).containsExactly((String) null);
    }

    private void doFilter() throws Exception {
        new UserIdLogFilter()
                .doFilter(
                        new MockHttpServletRequest(),
                        new MockHttpServletResponse(),
                        (request, response) -> loggedUserIds.add(MDC.get(UserIdLogFilter.MDC_KEY)));
    }
}
