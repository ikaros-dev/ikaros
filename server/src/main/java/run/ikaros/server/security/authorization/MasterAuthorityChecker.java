package run.ikaros.server.security.authorization;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * MASTER 权限判定工具，用于在接口层判断当前登录用户是否拥有 MASTER 全权限。
 */
public final class MasterAuthorityChecker {

    private MasterAuthorityChecker() {
    }

    /**
     * 判断认证信息是否持有 MASTER 权限，即 ALL + 全部目标 + 全部动作。
     *
     * @param authentication 认证信息，可以为 null
     * @return true 表示拥有 MASTER 权限
     */
    public static boolean isMaster(Authentication authentication) {
        if (authentication == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .anyMatch(MasterAuthorityChecker::isMasterAuthority);
    }

    /**
     * 判断单条权限字符串是否等价于 MASTER 权限。
     *
     * @param authority 权限字符串，格式为 类型 + 分隔符 + 目标 + 分隔符 + 动作
     * @return true 表示等价于 MASTER 权限
     */
    static boolean isMasterAuthority(String authority) {
        if (authority == null) {
            return false;
        }
        String[] split = authority.split(SecurityConst.AUTHORITY_DIVIDE);
        if (split.length != 3) {
            return false;
        }
        try {
            return AuthorityType.ALL.equals(AuthorityType.valueOf(split[0]))
                && Authorization.Target.ALL.equals(split[1])
                && Authorization.Authority.ALL.equals(split[2]);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 获取当前登录认证信息，未登录时以异常结束响应式流。
     *
     * @return 当前登录认证信息
     */
    public static Mono<Authentication> currentAuthentication() {
        return ReactiveSecurityContextHolder.getContext()
            .switchIfEmpty(Mono.error(
                new AuthenticationCredentialsNotFoundException("Not found, please login")))
            .map(SecurityContext::getAuthentication)
            .switchIfEmpty(Mono.error(
                new AuthenticationCredentialsNotFoundException("Not found, please login")));
    }
}
