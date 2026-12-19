package run.ikaros.server.security.auditing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.auditing.ReactiveIsNewAwareAuditingHandler;
import org.springframework.data.domain.ReactiveAuditorAware;
import org.springframework.data.r2dbc.convert.R2dbcCustomConversions;
import org.springframework.data.r2dbc.dialect.PostgresDialect;
import org.springframework.data.r2dbc.mapping.R2dbcMappingContext;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.store.entity.BaseEntity;
import run.ikaros.server.store.entity.EpisodeEntity;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.repository.UserRepository;

/**
 * IkarosAuditorAware 与 R2DBC 审计行为单元测试.
 * 验证登录用户的审计人 ID 解析、未认证/匿名时返回空，以及基础实体的审计注解已经声明.
 */
@ExtendWith(MockitoExtension.class)
class IkarosAuditorAwareTest {

    @Mock
    private UserRepository userRepository;

    private IkarosAuditorAware auditorAware;

    @BeforeEach
    void setUp() {
        auditorAware = new IkarosAuditorAware(userRepository);
    }

    private Authentication authentication(String username) {
        return new UsernamePasswordAuthenticationToken(username, "password",
            AuthorityUtils.createAuthorityList("API"));
    }

    @Test
    void getCurrentAuditor_authenticatedUser_shouldReturnUserId() {
        String username = "alice";
        UUID userId = UuidV7Utils.generateUuid();
        UserEntity user = UserEntity.builder().username(username).enable(true).build();
        user.setId(userId);
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(username, true, false))
            .thenReturn(Mono.just(user));

        StepVerifier.create(auditorAware.getCurrentAuditor()
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                    authentication(username))))
            .expectNext(userId)
            .verifyComplete();
    }

    @Test
    void getCurrentAuditor_noSecurityContext_shouldReturnEmpty() {
        StepVerifier.create(auditorAware.getCurrentAuditor()).verifyComplete();
        verifyNoInteractions(userRepository);
    }

    @Test
    void getCurrentAuditor_anonymousUser_shouldReturnEmpty() {
        Authentication anonymous = new AnonymousAuthenticationToken("key", "anonymousUser",
            AuthorityUtils.createAuthorityList("anonymous"));

        StepVerifier.create(auditorAware.getCurrentAuditor()
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(anonymous)))
            .verifyComplete();
        verifyNoInteractions(userRepository);
    }

    @Test
    void getCurrentAuditor_unauthenticatedToken_shouldReturnEmpty() {
        Authentication unauthenticated = new UsernamePasswordAuthenticationToken("alice", "pwd");

        StepVerifier.create(auditorAware.getCurrentAuditor()
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(unauthenticated)))
            .verifyComplete();
        verifyNoInteractions(userRepository);
    }

    @Test
    void getCurrentAuditor_userNotFound_shouldReturnEmpty() {
        String username = "ghost";
        when(userRepository.findByUsernameAndEnableAndDeleteStatus(username, true, false))
            .thenReturn(Mono.empty());

        StepVerifier.create(auditorAware.getCurrentAuditor()
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                    authentication(username))))
            .verifyComplete();
    }

    @Test
    void baseEntity_shouldDeclareCreatedByAndLastModifiedByAnnotations() throws Exception {
        assertThat(BaseEntity.class.getDeclaredField("createUid")
            .isAnnotationPresent(CreatedBy.class)).isTrue();
        assertThat(BaseEntity.class.getDeclaredField("updateUid")
            .isAnnotationPresent(LastModifiedBy.class)).isTrue();
    }

    @Test
    void auditingHandler_shouldFillCreateUidOnlyOnCreateAndUpdateUidOnUpdate() {
        final UUID auditorId = UuidV7Utils.generateUuid();
        final UUID originalCreatorId = UuidV7Utils.generateUuid();
        R2dbcCustomConversions conversions =
            R2dbcCustomConversions.of(PostgresDialect.INSTANCE, List.of());
        R2dbcMappingContext mappingContext = R2dbcMappingContext.forPlainIdentifiers();
        mappingContext.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        mappingContext.afterPropertiesSet();
        ReactiveIsNewAwareAuditingHandler handler =
            ReactiveIsNewAwareAuditingHandler.from(mappingContext);
        ReactiveAuditorAware<UUID> aware = () -> Mono.just(auditorId);
        handler.setAuditorAware(aware);

        EpisodeEntity newEntity = EpisodeEntity.builder().name("new song").build();
        newEntity.setId(UuidV7Utils.generateUuid());
        EpisodeEntity created = (EpisodeEntity) handler.markAudited(newEntity).block();
        assertThat(created).isNotNull();
        assertThat(created.getCreateUid()).isEqualTo(auditorId);
        assertThat(created.getUpdateUid()).isEqualTo(auditorId);

        EpisodeEntity existing = EpisodeEntity.builder().name("old song").build();
        existing.setId(UuidV7Utils.generateUuid());
        existing.setOptimisticLockVersion(0L);
        existing.setCreateUid(originalCreatorId);
        existing.setUpdateUid(originalCreatorId);
        EpisodeEntity modified = (EpisodeEntity) handler.markAudited(existing).block();
        assertThat(modified).isNotNull();
        assertThat(modified.getCreateUid()).isEqualTo(originalCreatorId);
        assertThat(modified.getUpdateUid()).isEqualTo(auditorId);
    }
}
