package run.ikaros.server.security.authorization;

import static run.ikaros.api.constant.OpenApiConst.CORE_VERSION;
import static run.ikaros.api.core.attachment.AttachmentConst.DRIVER_STATIC_RESOURCE_PREFIX;

import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.authorization.ReactiveAuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * 请求鉴权管理器，按登录用户持有的权限精确匹配请求路径与 HTTP 方法，默认拒绝。
 */
@Slf4j
public class RequestAuthorizationManager
    implements ReactiveAuthorizationManager<AuthorizationContext> {

    /**
     * 判断请求路径是否命中权限目标，目标以 "/**" 结尾时按路径段精确匹配。
     *
     * @param target 权限目标，形如 "/api/v1/user/**" 或者 "/api/v1/user"
     * @param path   请求路径
     * @return true 表示命中
     */
    private boolean authTarget(String target, String path) {
        if (Authorization.Target.ALL.equals(target)) {
            return true;
        }
        if (target.endsWith("/**")) {
            String apiPrefix = target.substring(0, target.length() - 3);
            return path.equals(apiPrefix) || path.startsWith(apiPrefix + '/');
        }
        return path.equalsIgnoreCase(target);
    }

    /**
     * 判断请求的 HTTP 方法是否命中权限动作，"*" 与 "HTTP_**" 表示全部方法。
     *
     * @param author 权限动作，形如 "HTTP_GET"
     * @param method 请求的 HTTP 方法
     * @return true 表示命中
     */
    private boolean authMethod(String author, HttpMethod method) {
        if (Authorization.Authority.ALL.equals(author)
            || Authorization.Authority.HTTP_ALL.equals(author)) {
            return true;
        }
        return author.equals("HTTP_" + method.name());
    }

    /**
     * 判断单条权限是否允许当前请求，权限字符串格式为 类型 + 分隔符 + 目标 + 分隔符 + 动作。
     *
     * @param authority 权限字符串
     * @param path      请求路径
     * @param method    请求的 HTTP 方法
     * @return true 表示允许
     */
    private boolean matches(String authority, String path, HttpMethod method) {
        String[] split = authority.split(SecurityConst.AUTHORITY_DIVIDE);
        if (split.length != 3) {
            return false;
        }
        final AuthorityType type;
        try {
            type = AuthorityType.valueOf(split[0]);
        } catch (IllegalArgumentException e) {
            log.debug("Invalid authority type for authority: {}", authority);
            return false;
        }
        final String target = split[1];
        final String author = split[2];
        if (AuthorityType.ALL.equals(type)) {
            return Authorization.Target.ALL.equals(target) && authMethod(author, method);
        }
        if (AuthorityType.API.equals(type) || AuthorityType.APIS.equals(type)) {
            return authTarget(target, path) && authMethod(author, method);
        }
        return false;
    }

    /**
     * 判断请求路径是否属于无需鉴权的白名单。
     *
     * @param path 请求路径
     * @return true 表示无需鉴权
     */
    private boolean isAlwaysAllowed(String path) {
        return path.startsWith("/api/" + CORE_VERSION + "/static/")
            || path.equals("/api/" + CORE_VERSION + "/security/auth/token/jwt/apply")
            || path.equals("/api/" + CORE_VERSION + "/security/auth/token/jwt/refresh")
            || path.equals("/api/" + CORE_VERSION + "/security/auth/totp/validate")
            || path.startsWith("/api/" + CORE_VERSION + "/attachment/stream")
            || path.startsWith(DRIVER_STATIC_RESOURCE_PREFIX + '/');
    }

    /**
     * 判断当前认证信息是否为匿名用户。
     *
     * @param authentication 认证信息
     * @param authorities    认证信息持有的权限集合
     * @return true 表示匿名用户
     */
    private boolean isAnonymous(Authentication authentication, Set<String> authorities) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof String principalName
            && SecurityConst.AnonymousUser.isAnonymousUser(principalName)) {
            return true;
        }
        return authorities.size() == 1
            && authorities.contains(SecurityConst.AnonymousUser.Role);
    }

    @Override
    public Mono<AuthorizationResult> authorize(Mono<Authentication> authentication,
                                               AuthorizationContext object) {
        final ServerHttpRequest request = object.getExchange().getRequest();
        final String path = request.getURI().getPath();
        final HttpMethod method = request.getMethod();

        return authentication.map(auth -> {
            if (isAlwaysAllowed(path)) {
                return new AuthorizationDecision(true);
            }

            Set<String> authorities = auth.getAuthorities()
                .stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

            if (isAnonymous(auth, authorities)) {
                return new AuthorizationDecision(false);
            }

            boolean granted = authorities.stream()
                .anyMatch(authority -> matches(authority, path, method));
            return new AuthorizationDecision(granted);
        });
    }
}
