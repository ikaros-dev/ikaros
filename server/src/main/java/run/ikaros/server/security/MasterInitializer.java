package run.ikaros.server.security;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.core.role.Role;
import run.ikaros.api.infra.properties.IkarosProperties;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.core.role.RoleService;
import run.ikaros.server.core.user.User;
import run.ikaros.server.core.user.UserService;
import run.ikaros.server.store.entity.BaseEntity;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.entity.UserRoleEntity;
import run.ikaros.server.store.repository.UserRoleRepository;

/**
 * 初始化默认 MASTER 用户，并将自动生成的初始密码写入仅当前用户可访问的本地文件。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "ikaros.security.initializer.disabled",
    havingValue = "false",
    matchIfMissing = true)
public class MasterInitializer {
    private static final String PASSWORD_FILE_NAME = "master-password.txt";
    private static final String PASSWORD_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int GENERATED_PASSWORD_LENGTH = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SecurityProperties securityProperties;
    private final SecurityProperties.Initializer initializer;
    private final IkarosProperties ikarosProperties;
    private final UserService userService;
    private final RoleService roleService;
    private final UserRoleRepository userRoleRepository;

    /** 正在执行的初始化任务，用于合并并发调用，避免重复创建 MASTER 用户. */
    private final AtomicReference<Mono<Void>> inFlightInitialization = new AtomicReference<>();

    /**
     * 创建 MASTER 初始化器。
     *
     * @param securityProperties 安全配置
     * @param ikarosProperties Ikaros 全局配置，用于定位初始密码文件
     * @param userService 用户服务
     * @param roleService 角色服务
     * @param userRoleRepository 用户角色仓储
     */
    public MasterInitializer(SecurityProperties securityProperties,
                             IkarosProperties ikarosProperties,
                             UserService userService, RoleService roleService,
                             UserRoleRepository userRoleRepository) {
        this.securityProperties = securityProperties;
        this.initializer = this.securityProperties.getInitializer();
        this.ikarosProperties = ikarosProperties;
        this.userService = userService;
        this.roleService = roleService;
        this.userRoleRepository = userRoleRepository;
    }

    /**
     * 应用启动完成后初始化 MASTER 用户。
     *
     * <p>并发调用会复用同一个初始化任务，避免重复创建 MASTER 用户。
     *
     * @return 完成信号
     */
    @EventListener(ApplicationReadyEvent.class)
    public Mono<Void> initialize() {
        if (initializer.isDisabled()) {
            log.warn("Skip init master user when ikaros.security.initializer.disabled=true");
            return Mono.empty();
        }
        return Mono.defer(() -> {
            while (true) {
                Mono<Void> current = inFlightInitialization.get();
                if (current != null) {
                    return current;
                }
                Mono<Void> initialization = doInitialize()
                    .doFinally(signalType -> inFlightInitialization.set(null))
                    .cache();
                if (inFlightInitialization.compareAndSet(null, initialization)) {
                    return initialization;
                }
            }
        });
    }

    private Mono<Void> doInitialize() {
        return userService.getUserByUsername(initializer.getMasterUsername())
            .then()
            .onErrorResume(UsernameNotFoundException.class, user ->
                userService.count()
                    .filter(count -> count == 0)
                    .flatMap(count -> createMaster()));
    }

    private Mono<Void> createMaster() {
        log.debug("Create init user form username={} and role={}",
            initializer.getMasterUsername(), SecurityConst.ROLE_MASTER);
        return roleService.save(Role.builder()
                .id(UuidV7Utils.generateUuid())
                .name(SecurityConst.ROLE_MASTER)
                .description("Default admin role, unable delete")
                .build())
            .map(Role::getId)
            .zipWith(Mono.just(UserEntity.builder()
                    .username(initializer.getMasterUsername())
                    .password(getPassword())
                    .nickname(initializer.getMasterNickname())
                    .enable(true)
                    .build())
                .map(userEntity -> {
                    if (userEntity.getId() == null) {
                        userEntity.setId(UuidV7Utils.generateUuid());
                    }
                    return userEntity;
                })
                .map(User::new)
                .flatMap(userService::insert)
                .map(User::entity)
                .map(BaseEntity::getId))
            .flatMap(tuple2 ->
                userRoleRepository.findByUserIdAndRoleId(tuple2.getT2(), tuple2.getT1())
                    .switchIfEmpty(userRoleRepository.insert(UserRoleEntity.builder()
                        .id(UuidV7Utils.generateUuid())
                        .userId(tuple2.getT2())
                        .roleId(tuple2.getT1())
                        .build())))
            .flatMap(userRoleRepository::update)
            .then();
    }

    private String getPassword() {
        String configuredPassword = initializer.getMasterPassword();
        if (StringUtils.hasText(configuredPassword)) {
            return configuredPassword;
        }

        Path workDir = ikarosProperties.getWorkDir();
        if (workDir == null) {
            throw new IllegalStateException("ikaros.work-dir must not be null");
        }
        Path passwordFile = workDir.resolve(PASSWORD_FILE_NAME);
        try {
            Files.createDirectories(workDir);
            if (Files.exists(passwordFile)) {
                String existingPassword = Files.readString(passwordFile).trim();
                if (!StringUtils.hasText(existingPassword)) {
                    throw new IllegalStateException(
                        "MASTER password file is empty: " + passwordFile);
                }
                return existingPassword;
            }

            String password = generateRandomPassword();
            try {
                Files.writeString(passwordFile, password, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException exception) {
                return Files.readString(passwordFile).trim();
            }
            restrictPasswordFile(passwordFile);
            log.warn("Generated MASTER password and stored it in {}", passwordFile);
            return password;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to store MASTER password file: " + passwordFile,
                exception);
        }
    }

    private String generateRandomPassword() {
        StringBuilder password = new StringBuilder(GENERATED_PASSWORD_LENGTH);
        for (int i = 0; i < GENERATED_PASSWORD_LENGTH; i++) {
            password.append(PASSWORD_CHARS.charAt(
                SECURE_RANDOM.nextInt(PASSWORD_CHARS.length())));
        }
        return password.toString();
    }

    private void restrictPasswordFile(Path passwordFile) {
        File file = passwordFile.toFile();
        file.setReadable(false, false);
        file.setWritable(false, false);
        file.setExecutable(false, false);
        file.setReadable(true, true);
        file.setWritable(true, true);
    }
}
