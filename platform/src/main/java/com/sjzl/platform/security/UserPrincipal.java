package com.sjzl.platform.security;

/**
 * 登录主体（由 JWT 解析或测试直接构造）。
 *
 * @param username        登录名
 * @param displayName     展示名
 * @param role            角色（RBAC 主体）
 * @param department      所属部门（ABAC 属性）
 * @param jurisdiction    行级辖区（数据级过滤依据）
 */
public record UserPrincipal(String username, String displayName, Role role, String department, String jurisdiction) {

    public static UserPrincipal of(String username, String displayName, Role role, String jurisdiction) {
        return new UserPrincipal(username, displayName, role, role.department(), jurisdiction);
    }

    /** 演示/兼容模式下的系统主体：具备全部只读能力，避免既有模块 A 集成测试被鉴权门禁阻断。 */
    public static UserPrincipal system() {
        return new UserPrincipal("system", "系统进程", Role.SYS_ADMIN, Role.SYS_ADMIN.department(), "全国");
    }

    public int maxClassification() {
        return role.maxClassification();
    }

    public int timeWindowDays() {
        return role.timeWindowDays();
    }
}