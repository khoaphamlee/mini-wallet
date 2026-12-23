package com.khoaphamlee.wallet.common.ratelimit;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** BR-14 on every limited endpoint, with the limits turned on as in production. */
@SpringBootTest(properties = "app.rate-limit.enabled=true")
@Import(TestcontainersConfiguration.class)
class RateLimitApiTests {

    private static final String PASSWORD = "Password1";
    private static final String PIN = "123456";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final String ip = randomIp();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void sixthLoginFromOneIpIsRefusedEvenWithTheRightPassword() throws Exception {
        String email = newUser().getEmail();
        for (int i = 0; i < 5; i++) {
            login(ip, email, "Wrong-password1").andExpect(status().isUnauthorized());
        }

        expectRateLimited(login(ip, email, PASSWORD));
        login(randomIp(), email, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void sixthRegistrationFromOneIpIsRefused() throws Exception {
        for (int i = 0; i < 5; i++) {
            register(ip, randomEmail()).andExpect(status().isCreated());
        }
        String email = randomEmail();

        expectRateLimited(register(ip, email));
        assertThat(users.findByEmail(email)).isEmpty();
        register(randomIp(), email).andExpect(status().isCreated());
    }

    /** Counted per user: another user on the same IP is not affected. */
    @Test
    void eleventhTransferOfOneUserIsRefusedAndMovesNoMoney() throws Exception {
        User sender = newSender();
        User otherSender = newSender();
        User recipient = newUser();
        for (int i = 0; i < 10; i++) {
            transfer(sender, recipient).andExpect(status().isCreated());
        }

        expectRateLimited(transfer(sender, recipient));
        assertThat(balance(sender)).isEqualTo(90_000);
        assertThat(balance(recipient)).isEqualTo(10_000);
        transfer(otherSender, recipient).andExpect(status().isCreated());
    }

    @Test
    void twentyFirstRecipientLookupOfOneUserIsRefused() throws Exception {
        User user = newUser();
        String phone = newUser().getPhone();
        for (int i = 0; i < 20; i++) {
            lookup(user, phone).andExpect(status().isOk());
        }

        expectRateLimited(lookup(user, phone));
        lookup(newUser(), phone).andExpect(status().isOk());
    }

    private static void expectRateLimited(ResultActions result) throws Exception {
        String retryAfter = result.andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().exists("Retry-After"))
                .andReturn()
                .getResponse()
                .getHeader("Retry-After");
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 60);
    }

    private ResultActions login(String ip, String email, String password) throws Exception {
        return postJson("/api/v1/auth/login", ip, """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password));
    }

    private ResultActions register(String ip, String email) throws Exception {
        return postJson("/api/v1/auth/register", ip, """
                {"email": "%s", "phone": "%s", "fullName": "Pham Khoa", "password": "%s"}
                """.formatted(email, randomPhone(), PASSWORD));
    }

    private ResultActions postJson(String url, String ip, String body) throws Exception {
        return mockMvc.perform(post(url)
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions transfer(User from, User to) throws Exception {
        return mockMvc.perform(as(from, post("/api/v1/transfers"))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"toPhone": "%s", "amount": 1000, "pin": "%s"}
                        """.formatted(to.getPhone(), PIN)));
    }

    private ResultActions lookup(User user, String phone) throws Exception {
        return mockMvc.perform(as(user, get("/api/v1/recipients/lookup")).param("phone", phone));
    }

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.createAccessToken(user.getId(), "CUSTOMER"));
    }

    private User newUser() {
        return registrationService.register(randomEmail(), randomPhone(), "Pham Khoa", PASSWORD);
    }

    private User newSender() {
        User user = newUser();
        pinService.change(user.getId(), null, PIN);
        jdbcTemplate.update("UPDATE wallets SET balance = 100000 WHERE user_id = ?", user.getId());
        return user;
    }

    private long balance(User user) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, user.getId());
    }

    private static String randomIp() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return "198.%d.%d.%d".formatted(random.nextInt(18, 20), random.nextInt(256), random.nextInt(256));
    }
}
