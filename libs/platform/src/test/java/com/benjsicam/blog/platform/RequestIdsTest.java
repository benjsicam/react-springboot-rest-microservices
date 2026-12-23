package com.benjsicam.blog.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class RequestIdsTest {

    @ParameterizedTest
    @ValueSource(strings = {"abc", "a.b:c-d_e", "0f8fad5b-d9cb-469f-a165-70867728950e"})
    void keepsUsableIds(String id) {
        assertThat(RequestIds.isValid(id)).isTrue();
        assertThat(RequestIds.fromOrNew(id)).isEqualTo(id);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"has space", "new\nline", "<script>", "ünïcode"})
    void replacesUnusableIds(String id) {
        assertThat(RequestIds.isValid(id)).isFalse();
        assertThat(UUID.fromString(RequestIds.fromOrNew(id))).isNotNull();
    }

    @Test
    void limitsTheLength() {
        assertThat(RequestIds.isValid("a".repeat(128))).isTrue();
        assertThat(RequestIds.isValid("a".repeat(129))).isFalse();
    }
}
