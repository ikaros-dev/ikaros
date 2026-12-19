package run.ikaros.server.security.authorization;

import java.util.Collection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * 权限字符串匹配工具.
 * 按权限字符串中的类型、目标与动作判断是否允许访问指定路径与 HTTP 方法，
 * 供核心 API 与 Subsonic 等使用独立认证链路的接口复用同一套权限语义.
 */
@Slf4j
public final class AuthorityMatcher {

    private AuthorityMatcher() {
    }

    /**
     * 判断权限目标是否命中请求路径，目标以 "/**" 结尾时按路径段精确匹配.
     *
     * @param target 权限目标，形如 "/api/v1/user/**" 或者 "/api/v1/user"
     * @param path   请求路径
     * @return true 表示命中
     */
    private static boolean authTarget(String target, String path) {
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
     * 判断权限动作是否命中 HTTP 方法，"*" 与 "HTTP_**" 表示全部方法.
     *
     * @param author 权限动作，形如 "HTTP_GET"
     * @param method 请求的 HTTP 方法
     * @return true 表示命中
     */
    private static boolean authMethod(String author, HttpMethod method) {
        if (Authorization.Authority.ALL.equals(author)
            || Authorization.Authority.HTTP_ALL.equals(author)) {
            return true;
        }
        return author.equals("HTTP_" + method.name());
    }

    /**
     * 判断单条权限是否允许当前请求，权限字符串格式为 类型 + 分隔符 + 目标 + 分隔符 + 动作.
     *
     * @param authority 权限字符串
     * @param path      请求路径
     * @param method    请求的 HTTP 方法
     * @return true 表示允许
     */
    public static boolean matches(String authority, String path, HttpMethod method) {
        if (authority == null || path == null || method == null) {
            return false;
        }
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
     * 判断权限集合中是否存在允许当前请求的权限.
     *
     * @param authorities 权限字符串集合
     * @param path        请求路径
     * @param method      请求的 HTTP 方法
     * @return true 表示存在允许的权限
     */
    public static boolean anyMatches(Collection<String> authorities, String path,
                                     HttpMethod method) {
        return authorities != null
            && authorities.stream().anyMatch(authority -> matches(authority, path, method));
    }

    /**
     * 判断权限集合中是否包含 MASTER 全权限.
     *
     * @param authorities 权限字符串集合
     * @return true 表示包含 MASTER 全权限
     */
    public static boolean isMaster(Collection<String> authorities) {
        return authorities != null
            && authorities.stream().anyMatch(MasterAuthorityChecker::isMasterAuthority);
    }

    /**
     * 判断权限集合中是否有任意一条权限覆盖指定的权限目标与 HTTP 方法.
     * 目标允许以 "/**" 结尾，此时按路径段前缀精确匹配，不会命中相似前缀的其它路径.
     *
     * @param authorities    权限字符串集合
     * @param requiredTarget 所需的权限目标，如 "/api/v1/subject/**"
     * @param method         请求的 HTTP 方法
     * @return true 表示满足所需权限
     */
    public static boolean anyTargetMatches(Collection<String> authorities,
                                           String requiredTarget, HttpMethod method) {
        return anyMatches(authorities, requiredTarget, method);
    }
}
