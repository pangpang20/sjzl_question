package com.sjzl.platform.auth;

import com.sjzl.platform.security.Role;

/**
 * 演示账号（口令以 PBKDF2 散列保存，内存种入）。
 */
public record DemoAccount(String username, String displayName, Role role, String jurisdiction,
                          String salt, String passwordHash) {

    public boolean passwordMatches(String rawPassword) {
        return PasswordHasher.matches(rawPassword, salt, passwordHash);
    }
}