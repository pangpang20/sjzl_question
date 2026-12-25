package com.sjzl.platform.security;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 权限目录：资源级（RBAC 资源 `module:action`）权限矩阵 + 菜单目录。
 *
 * <p>矩阵是唯一事实来源；前端菜单与按钮由后端下发的权限集合驱动，避免两端口径漂移。</p>
 */
public final class PermissionCatalog {

    private static final Map<Role, Set<String>> MATRIX = Map.of(
            Role.CUSTOMS_TAX, Set.of("a:read", "a:run", "d:read", "d:create", "d:update", "d:delete",
                    "d:review", "d:run", "e:read", "suspect:export", "report:read"),
            Role.ANALYST, Set.of("a:read", "b:read", "b:update", "b:run", "c:read", "c:update", "c:run",
                    "d:read", "e:read", "report:read"),
            Role.ALGO_ENGINEER, Set.of("a:read", "b:read", "b:update", "b:run", "c:read", "c:update",
                    "c:run", "d:read", "e:read", "report:read"),
            Role.DATA_ADMIN, Set.of("a:read", "a:run", "a:create", "a:update", "a:delete", "d:read",
                    "e:read", "audit:read", "release:read", "release:update", "report:read"),
            Role.SECURITY_OFFICER, Set.of("a:read", "d:read", "e:read", "audit:read", "audit:export",
                    "release:read", "release:approve", "suspect:export", "report:read"),
            Role.SYS_ADMIN, Set.of("a:read", "b:read", "c:read", "d:read", "e:read", "audit:read",
                    "release:read", "admin:read", "admin:update", "report:read"));

    private static final List<MenuNode> MENU_TREE = List.of(
            MenuNode.item("dashboard", "工作台概览", "/", "Odometer"),
            MenuNode.item("report", "数据报表", "/report", "DataAnalysis"),
            MenuNode.group("a", "数据接入与治理", "/a", "Upload", List.of(
                    MenuNode.item("a-ingest", "导入任务", "/a/ingest", "Document"),
                    MenuNode.item("a-mapping", "字段映射", "/a/mappings", "Connection"),
                    MenuNode.item("a-quality", "质量报告", "/a/quality", "DataLine"),
                    MenuNode.item("a-classification", "分类分级与脱敏", "/a/classification", "Lock"))),
            MenuNode.group("b", "隐私保护链接", "/b", "Link", List.of(
                    MenuNode.item("b-batches", "PPRL 批次", "/b/batches", "Files"))),
            MenuNode.group("c", "实体解析", "/c", "Share", List.of(
                    MenuNode.item("c-pairs", "候选对", "/c/pairs", "Connection"),
                    MenuNode.item("c-weak", "弱监督标签", "/c/weak-labels", "Aim"),
                    MenuNode.item("c-metrics", "基线评测", "/c/metrics", "TrendCharts"))),
            MenuNode.group("d", "反骗税检测", "/d", "Warning", List.of(
                    MenuNode.item("d-price", "价格异常", "/d/price", "PriceTag"),
                    MenuNode.item("d-three-flow", "三流合一", "/d/three-flow", "Switch"),
                    MenuNode.item("d-suspects", "嫌疑清单", "/d/suspects", "List"),
                    MenuNode.item("d-detect", "检测运行", "/d/detect", "Cpu"))),
            MenuNode.group("e", "业务工作台", "/e", "Monitor", List.of(
                    MenuNode.item("e-profile", "风险画像", "/e/profile", "User"),
                    MenuNode.item("e-audit", "审计日志", "/e/audit", "Tickets"),
                    MenuNode.item("e-releases", "最小化发布", "/e/releases", "Promotion"))));

    /** 菜单所需权限：路由 path -> 所需资源权限（无映射即登录即可见）。 */
    private static final Map<String, String> MENU_PERMISSIONS = Map.ofEntries(
            Map.entry("/a", "a:read"), Map.entry("/a/ingest", "a:read"), Map.entry("/a/mappings", "a:read"),
            Map.entry("/a/quality", "a:read"), Map.entry("/a/classification", "a:read"),
            Map.entry("/b", "b:read"), Map.entry("/b/batches", "b:read"),
            Map.entry("/c", "c:read"), Map.entry("/c/pairs", "c:read"), Map.entry("/c/weak-labels", "c:read"),
            Map.entry("/c/metrics", "c:read"),
            Map.entry("/d", "d:read"), Map.entry("/d/price", "d:read"), Map.entry("/d/three-flow", "d:read"),
            Map.entry("/d/suspects", "d:read"), Map.entry("/d/detect", "d:run"),
            Map.entry("/e", "e:read"), Map.entry("/e/profile", "e:read"), Map.entry("/e/audit", "audit:read"),
            Map.entry("/e/releases", "release:read"),
            Map.entry("/report", "report:read"));

    private PermissionCatalog() {
    }

    public static Set<String> permissions(Role role) {
        return MATRIX.getOrDefault(role, Set.of());
    }

    public static boolean allows(Role role, String resource) {
        return resource != null && permissions(role).contains(resource);
    }

    public static String permissionForPath(String path) {
        return MENU_PERMISSIONS.get(path);
    }

    /** 按权限集合过滤菜单树（父节点无权限则整组隐藏）。 */
    public static List<MenuNode> menus(Set<String> permissions) {
        List<MenuNode> result = new ArrayList<>();
        for (MenuNode node : MENU_TREE) {
            String required = MENU_PERMISSIONS.get(node.path());
            if (required != null && !permissions.contains(required)) {
                continue;
            }
            if (node.children().isEmpty()) {
                result.add(node);
                continue;
            }
            List<MenuNode> children = new ArrayList<>();
            for (MenuNode child : node.children()) {
                String childRequired = MENU_PERMISSIONS.get(child.path());
                if (childRequired == null || permissions.contains(childRequired)) {
                    children.add(child);
                }
            }
            if (!children.isEmpty()) {
                result.add(new MenuNode(node.key(), node.label(), node.path(), node.icon(), List.copyOf(children)));
            }
        }
        return result;
    }

    /** 全部资源权限项（供演示矩阵页/测试断言）。 */
    public static Set<String> allResources() {
        Set<String> all = new LinkedHashSet<>();
        MATRIX.values().forEach(all::addAll);
        all.add("admin:read");
        all.add("admin:update");
        return all;
    }
}