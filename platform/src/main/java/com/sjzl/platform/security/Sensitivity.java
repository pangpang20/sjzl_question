package com.sjzl.platform.security;

/**
 * 字段敏感级别（列级权限）。级别语义与数据分级一致：1 公开 / 2 内部 / 3 敏感 / 4 核心。
 */
public enum Sensitivity {

    NAME(1),
    USCC(2),
    ADDRESS(2),
    AMOUNT(3),
    LEGAL_REP(3),
    PHONE(4);

    private final int level;

    Sensitivity(int level) {
        this.level = level;
    }

    public int level() {
        return level;
    }
}