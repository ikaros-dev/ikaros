package run.ikaros.server.security.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import java.util.Date;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.test.StepVerifier;
import run.ikaros.api.infra.exception.security.InvalidTokenException;
import run.ikaros.server.security.SecurityProperties;

/**
 * JwtAuthenticationProvider 单元测试.
 */
class JwtAuthenticationProviderTest {

    /** 一天的毫秒数，用于断言令牌有效期. */
    private static final long DAY_MILLISECONDS = 24L * 60 * 60 * 1000;

    /** 被测的 JWT 令牌签发与校验组件. */
    private JwtAuthenticationProvider jwtAuthenticationProvider;

    @BeforeEach
    void setUp() {
        SecurityProperties securityProperties = new SecurityProperties();
        securityProperties.getExpiry().setAccessTokenDay(3);
        securityProperties.getExpiry().setRefreshTokenMonth(3);
        jwtAuthenticationProvider = new JwtAuthenticationProvider(securityProperties);
    }

    private UserDetails buildUserDetails(String username) {
        return User.withUsername(username)
            .password("pass")
            .roles("USER")
            .build();
    }

    @Test
    void generateJwtResp_purposeOfAccessAndRefresh() {
        JwtApplyResponse response =
            jwtAuthenticationProvider.generateJwtResp(buildUserDetails("testuser")).block();
        assertThat(response).isNotNull();
        assertThat(response.getUsername()).isEqualTo("testuser");
        assertThat(response.getAccessToken()).isNotBlank();
        assertThat(response.getRefreshToken()).isNotBlank();
        assertThat(response.getAccessToken()).isNotEqualTo(response.getRefreshToken());
        assertThat(jwtAuthenticationProvider.extractClaims(response.getAccessToken())
            .get("purpose", String.class)).isEqualTo("access");
        assertThat(jwtAuthenticationProvider.extractClaims(response.getRefreshToken())
            .get("purpose", String.class)).isEqualTo("refresh");
        assertThat(jwtAuthenticationProvider.validateToken(response.getAccessToken(),
            JwtTokenPurpose.ACCESS)).isTrue();
        assertThat(jwtAuthenticationProvider.validateToken(response.getRefreshToken(),
            JwtTokenPurpose.REFRESH)).isTrue();
        assertThat(jwtAuthenticationProvider.validateToken(response.getRefreshToken(),
            JwtTokenPurpose.ACCESS)).isFalse();
        assertThat(jwtAuthenticationProvider.validateToken(response.getAccessToken(),
            JwtTokenPurpose.REFRESH)).isFalse();
        assertThat(jwtAuthenticationProvider.validateToken(response.getAccessToken(),
            JwtTokenPurpose.TOTP)).isFalse();
    }

    @Test
    void generateTempToken_purposeIsTotp() {
        String tempToken = jwtAuthenticationProvider.generateTempToken("testuser");
        assertThat(tempToken).isNotBlank();
        Claims claims = jwtAuthenticationProvider.extractClaims(tempToken);
        assertThat(claims.get("purpose", String.class)).isEqualTo("totp");
        assertThat(claims.getSubject()).isEqualTo("testuser");
        long remainMilliseconds = claims.getExpiration().getTime() - System.currentTimeMillis();
        assertThat(remainMilliseconds).isPositive()
            .isLessThanOrEqualTo(5L * 60 * 1000);
        assertThat(jwtAuthenticationProvider.validateToken(tempToken, JwtTokenPurpose.TOTP))
            .isTrue();
        assertThat(jwtAuthenticationProvider.validateToken(tempToken, JwtTokenPurpose.ACCESS))
            .isFalse();
        assertThat(jwtAuthenticationProvider.validateToken(tempToken, JwtTokenPurpose.REFRESH))
            .isFalse();
        assertThat(jwtAuthenticationProvider.tempTokenUsername(tempToken)).isEqualTo("testuser");
    }

    @Test
    void validateToken_invalidString() {
        assertThat(jwtAuthenticationProvider.validateToken("invalid-token",
            JwtTokenPurpose.ACCESS)).isFalse();
        assertThat(jwtAuthenticationProvider.validateToken(null, JwtTokenPurpose.ACCESS)).isFalse();
        assertThat(jwtAuthenticationProvider.validateToken(
            jwtAuthenticationProvider.generateTempToken("testuser"), null)).isFalse();
    }

    @Test
    void validateToken_expired() {
        for (JwtTokenPurpose purpose : JwtTokenPurpose.values()) {
            String expiredToken =
                jwtAuthenticationProvider.generateToken("testuser", -1000L, purpose);
            assertThat(jwtAuthenticationProvider.validateToken(expiredToken, purpose))
                .as("过期令牌应无效: %s", purpose)
                .isFalse();
        }
    }

    @Test
    void validateToken_tokenWithoutPurposeRejected() {
        String secretKey =
            (String) ReflectionTestUtils.getField(jwtAuthenticationProvider, "secretKey");
        assertThat(secretKey).isNotNull();
        // 构造历史版本签发的、不带 purpose 声明的令牌
        String legacyToken = Jwts.builder()
            .setSubject("testuser")
            .setExpiration(new Date(System.currentTimeMillis() + 60_000L))
            .signWith(SignatureAlgorithm.HS512, secretKey)
            .compact();
        assertThat(jwtAuthenticationProvider.validateToken(legacyToken, JwtTokenPurpose.ACCESS))
            .isFalse();
        assertThatThrownBy(() -> jwtAuthenticationProvider.extractUsername(legacyToken,
            JwtTokenPurpose.ACCESS)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void extractUsername_byPurpose() {
        JwtApplyResponse response =
            jwtAuthenticationProvider.generateJwtResp(buildUserDetails("testuser")).block();
        assertThat(response).isNotNull();
        assertThat(jwtAuthenticationProvider.extractUsername(response.getAccessToken(),
            JwtTokenPurpose.ACCESS)).isEqualTo("testuser");
        assertThatThrownBy(() -> jwtAuthenticationProvider.extractUsername(
            response.getRefreshToken(), JwtTokenPurpose.ACCESS))
            .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tempTokenUsername_onlyAcceptsTotpToken() {
        JwtApplyResponse response =
            jwtAuthenticationProvider.generateJwtResp(buildUserDetails("testuser")).block();
        assertThat(response).isNotNull();
        assertThatThrownBy(() -> jwtAuthenticationProvider.tempTokenUsername(
            response.getAccessToken())).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> jwtAuthenticationProvider.tempTokenUsername(
            response.getRefreshToken())).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> jwtAuthenticationProvider.tempTokenUsername("invalid-token"))
            .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void refreshToken_acceptsRefreshTokenAndReturnsAccessToken() {
        JwtApplyResponse response =
            jwtAuthenticationProvider.generateJwtResp(buildUserDetails("testuser")).block();
        assertThat(response).isNotNull();
        StepVerifier.create(jwtAuthenticationProvider.refreshToken(response.getRefreshToken()))
            .assertNext(newAccessToken -> {
                assertThat(newAccessToken).isNotBlank();
                assertThat(jwtAuthenticationProvider.validateToken(newAccessToken,
                    JwtTokenPurpose.ACCESS)).isTrue();
                assertThat(jwtAuthenticationProvider.validateToken(newAccessToken,
                    JwtTokenPurpose.REFRESH)).isFalse();
                assertThat(jwtAuthenticationProvider.extractUsername(newAccessToken,
                    JwtTokenPurpose.ACCESS)).isEqualTo("testuser");
            })
            .verifyComplete();
    }

    @Test
    void refreshToken_expiryComputedFromPropertiesOnFreshProvider() {
        // 不经过 generateJwtResp，模拟应用重启后首次调用刷新接口
        String refreshToken = jwtAuthenticationProvider.generateToken("testuser",
            10 * DAY_MILLISECONDS, JwtTokenPurpose.REFRESH);
        String newAccessToken = jwtAuthenticationProvider.refreshToken(refreshToken).block();
        assertThat(newAccessToken).isNotNull();
        Claims claims = jwtAuthenticationProvider.extractClaims(newAccessToken);
        long remainMilliseconds = claims.getExpiration().getTime() - System.currentTimeMillis();
        // access 默认有效期 3 天，旧实现使用成员字段会得到 0，此处断言大于 2 天
        assertThat(remainMilliseconds).isGreaterThan(2 * DAY_MILLISECONDS);
    }

    @Test
    void refreshToken_rejectsAccessAndTotpTokens() {
        JwtApplyResponse response =
            jwtAuthenticationProvider.generateJwtResp(buildUserDetails("testuser")).block();
        assertThat(response).isNotNull();
        StepVerifier.create(jwtAuthenticationProvider.refreshToken(response.getAccessToken()))
            .expectError(InvalidTokenException.class)
            .verify();
        StepVerifier.create(jwtAuthenticationProvider.refreshToken(
                jwtAuthenticationProvider.generateTempToken("testuser")))
            .expectError(InvalidTokenException.class)
            .verify();
    }

    @Test
    void refreshToken_invalid() {
        StepVerifier.create(jwtAuthenticationProvider.refreshToken("invalid-token"))
            .expectError(InvalidTokenException.class)
            .verify();
    }
}
