package com.sjzl.platform.security;

import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 权限判定器：RBAC 资源级 + ABAC 属性级合并判定。
 *
 * <p>资源级判定看角色是否持有 `module:action`；属性级判定（部门、数据分级、时间窗）
 * 针对具体数据对象在读取/写入前调用 {@link #canAccess(UserPrincipal, ScopedRecord, String)}。</p>
 */
@Component
public class PermissionEvaluator {

    public boolean allows(UserPrincipal principal, String resource) {
        return principal != null && PermissionCatalog.allows(principal.role(), resource);
    }

    public void require(UserPrincipal principal, String resource) {
        if (!allows(principal, resource)) {
            throw new ForbiddenException("无权限访问资源 " + resource);
        }
    }

    /**
     * 属性级访问判定：资源权限 + 数据分级上限 + 辖区 + 时间窗。
     *
     * @return true 表示允许
     */
    public boolean canAccess(UserPrincipal principal, ScopedRecord record, String resource) {
        if (principal == null || record == null) {
            return false;
        }
        if (!PERMISSION_GATE(principal, resource)) {
            return false;
        }
        if (record.classification() > principal.maxClassification()) {
            return false;
        }
        if (!principal.role().allJurisdictions() && !principal.jurisdiction().equals(record.jurisdiction())) {
            return false;
        }
        return !RowLevelFilter.outOfTimeWindow(principal, record);
    }

    private static boolean PERMISSION_GATE(UserPrincipal principal, String resource) {
        return PermissionCatalog.allows(principal.role(), resource);
    }

    /** 断言可访问，不可访问抛 403（详情接口用；列表接口静默过滤）。 */
    public void requireAccess(UserPrincipal principal, ScopedRecord record, String resource) {
        if (principal == null) {
            throw new UnauthorizedException("未登录或会话已过期");
        }
        if (!PermissionCatalog.allows(principal.role(), resource)) {
            throw new ForbiddenException("无权限访问资源 " + resource);
        }
        if (record.classification() > principal.maxClassification()) {
            throw new ForbiddenException("数据分级超出授权范围（记录=" + record.classification()
                    + "，授权上限=" + principal.maxClassification() + "）");
        }
        if (!principal.role().allJurisdictions() && !principal.jurisdiction().equals(record.jurisdiction())) {
            throw new ForbiddenException("数据辖区超出授权范围（记录=" + record.jurisdiction()
                    + "，授权辖区=" + principal.jurisdiction() + "）");
        }
        if (RowLevelFilter.outOfTimeWindow(principal, record)) {
            throw new ForbiddenException("数据时间超出授权时间窗（" + principal.timeWindowDays() + " 天）");
        }
    }

    public Set<String> permissions(UserPrincipal principal) {
        return principal == null ? Set.of() : PermissionCatalog.permissions(principal.role());
    }
}