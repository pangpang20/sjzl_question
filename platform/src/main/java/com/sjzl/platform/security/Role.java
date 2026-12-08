package com.sjzl.platform.security;

/**
 * 六类演示角色及其 ABAC 属性（部门、数据分级上限、时间窗、行级辖区范围）。
 *
 * <p>角色是 RBAC 的主体维度；分级/时间窗/辖区是 ABAC 与数据级的属性维度，
 * 在 {@link PermissionEvaluator} / {@link RowLevelFilter} / {@link MaskingService} 中统一判定。</p>
 */
public enum Role {

    CUSTOMS_TAX("customs_tax", "海关/税务业务人员", "海关", 3, 180, false),
    ANALYST("analyst", "数据分析师", "数据分析", 3, 730, true),
    ALGO_ENGINEER("algo_engineer", "算法工程师", "算法研发", 2, 365, false),
    DATA_ADMIN("data_admin", "数据管理员", "数据管理", 4, 3650, true),
    SECURITY_OFFICER("security_officer", "安全合规官", "安全合规", 4, 3650, true),
    SYS_ADMIN("sys_admin", "系统管理员", "运维", 2, 3650, true);

    private final String code;
    private final String label;
    private final String department;
    private final int maxClassification;
    private final int timeWindowDays;
    private final boolean allJurisdictions;

    Role(String code, String label, String department, int maxClassification, int timeWindowDays,
         boolean allJurisdictions) {
        this.code = code;
        this.label = label;
        this.department = department;
        this.maxClassification = maxClassification;
        this.timeWindowDays = timeWindowDays;
        this.allJurisdictions = allJurisdictions;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String department() {
        return department;
    }

    public int maxClassification() {
        return maxClassification;
    }

    public int timeWindowDays() {
        return timeWindowDays;
    }

    public boolean allJurisdictions() {
        return allJurisdictions;
    }

    public static Role fromCode(String code) {
        for (Role role : values()) {
            if (role.code.equals(code)) {
                return role;
            }
        }
        throw new IllegalArgumentException("未知角色: " + code);
    }
}