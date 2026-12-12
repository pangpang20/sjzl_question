package com.sjzl.platform.security;

import java.util.regex.Pattern;

/**
 * 阻断原因脱敏：原因会写入报告、审计明细与响应，属自由文本入口。
 *
 * <p>按《数据安全法》《个人信息保护法》与 AGENTS.md 的「敏感字段不得明文落库或出域」，
 * 调用方若把真实字段值（统一社会信用代码、手机号、长数字串、证件号）写进原因，
 * 必须先在此收敛为「保留首尾 + 掩码」的形态，再做落库/审计/返回。</p>
 */
public final class ReasonRedactor {

    /** 18 位统一社会信用代码（数字+大写字母，与算法层 USCC 字符集一致）。 */
    private static final Pattern USCC = Pattern.compile("[0-9A-HJ-NPQRTUWXY]{18}");

    /** 11 位手机号。 */
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");

    /** 8 位以上连续数字（身份证/银行账号/业务单号等）。 */
    private static final Pattern LONG_DIGITS = Pattern.compile("\\d{8,}");

    /** 连续 6 位以上的字母数字混合标识（含中文时不影响匹配）。 */
    private static final Pattern LONG_TOKEN = Pattern.compile("[A-Za-z0-9]{10,}");

    private static final int KEEP_HEAD = 2;
    private static final int KEEP_TAIL = 2;

    private ReasonRedactor() {
    }

    public static String redact(String reason) {
        if (reason == null || reason.isBlank()) {
            return reason == null ? null : "";
        }
        String text = reason.trim();
        text = replace(USCC, text);
        text = replace(MOBILE, text);
        text = replace(LONG_DIGITS, text);
        text = replace(LONG_TOKEN, text);
        return text;
    }

    private static String replace(Pattern pattern, String text) {
        return pattern.matcher(text).replaceAll(match -> mask(match.group()));
    }

    private static String mask(String value) {
        if (value.length() <= KEEP_HEAD + KEEP_TAIL) {
            return "*".repeat(value.length());
        }
        return value.substring(0, KEEP_HEAD)
                + "*".repeat(value.length() - KEEP_HEAD - KEEP_TAIL)
                + value.substring(value.length() - KEEP_TAIL);
    }
}