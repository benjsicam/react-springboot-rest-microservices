package com.benjsicam.blog.gateway.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.benjsicam.blog.gateway.testing.E2eTestBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.core.util.Separators;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The OpenAPI document is code first, built from the annotated controllers and records when the
 * gateway starts. It is kept in api-gateway/openapi.json, where clients (the web app's
 * openapi-typescript) read it: this test fails when the file no longer matches the code. Update the
 * file with {@code make openapi}, or with {@code ./mvnw -pl api-gateway verify
 * -Dit.test=OpenApiDocumentE2eIT -Dopenapi.update=true}.
 */
class OpenApiDocumentE2eIT extends E2eTestBase {

    private static final Path DOCUMENT = Path.of("openapi.json");

    /**
     * Two spaces, a space after each colon, one array item per line: as JSON.stringify(document,
     * null, 2) writes.
     */
    private static final DefaultPrettyPrinter PRETTY =
            new DefaultPrettyPrinter(
                            Separators.createDefaultInstance()
                                    .withObjectNameValueSpacing(Separators.Spacing.AFTER)
                                    .withObjectEmptySeparator("")
                                    .withArrayEmptySeparator(""))
                    .withArrayIndenter(DefaultIndenter.SYSTEM_LINEFEED_INSTANCE.withLinefeed("\n"))
                    .withObjectIndenter(
                            DefaultIndenter.SYSTEM_LINEFEED_INSTANCE.withLinefeed("\n"));

    @Test
    void matchesOpenapiJson() throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        JsonNode document = json.readTree(api.get("/docs/openapi.json").text());
        String expected = json.writer().with(PRETTY).writeValueAsString(document) + "\n";

        if (Boolean.getBoolean("openapi.update")) {
            Files.writeString(DOCUMENT, expected, StandardCharsets.UTF_8);
        }

        assertThat(Files.exists(DOCUMENT))
                .as("api-gateway/openapi.json exists (write it with -Dopenapi.update=true)")
                .isTrue();
        assertThat(Files.readString(DOCUMENT, StandardCharsets.UTF_8))
                .as(
                        "api-gateway/openapi.json matches the code (update it with -Dopenapi.update=true)")
                .isEqualTo(expected);
    }
}
