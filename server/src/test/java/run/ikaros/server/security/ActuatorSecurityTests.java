package run.ikaros.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.test.StepVerifier;
import run.ikaros.server.config.IkarosTestcontainersConfiguration;
import run.ikaros.server.security.authentication.jwt.JwtApplyResponse;
import run.ikaros.server.security.authentication.jwt.JwtAuthenticationProvider;

/**
 * Actuator 安全链接口级测试.
 *
 * <p>覆盖匿名访问管理端点返回 401、登录用户可读取 info 与 health、不同 Accept 类型下匿名仍被拒绝。
 *
 * <p>依赖 Testcontainers 启动临时 PostgreSQL，需要本机具备 Docker 才能运行。
 *
 * <p>测试环境不提供 Redis，关闭 Redis 健康检查，避免 /actuator/health 因依赖未启动而返回 503。
 */
@SpringBootTest(properties = "management.health.redis.enabled=false")
@Testcontainers
@Import(IkarosTestcontainersConfiguration.class)
@AutoConfigureWebTestClient
class ActuatorSecurityTests {

    /** Authorization 请求头前缀. */
    private static final String BEARER_PREFIX = "Bearer ";

    /** 测试用 WebTestClient. */
    @Autowired
    WebTestClient webClient;
    /** MASTER 初始化器，用于准备管理员账号. */
    @Autowired
    MasterInitializer masterInitializer;
    /** 安全配置属性，用于读取 MASTER 用户名. */
    @Autowired
    SecurityProperties securityProperties;
    /** JWT 签发组件，用于为测试生成访问令牌. */
    @Autowired
    JwtAuthenticationProvider jwtAuthenticationProvider;
    /** 用户信息查询服务. */
    @Autowired
    ReactiveUserDetailsService userDetailsService;

    /** 用于请求管理端点的访问令牌. */
    String accessToken;

    @BeforeEach
    void setUp() {
        StepVerifier.create(masterInitializer.initialize()).verifyComplete();
        String username = securityProperties.getInitializer().getMasterUsername();
        JwtApplyResponse response = userDetailsService.findByUsername(username)
            .flatMap(jwtAuthenticationProvider::generateJwtResp)
            .block();
        assertThat(response).isNotNull();
        assertThat(response.getAccessToken()).isNotBlank();
        accessToken = response.getAccessToken();
    }

    @Test
    void anonymousAccessInfoShouldUnauthorized() {
        webClient.get().uri("/actuator/info")
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void anonymousAccessManagementEndpointWithAnyAcceptShouldUnauthorized() {
        for (MediaType mediaType : List.of(MediaType.APPLICATION_JSON,
            MediaType.TEXT_HTML, MediaType.ALL)) {
            webClient.get().uri("/actuator/loggers")
                .accept(mediaType)
                .exchange()
                .expectStatus().isUnauthorized();
        }
    }

    @Test
    void authenticatedUserCanReadInfo() {
        webClient.get().uri("/actuator/info")
            .header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + accessToken)
            .exchange()
            .expectStatus().isOk();
    }

    @Test
    void authenticatedUserCanReadHealth() {
        webClient.get().uri("/actuator/health")
            .header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + accessToken)
            .exchange()
            .expectStatus().isOk();
    }
}