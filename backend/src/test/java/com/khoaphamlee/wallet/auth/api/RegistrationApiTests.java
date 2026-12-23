package com.khoaphamlee.wallet.auth.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-01 through the HTTP API, with the real security filters and a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrationApiTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void registersCustomerWithNormalizedEmailAndPhone() throws Exception {
        String email = randomEmail();
        String phone = randomPhone();

        register(email.toUpperCase(), phone, "Pham Khoa", "Password1")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.phone").value("+84" + phone.substring(1)))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.pinSet").value(false))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        User saved = users.findByEmail(email).orElseThrow();
        assertThat(saved.getPasswordHash()).isNotEqualTo("Password1");
        assertThat(passwordEncoder.matches("Password1", saved.getPasswordHash()))
                .isTrue();
    }

    @Test
    void sameEmailInDifferentCaseIsRejected() throws Exception {
        String email = randomEmail();
        register(email, randomPhone(), "First", "Password1").andExpect(status().isCreated());

        register(email.toUpperCase(), randomPhone(), "Second", "Password1")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));
    }

    @Test
    void samePhoneInAnotherFormatIsRejected() throws Exception {
        String phone = randomPhone();
        register(randomEmail(), phone, "First", "Password1").andExpect(status().isCreated());

        register(randomEmail(), "+84" + phone.substring(1), "Second", "Password1")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHONE_ALREADY_EXISTS"));
    }

    @Test
    void weakPasswordAndInvalidPhoneAreReportedPerField() throws Exception {
        register(randomEmail(), "12345", "Pham Khoa", "12345678")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("password")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("phone")));
    }

    /** BCrypt takes 72 bytes, and a Vietnamese letter with an accent has up to 3 bytes in UTF-8. */
    @Test
    void passwordLimitIsCountedInBytes() throws Exception {
        String longest = "1a" + "ậ".repeat(23) + "b"; // 72 bytes, 26 characters
        String email = randomEmail();
        register(email, randomPhone(), "Pham Khoa", longest).andExpect(status().isCreated());
        User saved = users.findByEmail(email).orElseThrow();
        assertThat(passwordEncoder.matches(longest, saved.getPasswordHash())).isTrue();

        register(randomEmail(), randomPhone(), "Pham Khoa", longest + "c")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    /** As JSON escapes: a NUL character, which PostgreSQL cannot store, and a line break. */
    @ParameterizedTest
    @ValueSource(strings = {"Pham\\u0000Khoa", "Pham\\nKhoa"})
    void nameWithControlCharactersIsRejected(String fullName) throws Exception {
        register(randomEmail(), randomPhone(), fullName, "Password1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("fullName"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nguyễn Thị Ánh", "Nguye\u0302\u0303n A", "O'Brien-Lê", "Khoa 😀"})
    void ordinaryNamesAreStoredUnchanged(String fullName) throws Exception {
        String email = randomEmail();
        register(email, randomPhone(), fullName, "Password1").andExpect(status().isCreated());

        assertThat(users.findByEmail(email).orElseThrow().getFullName()).isEqualTo(fullName);
    }

    @Test
    void emailWithNulCharacterIsRejected() throws Exception {
        register("a\\u0000" + randomEmail(), randomPhone(), "Pham Khoa", "Password1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    private ResultActions register(String email, String phone, String fullName, String password) throws Exception {
        String body = """
                {"email": "%s", "phone": "%s", "fullName": "%s", "password": "%s"}
                """.formatted(email, phone, fullName, password);
        return mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
