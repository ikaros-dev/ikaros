package run.ikaros.server.security.authentication.totp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebHandler;
import reactor.core.publisher.Mono;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.config.GlobalExceptionHandlerConfig;
import run.ikaros.server.security.authentication.jwt.JwtAuthenticationProvider;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.entity.UserTotpEntity;
import run.ikaros.server.store.repository.UserRepository;
import run.ikaros.server.store.repository.UserTotpRepository;

/**
 * TOTP 接口凭据校验与重绑定限制的接口级单元测试.
 */
class TotpEndpointTest {

    private static final String USERNAME = "tomoki";
    private static final String CURRENT_PASSWORD = "CurrentPass123";
    private static final String BCRYPT_PREFIX = "{bcrypt}";

    private TotpService totpService;
    private UserTotpRepository userTotpRepository;
    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private WebTestClient webTestClient;
    private UUID userId;
    private UUID totpId;
    private UserTotpEntity totpEntity;

    @BeforeEach
    void setUp() {
        totpService = mock(TotpService.class);
        userTotpRepository = mock(UserTotpRepository.class);
        userRepository = mock(UserRepository.class);
        passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        userId = UuidV7Utils.generateUuid();
        totpId = UuidV7Utils.generateUuid();
        totpEntity = new UserTotpEntity();
        totpEntity.setId(totpId);
        totpEntity.setUserId(userId);
        totpEntity.setSecret("OLDSECRET");
        totpEntity.setEnabled(true);

        UserEntity userEntity = UserEntity.builder()
            .username(USERNAME)
            .password(passwordEncoder.encode(CURRENT_PASSWORD))
            .enable(true)
            .build();
        userEntity.setId(userId);
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(userEntity));
        when(userTotpRepository.findByUserId(userId)).thenReturn(Mono.just(totpEntity));

        TotpEndpoint endpoint = new TotpEndpoint(totpService, userTotpRepository,
            mock(JwtAuthenticationProvider.class),
            mock(ReactiveUserDetailsService.class), userRepository, passwordEncoder);
        WebHandler routerHandler = RouterFunctions.toWebHandler(endpoint.endpoint());
        WebFilter exceptionHandler = new GlobalExceptionHandlerConfig();
        UserDetails userDetails = User.withUsername(USERNAME)
            .password("unused")
            .roles("MASTER")
            .build();
        Authentication authentication = new UsernamePasswordAuthenticationToken(
            userDetails, null, userDetails.getAuthorities());
        webTestClient = WebTestClient.bindToWebHandler(exchange ->
            exceptionHandler.filter(exchange, routerHandler::handle)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication)))
            .build();
    }

    @Test
    void disable_withWrongPassword_shouldBeForbiddenAndKeepTotp() {
        disableRequest()
            .bodyValue(TotpDisableParam.builder().password("wrong").build())
            .exchange()
            .expectStatus().isForbidden()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("PasswordNotMatchingException"));
        verify(userTotpRepository, never()).deleteById(any(UUID.class));
        assertThat(totpEntity.getEnabled()).isTrue();
    }

    @Test
    void disable_withMissingOrBlankPassword_shouldBeBadRequestAndKeepTotp() {
        disableRequest()
            .exchange()
            .expectStatus().isBadRequest();
        disableRequest()
            .bodyValue(TotpDisableParam.builder().password("   ").build())
            .exchange()
            .expectStatus().isBadRequest();
        verify(userTotpRepository, never()).deleteById(any(UUID.class));
    }

    @Test
    void disable_shouldIgnorePasswordInQuery() {
        webTestClient.post()
            .uri(uriBuilder -> uriBuilder.path("/security/auth/totp/disable")
                .queryParam("password", CURRENT_PASSWORD).build())
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(new TotpDisableParam())
            .exchange()
            .expectStatus().isBadRequest();
        verify(userTotpRepository, never()).deleteById(any(UUID.class));
    }

    @Test
    void disable_withCorrectPassword_shouldDeleteTotp() {
        when(userTotpRepository.deleteById(totpId)).thenReturn(Mono.empty());

        disableRequest()
            .bodyValue(TotpDisableParam.builder().password(CURRENT_PASSWORD).build())
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).isEqualTo("TOTP disabled"));
        verify(userTotpRepository).deleteById(totpId);
    }

    @Test
    void disable_withLegacyPasswordHashWithoutPrefix_shouldDeleteTotp() {
        UserEntity legacyUser = UserEntity.builder()
            .username(USERNAME)
            .password(passwordEncoder.encode(CURRENT_PASSWORD).substring(BCRYPT_PREFIX.length()))
            .enable(true)
            .build();
        legacyUser.setId(userId);
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(legacyUser));
        when(userTotpRepository.deleteById(totpId)).thenReturn(Mono.empty());

        disableRequest()
            .bodyValue(TotpDisableParam.builder().password(CURRENT_PASSWORD).build())
            .exchange()
            .expectStatus().isOk();
        verify(userTotpRepository).deleteById(totpId);
    }

    @Test
    void setup_whenTotpEnabled_shouldBeBadRequestAndKeepExistingTotp() {
        webTestClient.post()
            .uri("/security/auth/totp/setup")
            .exchange()
            .expectStatus().isBadRequest()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("TOTP is already enabled"));
        verify(totpService, never()).generateSecret();
        verify(totpService, never()).generateOtpAuthUri(anyString(), anyString());
        verify(userTotpRepository, never()).save(any(UserTotpEntity.class));
        assertThat(totpEntity.getSecret()).isEqualTo("OLDSECRET");
        assertThat(totpEntity.getEnabled()).isTrue();
    }

    @Test
    void setup_whenTotpDisabled_shouldReplaceSecret() {
        totpEntity.setEnabled(false);
        when(totpService.generateSecret()).thenReturn("NEWSECRET");
        when(totpService.generateOtpAuthUri(USERNAME, "NEWSECRET"))
            .thenReturn("otpauth://totp/Ikaros:tomoki?secret=NEWSECRET");
        when(userTotpRepository.save(totpEntity)).thenReturn(Mono.just(totpEntity));

        webTestClient.post()
            .uri("/security/auth/totp/setup")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body)
                .contains("\"secret\":\"NEWSECRET\"")
                .contains("otpauth://totp/Ikaros:tomoki?secret=NEWSECRET"));
        verify(userTotpRepository).save(totpEntity);
        assertThat(totpEntity.getSecret()).isEqualTo("NEWSECRET");
        assertThat(totpEntity.getEnabled()).isFalse();
    }

    private WebTestClient.RequestBodySpec disableRequest() {
        return webTestClient.post()
            .uri("/security/auth/totp/disable")
            .contentType(MediaType.APPLICATION_JSON);
    }
}
