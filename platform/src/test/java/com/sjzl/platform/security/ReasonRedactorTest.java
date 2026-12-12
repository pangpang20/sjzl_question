package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 阻断原因脱敏：原因属自由文本入口，敏感标识不得明文进入报告/审计/响应。 */
class ReasonRedactorTest {

    @Test
    void masksUsccAndPhoneAndLongDigits() {
        String redacted = ReasonRedactor.redact("uscc 91310000MA1K35Q123 空值超标，联系电话 13800138000，单号 20260415000123");

        assertThat(redacted).doesNotContain("91310000MA1K35Q123")
                .doesNotContain("13800138000")
                .doesNotContain("20260415000123")
                .contains("***");
    }

    @Test
    void keepsFieldNamesAndReadableContext() {
        String redacted = ReasonRedactor.redact("uscc 空值率超阈值，修正后重导");

        assertThat(redacted).isEqualTo("uscc 空值率超阈值，修正后重导");
    }

    @Test
    void masksLongAlphanumericTokens() {
        String redacted = ReasonRedactor.redact("外部系统返回 ABCDEF123456XYZ 无法解析");

        assertThat(redacted).doesNotContain("ABCDEF123456XYZ").contains("***");
    }

    @Test
    void toleratesBlankInput() {
        assertThat(ReasonRedactor.redact(null)).isNull();
        assertThat(ReasonRedactor.redact("   ")).isEqualTo("");
    }
}