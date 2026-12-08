package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link CorsProperties} 规范化契约：空/空白回落本地默认来源，非空项逐项 trim 且丢弃空白。 */
class CorsPropertiesTest {

    @Test
    void emptyListFallsBackToLocalDevDefaults() {
        assertThat(new CorsProperties(List.of()).allowedOrigins())
                .containsExactly("http://localhost:*", "http://127.0.0.1:*");
    }

    @Test
    void nullFallsBackToLocalDevDefaults() {
        assertThat(new CorsProperties(null).allowedOrigins())
                .containsExactly("http://localhost:*", "http://127.0.0.1:*");
    }

    @Test
    void blankItemsAreDroppedAndRemainingTrimmed() {
        List<String> origins = new CorsProperties(Arrays.asList(" http://139.159.242.153:5173 ", "  ")).allowedOrigins();
        assertThat(origins).containsExactly("http://139.159.242.153:5173");
    }

    @Test
    void explicitOriginsAreNotMixedWithDefaults() {
        assertThat(new CorsProperties(List.of("http://139.159.242.153:5173")).allowedOrigins())
                .containsExactly("http://139.159.242.153:5173");
    }

    @Test
    void wildcardAnyOriginIsRejected() {
        assertThatThrownBy(() -> new CorsProperties(List.of("*")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持");
    }

    @Test
    void wildcardAnyOriginIsRejectedEvenMixedWithConcreteOrigins() {
        assertThatThrownBy(() -> new CorsProperties(List.of("http://139.159.242.153:5173", " * ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void portWildcardPatternsRemainAllowed() {
        assertThat(new CorsProperties(List.of("http://localhost:*")).allowedOrigins())
                .containsExactly("http://localhost:*");
    }
}