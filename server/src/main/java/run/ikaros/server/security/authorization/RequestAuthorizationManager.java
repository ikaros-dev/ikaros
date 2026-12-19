package run.ikaros.server.security.authorization;

import static run.ikaros.api.constant.OpenApiConst.CORE_VERSION;
import static run.ikaros.api.core.attachment.AttachmentConst.DRIVER_STATIC_RESOURCE_PREFIX;

import java.util.Set;
import java.util.stream.Collectors;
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

/**
 * 请求鉴权管理器，按登录用户持有的权限精确匹配请求路径与 HTTP 方法，默认拒绝。
 */
public class RequestAuthorizationManager
    implements ReactiveAuthorizationManager<AuthorizationContext> {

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

            boolean granted = AuthorityMatcher.anyMatches(authorities, path, method);
            return new AuthorizationDecision(granted);
        });
    }
}
