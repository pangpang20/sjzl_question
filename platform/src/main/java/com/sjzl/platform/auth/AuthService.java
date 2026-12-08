package com.sjzl.platform.auth;

import com.sjzl.platform.security.MenuNode;
import com.sjzl.platform.security.PermissionCatalog;
import com.sjzl.platform.security.Role;
import com.sjzl.platform.security.UnauthorizedException;
import com.sjzl.platform.security.UserContext;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/** 认证服务：登录校验、凭据解析、登出、当前身份与菜单下发。 */
@Service
public class AuthService {

    private final DemoAccountStore accountStore;
    private final JwtTokenService tokenService;

    public AuthService(DemoAccountStore accountStore, JwtTokenService tokenService) {
        this.accountStore = accountStore;
        this.tokenService = tokenService;
    }

    public AuthViews.LoginResponse login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("用户名与口令不能为空");
        }
        DemoAccount account = accountStore.find(username.trim())
                .orElseThrow(() -> new UnauthorizedException("用户名或口令不正确"));
        if (!account.passwordMatches(password)) {
            throw new UnauthorizedException("用户名或口令不正确");
        }
        UserPrincipal principal = UserPrincipal.of(
                account.username(), account.displayName(), account.role(), account.jurisdiction());
        String token = tokenService.issue(principal);
        List<String> permissions = permissions(principal.role());
        return new AuthViews.LoginResponse(token, userView(principal),
                permissions, PermissionCatalog.menus(Set.copyOf(permissions)));
    }

    public UserPrincipal authenticate(String token) {
        return tokenService.parse(token).principal();
    }

    public void logout(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("未登录或凭据已失效");
        }
        tokenService.revoke(token);
    }

    public AuthViews.MeResponse me() {
        UserPrincipal principal = UserContext.require();
        List<String> permissions = permissions(principal.role());
        return new AuthViews.MeResponse(userView(principal), permissions,
                PermissionCatalog.menus(Set.copyOf(permissions)));
    }

    public UserPrincipal current() {
        return UserContext.get();
    }

    private static List<String> permissions(Role role) {
        return PermissionCatalog.permissions(role).stream().sorted().toList();
    }

    private static AuthViews.UserView userView(UserPrincipal principal) {
        return new AuthViews.UserView(
                principal.username(),
                principal.displayName(),
                principal.role().code(),
                principal.role().label(),
                principal.department(),
                principal.jurisdiction(),
                principal.maxClassification(),
                principal.timeWindowDays(),
                principal.role().allJurisdictions());
    }
}