package run.ikaros.server.security.authentication.jwt;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * JWT 认证过滤器.
 *
 * <p>仅接受用途为 access 的令牌建立认证上下文；刷新令牌与 TOTP 二步验证临时令牌
 * 即使签名有效也不会被当作已认证会话。
 */
@Slf4j
@Component
public class JwtAuthenticationFilter implements WebFilter {
    /** JWT 令牌签发与校验组件. */
    private final JwtAuthenticationProvider jwtAuthenticationProvider;
    /** 用户信息查询服务. */
    private final ReactiveUserDetailsService userDetailsService;

    /**
     * 构造实例.
     *
     * @param jwtAuthenticationProvider JWT 令牌签发与校验组件
     * @param userDetailsService 用户信息查询服务
     */
    public JwtAuthenticationFilter(JwtAuthenticationProvider jwtAuthenticationProvider,
                                   ReactiveUserDetailsService userDetailsService
    ) {
        this.jwtAuthenticationProvider = jwtAuthenticationProvider;
        this.userDetailsService = userDetailsService;
    }


    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String token =
            extractToken(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        if (token != null
            && jwtAuthenticationProvider.validateToken(token, JwtTokenPurpose.ACCESS)) {
            String username = jwtAuthenticationProvider.extractUsername(token,
                JwtTokenPurpose.ACCESS);
            return userDetailsService.findByUsername(username)
                .map(userDetails -> new UsernamePasswordAuthenticationToken(
                    userDetails, null, userDetails.getAuthorities()))
                .map(authenticationToken -> {
                    SecurityContextHolder.getContext().setAuthentication(authenticationToken);
                    return authenticationToken;
                })
                .map(ReactiveSecurityContextHolder::withAuthentication)
                .flatMap(context -> chain.filter(exchange).contextWrite(context));
        }
        return chain.filter(exchange);
    }

    /**
     * 从 Authorization 请求头中提取 Bearer 令牌.
     *
     * @param bearerToken Authorization 请求头原始值
     * @return 令牌字符串，格式不符时返回 null
     */
    private String extractToken(String bearerToken) {
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
