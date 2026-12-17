package run.ikaros.server.security.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.server.security.SecurityProperties;

/**
 * JwtAuthenticationFilter 单元测试.
 */
class JwtAuthenticationFilterTest {

    /** 用户信息查询服务模拟对象. */
    @Mock
    private ReactiveUserDetailsService userDetailsService;

    /** 被测的 JWT 认证过滤器. */
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    /** JWT 令牌签发与校验组件，用于生成测试令牌. */
    private JwtAuthenticationProvider jwtAuthenticationProvider;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        jwtAuthenticationProvider = new JwtAuthenticationProvider(new SecurityProperties());
        jwtAuthenticationFilter =
            new JwtAuthenticationFilter(jwtAuthenticationProvider, userDetailsService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private UserDetails buildUserDetails(String username) {
        return User.withUsername(username)
            .password("pass")
            .roles("USER")
            .build();
    }

    private MockServerWebExchange exchangeWithBearerToken(String token) {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/user/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .build();
        return MockServerWebExchange.from(request);
    }

    private WebFilterChain captureChain(AtomicBoolean chainInvoked,
                                        AtomicReference<SecurityContext> capturedContext) {
        return exchange -> {
            chainInvoked.set(true);
            return ReactiveSecurityContextHolder.getContext()
                .doOnNext(capturedContext::set)
                .then();
        };
    }

    @Test
    void accessToken_establishesAuthentication() {
        String username = "testuser";
        UserDetails userDetails = buildUserDetails(username);
        when(userDetailsService.findByUsername(username)).thenReturn(Mono.just(userDetails));
        JwtApplyResponse response = jwtAuthenticationProvider.generateJwtResp(userDetails).block();
        assertThat(response).isNotNull();

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        AtomicReference<SecurityContext> capturedContext = new AtomicReference<>();
        StepVerifier.create(jwtAuthenticationFilter.filter(
                exchangeWithBearerToken(response.getAccessToken()),
                captureChain(chainInvoked, capturedContext)))
            .verifyComplete();

        assertThat(chainInvoked).isTrue();
        assertThat(capturedContext.get()).isNotNull();
        assertThat(capturedContext.get().getAuthentication()).isNotNull();
        assertThat(capturedContext.get().getAuthentication().getName()).isEqualTo(username);
        assertThat(capturedContext.get().getAuthentication().getAuthorities())
            .extracting(GrantedAuthority::getAuthority)
            .containsExactly("ROLE_USER");
    }

    @Test
    void tempToken_doesNotEstablishAuthentication() {
        String tempToken = jwtAuthenticationProvider.generateTempToken("testuser");

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        AtomicReference<SecurityContext> capturedContext = new AtomicReference<>();
        StepVerifier.create(jwtAuthenticationFilter.filter(
                exchangeWithBearerToken(tempToken),
                captureChain(chainInvoked, capturedContext)))
            .verifyComplete();

        assertThat(chainInvoked).isTrue();
        assertThat(capturedContext.get()).isNull();
        verify(userDetailsService, never()).findByUsername(anyString());
    }

    @Test
    void refreshToken_doesNotEstablishAuthentication() {
        UserDetails userDetails = buildUserDetails("testuser");
        JwtApplyResponse response = jwtAuthenticationProvider.generateJwtResp(userDetails).block();
        assertThat(response).isNotNull();

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        AtomicReference<SecurityContext> capturedContext = new AtomicReference<>();
        StepVerifier.create(jwtAuthenticationFilter.filter(
                exchangeWithBearerToken(response.getRefreshToken()),
                captureChain(chainInvoked, capturedContext)))
            .verifyComplete();

        assertThat(chainInvoked).isTrue();
        assertThat(capturedContext.get()).isNull();
        verify(userDetailsService, never()).findByUsername(anyString());
    }

    @Test
    void noToken_passesThroughWithoutAuthentication() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/api/v1/user/me").build());

        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        AtomicReference<SecurityContext> capturedContext = new AtomicReference<>();
        StepVerifier.create(jwtAuthenticationFilter.filter(exchange,
                captureChain(chainInvoked, capturedContext)))
            .verifyComplete();

        assertThat(chainInvoked).isTrue();
        assertThat(capturedContext.get()).isNull();
        verify(userDetailsService, never()).findByUsername(anyString());
    }
}
