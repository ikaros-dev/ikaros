package run.ikaros.server.security.authentication.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.ikaros.api.infra.exception.security.InvalidTokenException;
import run.ikaros.api.infra.utils.StringUtils;
import run.ikaros.server.security.SecurityProperties;

/**
 * JWT 令牌签发与校验组件.
 *
 * <p>签发访问令牌、刷新令牌与 TOTP 二步验证临时令牌，并通过自定义声明 purpose 区分令牌用途；
 * 校验时调用方必须显式指定期望用途，避免临时令牌或刷新令牌被当作完整访问凭证使用。
 */
@Slf4j
@Component
public class JwtAuthenticationProvider {

    /** JWT 自定义声明名，用于记录令牌用途. */
    private static final String PURPOSE_CLAIM = "purpose";

    /** 一天的毫秒数，用于换算令牌有效期. */
    private static final long DAY_MILLISECONDS = 24L * 60 * 60 * 1000;

    /** TOTP 二步验证临时令牌的有效期，固定为 5 分钟. */
    private static final long TEMP_TOKEN_EXPIRY_MILLISECONDS = 5L * 60 * 1000;

    /** 安全配置属性，提供访问令牌与刷新令牌的有效期. */
    private final SecurityProperties securityProperties;

    /** JWT 签名密钥，应用启动时随机生成. */
    private final String secretKey;

    /**
     * 构造实例.
     *
     * @param securityProperties 安全配置属性
     */
    public JwtAuthenticationProvider(SecurityProperties securityProperties) {
        this.securityProperties = securityProperties;
        secretKey = Base64.getEncoder().encodeToString(
            StringUtils.generateRandomStr(512).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发一对访问令牌与刷新令牌，并转换为 {@link JwtApplyResponse}.
     *
     * @param userDetails 用户信息
     * @return 包含访问令牌与刷新令牌的响应
     */
    public Mono<JwtApplyResponse> generateJwtResp(UserDetails userDetails) {
        String username = userDetails.getUsername();
        String accessToken = generateToken(username, accessTokenExpiryMilliseconds(),
            JwtTokenPurpose.ACCESS);
        String refreshToken = generateToken(username, refreshTokenExpiryMilliseconds(),
            JwtTokenPurpose.REFRESH);
        return Mono.just(JwtApplyResponse.builder()
            .username(username)
            .accessToken(accessToken)
            .refreshToken(refreshToken)
            .build());
    }

    /**
     * 生成 TOTP 二步验证临时令牌，5 分钟内有效且仅可用于 TOTP 验证接口.
     *
     * @param username 用户名
     * @return 用途为 totp 的临时令牌
     */
    public String generateTempToken(String username) {
        return generateToken(username, TEMP_TOKEN_EXPIRY_MILLISECONDS, JwtTokenPurpose.TOTP);
    }

    /**
     * 校验令牌是否为指定用途的有效令牌.
     *
     * @param token 待校验的令牌
     * @param expectedPurpose 期望的令牌用途
     * @return 签名、有效期与用途均合法时返回 true，否则返回 false
     */
    public boolean validateToken(String token, JwtTokenPurpose expectedPurpose) {
        if (token == null || expectedPurpose == null) {
            return false;
        }
        try {
            Claims claims = extractClaims(token);
            String purposeClaim = claims.get(PURPOSE_CLAIM, String.class);
            return expectedPurpose == JwtTokenPurpose.fromClaimValue(purposeClaim);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 校验令牌用途并提取用户名.
     *
     * @param token 待解析的令牌
     * @param expectedPurpose 期望的令牌用途
     * @return 令牌中的用户名
     * @throws InvalidTokenException 令牌无效、过期或用途不符时抛出
     */
    public String extractUsername(String token, JwtTokenPurpose expectedPurpose) {
        return extractClaimsByPurpose(token, expectedPurpose).getSubject();
    }

    /**
     * 校验临时令牌用途并提取用户名，仅接受用途为 totp 的令牌.
     *
     * @param tempToken TOTP 二步验证临时令牌
     * @return 令牌中的用户名
     * @throws InvalidTokenException 令牌无效、过期或用途不是 totp 时抛出
     */
    public String tempTokenUsername(String tempToken) {
        return extractClaimsByPurpose(tempToken, JwtTokenPurpose.TOTP).getSubject();
    }

    /**
     * 使用刷新令牌换取新的访问令牌，仅接受用途为 refresh 的令牌.
     *
     * @param refreshToken 刷新令牌
     * @return 用途为 access 的新访问令牌
     */
    public Mono<String> refreshToken(String refreshToken) {
        Claims claims;
        try {
            claims = extractClaimsByPurpose(refreshToken, JwtTokenPurpose.REFRESH);
        } catch (InvalidTokenException e) {
            return Mono.error(e);
        }
        String newAccessToken = generateToken(claims.getSubject(),
            accessTokenExpiryMilliseconds(), JwtTokenPurpose.ACCESS);
        return Mono.just(newAccessToken);
    }

    /**
     * 生成指定用途与有效期的令牌，默认可见性便于同包测试构造指定过期时间的令牌.
     *
     * @param username 用户名
     * @param milliseconds 有效期毫秒数，可为负数以构造过期令牌
     * @param purpose 令牌用途
     * @return 签名后的 JWT 字符串
     */
    String generateToken(String username, long milliseconds, JwtTokenPurpose purpose) {
        return Jwts.builder()
            .setSubject(username)
            .claim(PURPOSE_CLAIM, purpose.getClaimValue())
            .setExpiration(new Date(System.currentTimeMillis() + milliseconds))
            .signWith(SignatureAlgorithm.HS512, secretKey)
            .compact();
    }

    /**
     * 解析令牌并校验其用途.
     *
     * @param token 待解析的令牌
     * @param expectedPurpose 期望的令牌用途
     * @return 令牌声明
     * @throws InvalidTokenException 令牌无效、过期或用途不符时抛出
     */
    private Claims extractClaimsByPurpose(String token, JwtTokenPurpose expectedPurpose) {
        Claims claims;
        try {
            claims = extractClaims(token);
        } catch (Exception e) {
            throw new InvalidTokenException("Invalid or expired token.", e);
        }
        String purposeClaim = claims.get(PURPOSE_CLAIM, String.class);
        if (JwtTokenPurpose.fromClaimValue(purposeClaim) != expectedPurpose) {
            throw new InvalidTokenException("Token purpose mismatch.");
        }
        return claims;
    }

    /**
     * 访问令牌有效期毫秒数，按安全配置实时计算.
     *
     * @return 访问令牌有效期毫秒数
     */
    private long accessTokenExpiryMilliseconds() {
        Integer accessTokenDay = securityProperties.getExpiry().getAccessTokenDay();
        return (long) accessTokenDay * DAY_MILLISECONDS;
    }

    /**
     * 刷新令牌有效期毫秒数，按安全配置实时计算.
     *
     * @return 刷新令牌有效期毫秒数
     */
    private long refreshTokenExpiryMilliseconds() {
        Integer refreshTokenMonth = securityProperties.getExpiry().getRefreshTokenMonth();
        return (long) refreshTokenMonth * 30L * DAY_MILLISECONDS;
    }

    /**
     * 解析令牌声明，不校验令牌用途.
     *
     * @param token 待解析的令牌
     * @return 令牌声明
     */
    public Claims extractClaims(String token) {
        return Jwts.parser()
            .setSigningKey(secretKey)
            .build()
            .parseClaimsJws(token)
            .getBody();
    }
}
