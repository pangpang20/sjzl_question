package com.sjzl.platform.auth;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.sjzl.platform.security.MenuNode;

import java.util.List;

/** 认证契约（snake_case 输出，与前端 types.ts 对齐）。 */
public final class AuthViews {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LoginRequest(String username, String password) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record UserView(String username,
                           String displayName,
                           String role,
                           String roleLabel,
                           String department,
                           String jurisdiction,
                           int maxClassification,
                           int timeWindowDays,
                           boolean allJurisdictions) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LoginResponse(String token, UserView user, List<String> permissions, List<MenuNode> menus) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record MeResponse(UserView user, List<String> permissions, List<MenuNode> menus) {
    }
}