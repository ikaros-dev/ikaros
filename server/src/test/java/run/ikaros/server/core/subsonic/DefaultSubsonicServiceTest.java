package run.ikaros.server.core.subsonic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.core.attachment.service.AttachmentService;
import run.ikaros.server.core.episode.EpisodeService;
import run.ikaros.server.core.music.service.MusicService;
import run.ikaros.server.core.subject.service.SubjectService;
import run.ikaros.server.core.subsonic.service.impl.DefaultSubsonicService;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.repository.EpisodeListEpisodeRepository;
import run.ikaros.server.store.repository.EpisodeListRepository;
import run.ikaros.server.store.repository.SubjectRepository;
import run.ikaros.server.store.repository.UserRepository;

/**
 * DefaultSubsonicService 认证逻辑单元测试.
 * 使用 Mockito 模拟仓储与密码编码器，不依赖真实数据库.
 *
 * @author Nekoli
 */
@ExtendWith(MockitoExtension.class)
class DefaultSubsonicServiceTest {

    /**
     * 测试用户名.
     */
    private static final String USERNAME = "admin";

    /**
     * 测试用明文密码.
     */
    private static final String RAW_PASSWORD = "p@ssw0rd";

    /**
     * 测试用数据库保存的密码，带 bcrypt 编码前缀.
     */
    private static final String STORED_PASSWORD = "{bcrypt}$2a$10$storedhash";

    @Mock
    private MusicService musicService;
    @Mock
    private SubjectService subjectService;
    @Mock
    private SubjectRepository subjectRepository;
    @Mock
    private EpisodeService episodeService;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private EpisodeListRepository episodeListRepository;
    @Mock
    private EpisodeListEpisodeRepository episodeListEpisodeRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private ReactiveUserDetailsService userDetailsService;

    private DefaultSubsonicService subsonicService;

    @BeforeEach
    void setUp() {
        subsonicService = new DefaultSubsonicService(musicService, subjectService,
            subjectRepository, episodeService, attachmentService, episodeListRepository,
            episodeListEpisodeRepository, userRepository, passwordEncoder, userDetailsService);
    }

    private UserEntity buildUser() {
        UserEntity userEntity = UserEntity.builder()
            .username(USERNAME)
            .password(STORED_PASSWORD)
            .enable(true)
            .build();
        userEntity.setId(UuidV7Utils.generateUuid());
        return userEntity;
    }

    private void assertAuthFailure(Mono<SubsonicContext> result) {
        StepVerifier.create(result)
            .expectErrorSatisfies(error -> {
                assertThat(error).isInstanceOf(SubsonicAuthenticationException.class);
                assertThat(error).hasMessage(
                    SubsonicAuthenticationException.WRONG_CREDENTIALS_MESSAGE);
                assertThat(((SubsonicAuthenticationException) error).getCode())
                    .isEqualTo(SubsonicAuthenticationException.WRONG_CREDENTIALS_CODE);
            })
            .verify();
    }

    @Test
    void authenticate_emptyUsername_shouldFailWithCode40() {
        assertAuthFailure(subsonicService.authenticate("", RAW_PASSWORD, null, null, true));
        assertAuthFailure(subsonicService.authenticate(null, RAW_PASSWORD, null, null, true));
        verifyNoInteractions(userRepository);
    }

    @Test
    void authenticate_emptyPassword_shouldFailWithCode40() {
        assertAuthFailure(subsonicService.authenticate(USERNAME, " ", null, null, true));
        verifyNoInteractions(userRepository);
    }

    @Test
    void authenticate_userNotExists_shouldFailWithCode40() {
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.empty());

        assertAuthFailure(subsonicService.authenticate(USERNAME, RAW_PASSWORD, null, null, true));
    }

    @Test
    void authenticate_wrongPassword_shouldFailWithCode40() {
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(buildUser()));
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_PASSWORD)).thenReturn(false);

        assertAuthFailure(subsonicService.authenticate(USERNAME, RAW_PASSWORD, null, null, true));
    }

    @Test
    void authenticate_plainPasswordOnSecureTransport_shouldSucceed() {
        UserEntity userEntity = buildUser();
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(userEntity));
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_PASSWORD)).thenReturn(true);
        when(userDetailsService.findByUsername(USERNAME)).thenReturn(Mono.just(
            User.withUsername(USERNAME).password(STORED_PASSWORD)
                .authorities("API&&&&&&/api/v1/subject/**&&&&&&HTTP_GET").build()));

        StepVerifier.create(
                subsonicService.authenticate(USERNAME, RAW_PASSWORD, null, null, true))
            .assertNext(context -> {
                assertThat(context.isAuthenticated()).isTrue();
                assertThat(context.getUsername()).isEqualTo(USERNAME);
                assertThat(context.getUserId()).isEqualTo(userEntity.getId());
                assertThat(context.getAuthorities())
                    .containsExactly("API&&&&&&/api/v1/subject/**&&&&&&HTTP_GET");
            })
            .verifyComplete();
    }

    @Test
    void authenticate_userWithoutRole_shouldSucceedWithEmptyAuthorities() {
        UserEntity userEntity = buildUser();
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(userEntity));
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_PASSWORD)).thenReturn(true);
        when(userDetailsService.findByUsername(USERNAME)).thenReturn(Mono.just(
            User.withUsername(USERNAME).password(STORED_PASSWORD)
                .authorities(List.<GrantedAuthority>of()).build()));

        StepVerifier.create(
                subsonicService.authenticate(USERNAME, RAW_PASSWORD, null, null, true))
            .assertNext(context -> {
                assertThat(context.isAuthenticated()).isTrue();
                assertThat(context.getAuthorities()).isEmpty();
            })
            .verifyComplete();
    }

    @Test
    void authenticate_plainPasswordOnInsecureTransport_shouldFail() {
        assertAuthFailure(subsonicService.authenticate(USERNAME, RAW_PASSWORD, null, null, false));
        verifyNoInteractions(userRepository);
    }

    @Test
    void authenticate_encPasswordOnSecureTransport_shouldSucceed() {
        UserEntity userEntity = buildUser();
        String encPassword = "enc:" + HexFormat.of()
            .formatHex(RAW_PASSWORD.getBytes(StandardCharsets.UTF_8));
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(USERNAME, true, false))
            .thenReturn(Mono.just(userEntity));
        when(passwordEncoder.matches(RAW_PASSWORD, STORED_PASSWORD)).thenReturn(true);
        when(userDetailsService.findByUsername(USERNAME)).thenReturn(Mono.just(
            User.withUsername(USERNAME).password(STORED_PASSWORD)
                .authorities(List.<GrantedAuthority>of()).build()));

        StepVerifier.create(
                subsonicService.authenticate(USERNAME, encPassword, null, null, true))
            .assertNext(context -> assertThat(context.getUsername()).isEqualTo(USERNAME))
            .verifyComplete();
    }

    @Test
    void authenticate_malformedEncPassword_shouldFail() {
        assertAuthFailure(subsonicService.authenticate(USERNAME, "enc:zz", null, null, true));
        verifyNoInteractions(userRepository);
    }

    @Test
    void authenticate_tokenAndSalt_shouldBeRejected() {
        // token/salt 方式无法用 bcrypt 存量密码校验，即使同时提交了 p 也必须拒绝
        assertAuthFailure(
            subsonicService.authenticate(USERNAME, null, "token", "salt", true));
        assertAuthFailure(
            subsonicService.authenticate(USERNAME, RAW_PASSWORD, "token", "salt", true));
        verifyNoInteractions(userRepository);
    }
}
