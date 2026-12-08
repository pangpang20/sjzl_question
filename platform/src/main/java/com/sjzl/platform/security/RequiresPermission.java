package com.sjzl.platform.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 资源级权限声明（`module:action`）。由 {@link PermissionInterceptor} 在进入 Controller 前校验。
 *
 * <p>示例：{@code @RequiresPermission("d:review")}。</p>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

    /** 资源权限，形如 `module:action`（见 PermissionCatalog）。 */
    String value();
}