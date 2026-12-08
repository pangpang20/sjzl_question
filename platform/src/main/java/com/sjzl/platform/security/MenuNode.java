package com.sjzl.platform.security;

import java.util.List;

/**
 * 菜单节点（前端侧边栏由后端按权限过滤下发，前端再按同一权限集合二次过滤）。
 *
 * @param key      唯一键
 * @param label    展示名
 * @param path     前端路由
 * @param icon     图标名（Element Plus 图标）
 * @param children 子项
 */
public record MenuNode(String key, String label, String path, String icon, List<MenuNode> children) {

    public static MenuNode item(String key, String label, String path, String icon) {
        return new MenuNode(key, label, path, icon, List.of());
    }

    public static MenuNode group(String key, String label, String path, String icon, List<MenuNode> children) {
        return new MenuNode(key, label, path, icon, children);
    }
}