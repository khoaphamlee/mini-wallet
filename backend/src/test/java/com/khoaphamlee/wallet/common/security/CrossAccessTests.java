package com.khoaphamlee.wallet.common.security;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.LoginService;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtProperties;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;

/**
 * NFR-6 for every endpoint: who may call it, and that nobody gets at the data of another user.
 *
 * <p>{@link #ENDPOINTS} must list exactly the endpoints that Spring knows, so a new endpoint fails here
 * until someone decides who may call it. An endpoint for logged-in users also needs an attack: a request
 * in which the attacker uses everything they could know about the victim.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class CrossAccessTests {

    private static final String PIN = "123456";
    private static final String PASSWORD = "Password1";

    private static final Map<String, Endpoint> ENDPOINTS = new TreeMap<>(Map.ofEntries(
            // Works without a token.
            Map.entry("POST /api/v1/auth/register", Endpoint.open()),
            Map.entry("POST /api/v1/auth/login", Endpoint.open()),
            Map.entry("POST /api/v1/auth/refresh", Endpoint.open()),
            Map.entry("POST /api/v1/payments/mock-gateway/callback", Endpoint.open()),
            Map.entry("GET /mock-gateway/pay/{orderId}", Endpoint.open()),
            Map.entry("POST /mock-gateway/pay/{orderId}", Endpoint.open()),
            Map.entry("GET /actuator/health", Endpoint.open()),
            Map.entry("GET /actuator/health/**", Endpoint.open()),
            Map.entry("ANY /error", Endpoint.open()),

            // Needs the role ADMIN.
            Map.entry("GET /api/v1/admin/wallets/{id}", Endpoint.admin()),
            Map.entry("PATCH /api/v1/admin/wallets/{id}/status", Endpoint.admin()),

            // Needs a token. The number is the status that the attack must get.
            Map.entry("GET /actuator", Endpoint.user(200, t -> get("/actuator"))),
            Map.entry("GET /actuator/info", Endpoint.user(200, t -> get("/actuator/info"))),
            Map.entry("GET /api/v1/users/me", Endpoint.user(200, t -> get("/api/v1/users/me"))),
            Map.entry("GET /api/v1/wallets/me", Endpoint.user(200, t -> get("/api/v1/wallets/me"))),
            Map.entry("GET /api/v1/transactions", Endpoint.user(200, t -> get("/api/v1/transactions"))),
            Map.entry(
                    "GET /api/v1/transactions/{id}",
                    Endpoint.user(404, t -> get("/api/v1/transactions/{id}", t.victimTransfer))),
            Map.entry(
                    "GET /api/v1/recipients/lookup",
                    Endpoint.user(200, t -> get("/api/v1/recipients/lookup").param("phone", t.victim.getPhone()))),
            Map.entry(
                    "PUT /api/v1/users/me/pin",
                    Endpoint.user(204, t -> json(put("/api/v1/users/me/pin"), """
                            {"userId": "%s", "currentPin": "%s", "newPin": "999999"}
                            """.formatted(t.victim.getId(), PIN)))),
            Map.entry(
                    "POST /api/v1/auth/logout",
                    Endpoint.user(204, t -> json(post("/api/v1/auth/logout"), """
                            {"refreshToken": "%s"}
                            """.formatted(t.victimRefreshToken)))),
            Map.entry(
                    "POST /api/v1/topups",
                    Endpoint.user(
                            201,
                            t -> json(post("/api/v1/topups"), """
                            {"userId": "%s", "walletId": "%s", "amount": 50000}
                            """.formatted(t.victim.getId(), t.victimWallet))
                                    .header("Idempotency-Key", t.victimTopupKey))),
            Map.entry(
                    "POST /api/v1/transfers",
                    Endpoint.user(
                            201,
                            t -> json(post("/api/v1/transfers"), """
                            {"userId": "%s", "fromWalletId": "%s", "toPhone": "%s", "amount": 1000, "pin": "%s"}
                            """.formatted(
                                                    t.victim.getId(), t.victimWallet, t.friend.getPhone(), PIN))
                                    .header("Idempotency-Key", t.victimTransferKey)))));

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private List<RequestMappingInfoHandlerMapping> handlerMappings;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private LoginService loginService;

    @Autowired
    private PinService pinService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private User victim;
    private User attacker;
    private User friend;
    private UUID victimWallet;
    private String victimRefreshToken;
    private String victimTransfer;
    private final UUID victimTopupKey = UUID.randomUUID();
    private final UUID victimTransferKey = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void everyEndpointIsListedInThisTest() {
        Set<String> actual = new TreeSet<>();
        for (RequestMappingInfoHandlerMapping mapping : handlerMappings) {
            for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
                Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                for (String path : info.getPatternValues()) {
                    if (methods.isEmpty()) {
                        actual.add("ANY " + path);
                    }
                    methods.forEach(method -> actual.add(method + " " + path));
                }
            }
        }

        assertThat(actual).containsExactlyInAnyOrderElementsOf(ENDPOINTS.keySet());
    }

    @ParameterizedTest
    @MethodSource("openEndpoints")
    void openEndpointWorksWithoutAToken(String endpoint) throws Exception {
        assertThat(call(endpoint, null).getResponse().getStatus()).isNotIn(401, 403);
    }

    @ParameterizedTest
    @MethodSource("protectedEndpoints")
    void missingAndForgedTokensAreRejected(String endpoint) throws Exception {
        UUID userId = UUID.randomUUID();
        String valid = jwtService.createAccessToken(userId, "CUSTOMER");
        String[] parts = valid.split("\\.");
        // What an attacker wants: the same token for another user, as an admin.
        String wantedPayload = base64(decode(parts[1])
                .replace(userId.toString(), UUID.randomUUID().toString())
                .replace("CUSTOMER", "ADMIN"));
        assertThat(wantedPayload).isNotEqualTo(parts[1]);
        Clock oneHourAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
        JwtEncoder otherKey = new NimbusJwtEncoder(
                new ImmutableSecret<>("another-secret-that-the-attacker-made-up".getBytes(StandardCharsets.UTF_8)));

        Map<String, String> tokens = new TreeMap<>(Map.of(
                "changed payload", parts[0] + "." + wantedPayload + "." + parts[2],
                "signature removed", parts[0] + "." + wantedPayload + ".",
                "alg none", base64("{\"alg\":\"none\"}") + "." + wantedPayload + ".",
                "expired", new JwtService(jwtEncoder, jwtProperties, oneHourAgo).createAccessToken(userId, "ADMIN"),
                "other key",
                        new JwtService(otherKey, jwtProperties, Clock.systemUTC()).createAccessToken(userId, "ADMIN")));

        assertInvalidToken("no token", call(endpoint, null));
        for (var token : tokens.entrySet()) {
            assertInvalidToken(token.getKey(), call(endpoint, token.getValue()));
        }
    }

    /** The same answer for a wallet that exists, so a customer cannot find out wallet ids either. */
    @ParameterizedTest
    @MethodSource("adminEndpoints")
    void customerCannotCallAdminEndpoints(String endpoint) throws Exception {
        createVictimAndAttacker();
        for (UUID id : List.of(victimWallet, UUID.randomUUID())) {
            MvcResult result = call(endpoint, id, bearerToken(attacker));

            assertThat(result.getResponse().getStatus()).isEqualTo(403);
            assertThat(code(result)).isEqualTo("ACCESS_DENIED");
        }
    }

    @ParameterizedTest
    @MethodSource("userEndpoints")
    void attackerNeitherSeesNorChangesDataOfTheVictim(String endpoint) throws Exception {
        createVictimAndAttacker();
        Endpoint attack = ENDPOINTS.get(endpoint);
        String before = everythingAboutTheVictim();

        MvcResult result = mockMvc.perform(attack.request()
                        .apply(this)
                        .queryParam("userId", victim.getId().toString())
                        .header("Authorization", "Bearer " + bearerToken(attacker)))
                // An attack that fails for another reason, such as a typo in this test, proves nothing.
                .andExpect(status().is(attack.expectedStatus()))
                .andReturn();

        assertThat(everythingAboutTheVictim()).isEqualTo(before);
        String sent = asText(result.getRequest());
        String received = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (String secret : secretsOfTheVictim()) {
            // An error may repeat what the attacker sent, such as the id in the URL.
            if (!sent.contains(secret)) {
                assertThat(received).doesNotContain(secret);
            }
        }
    }

    @Test
    void foreignTransactionLooksLikeAnUnknownOne() throws Exception {
        createVictimAndAttacker();

        String foreign = transactionAnswer(victimTransfer);
        String unknown = transactionAnswer(UUID.randomUUID().toString());

        assertThat(foreign).isEqualTo(unknown).contains("TRANSACTION_NOT_FOUND");
    }

    /** The victim has some of everything: a session, a PIN, money, a top-up and a transfer. */
    private void createVictimAndAttacker() throws Exception {
        victim = register("Victim Private Name");
        attacker = register("Attacker");
        friend = register("Friend");
        victimWallet =
                jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, victim.getId());
        victimRefreshToken = loginService.login(victim.getEmail(), PASSWORD).refreshToken();
        pinService.change(victim.getId(), null, PIN);
        pinService.change(attacker.getId(), null, PIN);
        jdbcTemplate.update(
                "UPDATE wallets SET balance = 987654321 WHERE user_id IN (?, ?)", victim.getId(), attacker.getId());

        String victimToken = "Bearer " + bearerToken(victim);
        mockMvc.perform(json(post("/api/v1/topups"), "{\"amount\": 50000}")
                        .header("Idempotency-Key", victimTopupKey)
                        .header("Authorization", victimToken))
                .andExpect(status().isCreated());
        String transfer = mockMvc.perform(json(post("/api/v1/transfers"), """
                        {"toPhone": "%s", "amount": 1000, "note": "Private note", "pin": "%s"}
                        """.formatted(friend.getPhone(), PIN))
                        .header("Idempotency-Key", victimTransferKey)
                        .header("Authorization", victimToken))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        victimTransfer = JsonPath.read(transfer, "$.id");
        // Different from the attacker's balance, so the test can tell them apart.
        jdbcTemplate.update("UPDATE wallets SET balance = 123454321 WHERE id = ?", victimWallet);
    }

    private List<String> secretsOfTheVictim() {
        List<String> secrets = jdbcTemplate.queryForList("""
                SELECT unnest(ARRAY[t.id::text, t.reference_code]) FROM transactions t WHERE t.created_by = ?
                UNION ALL
                SELECT o.id::text FROM payment_orders o JOIN transactions t ON t.id = o.transaction_id
                WHERE t.created_by = ?
                """, String.class, victim.getId(), victim.getId());
        assertThat(secrets).hasSize(5);
        return Stream.concat(
                        secrets.stream(),
                        Stream.of(
                                victim.getEmail(),
                                victim.getPhone(),
                                victim.getPhone().substring(3),
                                victim.getFullName(),
                                victimWallet.toString(),
                                "123454321",
                                "Private note"))
                .toList();
    }

    private String everythingAboutTheVictim() {
        return jdbcTemplate.queryForObject("""
                WITH v AS (SELECT u.id AS user_id, w.id AS wallet_id FROM users u JOIN wallets w ON w.user_id = u.id
                           WHERE u.id = ?),
                     t AS (SELECT t.* FROM transactions t, v WHERE v.wallet_id IN (t.from_wallet_id, t.to_wallet_id))
                SELECT jsonb_build_array(
                    (SELECT jsonb_agg(u) FROM users u, v WHERE u.id = v.user_id),
                    (SELECT jsonb_agg(w) FROM wallets w, v WHERE w.id = v.wallet_id),
                    (SELECT jsonb_agg(r ORDER BY r.id) FROM refresh_tokens r, v WHERE r.user_id = v.user_id),
                    (SELECT jsonb_agg(t ORDER BY t.id) FROM t),
                    (SELECT jsonb_agg(l ORDER BY l.id) FROM ledger_entries l, v WHERE l.wallet_id = v.wallet_id),
                    (SELECT jsonb_agg(o ORDER BY o.id) FROM payment_orders o JOIN t ON t.id = o.transaction_id),
                    (SELECT jsonb_agg(a ORDER BY a.id) FROM audit_logs a, v WHERE a.actor_id = v.user_id)
                )::text
                """, String.class, victim.getId());
    }

    private String transactionAnswer(String id) throws Exception {
        MvcResult result = mockMvc.perform(
                        get("/api/v1/transactions/{id}", id).header("Authorization", "Bearer " + bearerToken(attacker)))
                .andExpect(status().isNotFound())
                .andReturn();
        return result.getResponse().getContentAsString().replace(id, "<id>");
    }

    private MvcResult call(String endpoint, String token) throws Exception {
        return call(endpoint, UUID.randomUUID(), token);
    }

    /** Without a body: security must answer before anything looks at it. */
    private MvcResult call(String endpoint, UUID id, String token) throws Exception {
        String[] methodAndPath = endpoint.split(" ");
        HttpMethod method = methodAndPath[0].equals("ANY") ? HttpMethod.GET : HttpMethod.valueOf(methodAndPath[0]);
        String path = methodAndPath[1].replaceAll("\\{\\w+}", id.toString()).replace("**", "ping");
        MockHttpServletRequestBuilder request = request(method, path);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request).andReturn();
    }

    private static void assertInvalidToken(String token, MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as(token).isEqualTo(401);
        assertThat(code(result)).as(token).isEqualTo("INVALID_TOKEN");
    }

    private static String code(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.code");
    }

    private static String asText(MockHttpServletRequest request) {
        StringBuilder text = new StringBuilder(request.getRequestURI());
        byte[] body = request.getContentAsByteArray();
        if (body != null) {
            text.append(' ').append(new String(body, StandardCharsets.UTF_8));
        }
        request.getParameterMap().values().forEach(values -> text.append(' ').append(String.join(" ", values)));
        return text.toString();
    }

    private String bearerToken(User user) {
        return jwtService.createAccessToken(user.getId(), "CUSTOMER");
    }

    private User register(String fullName) {
        return registrationService.register(randomEmail(), randomPhone(), fullName, PASSWORD);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String base64(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String base64) {
        return new String(Base64.getUrlDecoder().decode(base64), StandardCharsets.UTF_8);
    }

    static Stream<String> openEndpoints() {
        return endpoints(Access.OPEN);
    }

    static Stream<String> adminEndpoints() {
        return endpoints(Access.ADMIN);
    }

    static Stream<String> userEndpoints() {
        return endpoints(Access.USER);
    }

    static Stream<String> protectedEndpoints() {
        return Stream.concat(userEndpoints(), adminEndpoints());
    }

    private static Stream<String> endpoints(Access access) {
        return ENDPOINTS.entrySet().stream()
                .filter(entry -> entry.getValue().access() == access)
                .map(Map.Entry::getKey);
    }

    private enum Access {
        OPEN,
        USER,
        ADMIN
    }

    /** {@code expectedStatus} and {@code request} describe the attack, only for {@code USER}. */
    private record Endpoint(
            Access access, int expectedStatus, Function<CrossAccessTests, MockHttpServletRequestBuilder> request) {

        static Endpoint open() {
            return new Endpoint(Access.OPEN, 0, null);
        }

        static Endpoint admin() {
            return new Endpoint(Access.ADMIN, 0, null);
        }

        static Endpoint user(int expectedStatus, Function<CrossAccessTests, MockHttpServletRequestBuilder> request) {
            return new Endpoint(Access.USER, expectedStatus, request);
        }
    }
}
