package run.ikaros.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import run.ikaros.api.infra.properties.IkarosProperties;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.core.role.RoleService;
import run.ikaros.server.core.user.User;
import run.ikaros.server.core.user.UserService;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.repository.UserRoleRepository;

class MasterInitializerTest {

    @TempDir
    Path workDir;

    private SecurityProperties securityProperties;
    private IkarosProperties ikarosProperties;
    private UserService userService;
    private RoleService roleService;
    private UserRoleRepository userRoleRepository;
    private MasterInitializer masterInitializer;

    @BeforeEach
    void setUp() {
        securityProperties = new SecurityProperties();
        ikarosProperties = new IkarosProperties();
        ikarosProperties.setWorkDir(workDir);
        userService = mock(UserService.class);
        roleService = mock(RoleService.class);
        userRoleRepository = mock(UserRoleRepository.class);
        masterInitializer = new MasterInitializer(
            securityProperties, ikarosProperties, userService, roleService, userRoleRepository);
    }

    @Test
    void initialize_disabled_returnsEmpty() {
        securityProperties.getInitializer().setDisabled(true);

        StepVerifier.create(masterInitializer.initialize())
            .verifyComplete();

        verify(userService, never()).getUserByUsername(anyString());
    }

    @Test
    void initialize_existingMaster_skips() {
        securityProperties.getInitializer().setDisabled(false);

        UserEntity userEntity = UserEntity.builder()
            .username("tomoki")
            .password("password")
            .nickname("test")
            .enable(true)
            .build();
        userEntity.setId(UuidV7Utils.generateUuid());

        when(userService.getUserByUsername("tomoki"))
            .thenReturn(Mono.just(new User(userEntity)));

        StepVerifier.create(masterInitializer.initialize())
            .verifyComplete();

        verify(userService).getUserByUsername("tomoki");
        verify(roleService, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void initialize_concurrentCallsShareSingleInitialization() {
        securityProperties.getInitializer().setDisabled(false);
        AtomicInteger queryCount = new AtomicInteger();
        Sinks.One<User> userSink = Sinks.one();
        when(userService.getUserByUsername("tomoki")).thenAnswer(invocation -> {
            queryCount.incrementAndGet();
            return userSink.asMono();
        });
        UserEntity userEntity = UserEntity.builder()
            .username("tomoki")
            .password("password")
            .nickname("test")
            .enable(true)
            .build();
        userEntity.setId(UuidV7Utils.generateUuid());

        Mono<Void> initialized = Mono.when(
            masterInitializer.initialize(), masterInitializer.initialize());

        StepVerifier.create(initialized)
            .then(() -> {
                assertThat(queryCount).hasValue(1);
                userSink.tryEmitValue(new User(userEntity));
            })
            .verifyComplete();

        assertThat(queryCount).hasValue(1);
    }

    @Test
    void getPassword_withConfiguredPassword() throws Exception {
        securityProperties.getInitializer().setMasterPassword("secret123");

        String password = invokeGetPassword();

        assertThat(password).isEqualTo("secret123");
        assertThat(workDir.resolve("master-password.txt")).doesNotExist();
    }

    @Test
    void getPassword_generatesAndPersistsSecureRandomPassword() throws Exception {
        securityProperties.getInitializer().setMasterPassword(null);

        String password = invokeGetPassword();
        Path passwordFile = workDir.resolve("master-password.txt");

        assertThat(password).hasSize(32).matches("[A-Za-z0-9]+");
        assertThat(passwordFile).exists();
        assertThat(Files.readString(passwordFile)).isEqualTo(password);
    }

    @Test
    void getPassword_reusesExistingGeneratedPassword() throws Exception {
        securityProperties.getInitializer().setMasterPassword(null);

        String firstPassword = invokeGetPassword();
        String secondPassword = invokeGetPassword();

        assertThat(secondPassword).isEqualTo(firstPassword);
    }

    private String invokeGetPassword() throws Exception {
        Method getPasswordMethod = MasterInitializer.class.getDeclaredMethod("getPassword");
        getPasswordMethod.setAccessible(true);
        return (String) getPasswordMethod.invoke(masterInitializer);
    }
}
