package com.sjzl.platform.auth;

import com.sjzl.platform.security.Role;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 演示账号种子：6 类角色各 1 个账号，覆盖不同部门/辖区/分级，口令统一 `Demo@123`。
 */
@Component
public class DemoAccountStore {

    public static final String DEMO_PASSWORD = "Demo@123";

    private final Map<String, DemoAccount> accounts = new LinkedHashMap<>();

    public DemoAccountStore() {
        seed("customs01", "陈关员", Role.CUSTOMS_TAX, "宁波");
        seed("analyst01", "林析", Role.ANALYST, "上海");
        seed("algo01", "周算", Role.ALGO_ENGINEER, "深圳");
        seed("dataadmin01", "赵数", Role.DATA_ADMIN, "宁波");
        seed("security01", "吴安", Role.SECURITY_OFFICER, "上海");
        seed("sysadmin01", "孙维", Role.SYS_ADMIN, "全国");
    }

    private void seed(String username, String displayName, Role role, String jurisdiction) {
        String salt = PasswordHasher.newSalt();
        accounts.put(username, new DemoAccount(username, displayName, role, jurisdiction, salt,
                PasswordHasher.hash(DEMO_PASSWORD, salt)));
    }

    public Optional<DemoAccount> find(String username) {
        return Optional.ofNullable(accounts.get(username));
    }

    public List<DemoAccount> all() {
        return new ArrayList<>(accounts.values());
    }
}