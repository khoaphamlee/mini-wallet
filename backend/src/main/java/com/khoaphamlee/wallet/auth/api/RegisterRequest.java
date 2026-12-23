package com.khoaphamlee.wallet.auth.api;

import com.khoaphamlee.wallet.auth.domain.PhoneNumber;
import com.khoaphamlee.wallet.common.validation.MaxUtf8Bytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/auth/register}. Invalid fields return 400 {@code VALIDATION_ERROR}.
 *
 * @param fullName control characters are refused, because PostgreSQL cannot store {@code \0}
 * @param password at least 8 characters with at least one letter and one digit (BR-12), and at most 72
 *     bytes in UTF-8, because BCrypt takes no more. A letter with an accent has 2 or 3 bytes.
 */
public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,

        @NotBlank @Pattern(regexp = PhoneNumber.PATTERN, message = "must be a Vietnamese mobile number")
        String phone,

        @NotBlank @Size(max = 100) @Pattern(regexp = "\\P{Cntrl}*", message = "must not contain control characters")
        String fullName,

        @NotBlank
        @Size(min = 8)
        @MaxUtf8Bytes(72)
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "must contain a letter and a digit")
        String password) {

    /** Records print every field by default; never let the password end up in a log. */
    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", phone=" + phone + ", fullName=" + fullName + ", password=***]";
    }
}
