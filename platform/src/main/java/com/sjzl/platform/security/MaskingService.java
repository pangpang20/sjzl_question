package com.sjzl.platform.security;

import org.springframework.stereotype.Component;

/**
 * 列级权限（字段脱敏）：敏感级别高于用户数据分级上限的字段在序列化出口统一掩码。
 *
 * <p>脱敏集中在出口而不是分散在查询里：业务查询始终取完整列，展示层按身份裁剪，
 * 避免为每个角色维护多套 SQL。</p>
 */
@Component
public class MaskingService {

    public boolean visible(Sensitivity sensitivity, UserPrincipal principal) {
        return principal != null && sensitivity.level() <= principal.maxClassification();
    }

    public String mask(String value, Sensitivity sensitivity, UserPrincipal principal) {
        if (value == null || value.isBlank()) {
            return value;
        }
        if (visible(sensitivity, principal)) {
            return value;
        }
        return switch (sensitivity) {
            case NAME -> maskName(value);
            case USCC -> maskUscc(value);
            case ADDRESS -> maskAddress(value);
            case AMOUNT -> "***";
            case LEGAL_REP -> maskLegalRep(value);
            case PHONE -> maskPhone(value);
        };
    }

    private static String maskName(String value) {
        if (value.length() <= 2) {
            return value.charAt(0) + "***";
        }
        int head = Math.min(2, value.length());
        int tail = Math.min(4, value.length() - head);
        return value.substring(0, head) + "***" + (tail > 0 ? value.substring(value.length() - tail) : "");
    }

    private static String maskUscc(String value) {
        if (value.length() <= 10) {
            return value.substring(0, Math.min(4, value.length())) + "****";
        }
        return value.substring(0, 6) + "****" + value.substring(value.length() - 4);
    }

    private static String maskAddress(String value) {
        return value.substring(0, Math.min(6, value.length())) + "***";
    }

    private static String maskLegalRep(String value) {
        return value.charAt(0) + "**";
    }

    private static String maskPhone(String value) {
        if (value.length() <= 7) {
            return value.substring(0, 1) + "****";
        }
        return value.substring(0, 3) + "****" + value.substring(value.length() - 4);
    }
}