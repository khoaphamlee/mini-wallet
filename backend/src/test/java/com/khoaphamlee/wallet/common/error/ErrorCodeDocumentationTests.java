package com.khoaphamlee.wallet.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Error codes are a contract with clients, so the documented tables must match {@link ErrorCode}. */
class ErrorCodeDocumentationTests {

    /** A table row such as {@code | `RATE_LIMITED`, `OTHER` | 429 |}. */
    private static final Pattern ROW = Pattern.compile("^\\| (`[A-Z_]+`(?:, `[A-Z_]+`)*) \\| (\\d{3}) \\|$");

    @ParameterizedTest
    @ValueSource(strings = {"../docs/architecture.md", "../SPEC.md"})
    void documentedCodesAndStatusesMatchTheEnum(String file) throws IOException {
        Map<String, Integer> documented = new TreeMap<>();
        for (String line : Files.readAllLines(Path.of(file))) {
            Matcher row = ROW.matcher(line);
            if (row.matches()) {
                for (String code : row.group(1).replace("`", "").split(", ")) {
                    documented.put(code, Integer.valueOf(row.group(2)));
                }
            }
        }

        Map<String, Integer> expected = Arrays.stream(ErrorCode.values())
                .collect(Collectors.toMap(Enum::name, code -> code.status().value()));
        assertThat(documented).containsExactlyInAnyOrderEntriesOf(expected);
    }
}
