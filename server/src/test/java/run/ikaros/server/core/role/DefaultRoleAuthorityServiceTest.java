package run.ikaros.server.core.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.core.authority.Authority;
import run.ikaros.api.infra.exception.NotFoundException;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.store.entity.AuthorityEntity;
import run.ikaros.server.store.entity.RoleAuthorityEntity;
import run.ikaros.server.store.entity.RoleEntity;
import run.ikaros.server.store.repository.AuthorityRepository;
import run.ikaros.server.store.repository.RoleAuthorityRepository;
import run.ikaros.server.store.repository.RoleRepository;

/**
 * 角色权限关系服务层的授权、存在性与重复关联校验单元测试.
 */
class DefaultRoleAuthorityServiceTest {

    private RoleAuthorityRepository roleAuthorityRepository;
    private AuthorityRepository authorityRepository;
    private RoleRepository roleRepository;
    private DefaultRoleAuthorityService defaultRoleAuthorityService;

    @BeforeEach
    void setUp() {
        roleAuthorityRepository = mock(RoleAuthorityRepository.class);
        authorityRepository = mock(AuthorityRepository.class);
        roleRepository = mock(RoleRepository.class);
        defaultRoleAuthorityService = new DefaultRoleAuthorityService(
            roleAuthorityRepository, authorityRepository, roleRepository);
    }

    private static String authority(AuthorityType type, String target, String author) {
        return type.name() + SecurityConst.AUTHORITY_DIVIDE
            + target + SecurityConst.AUTHORITY_DIVIDE + author;
    }

    private static Authentication masterAuthentication() {
        return new UsernamePasswordAuthenticationToken("master", null,
            List.of(new SimpleGrantedAuthority(
                authority(AuthorityType.ALL, Authorization.Target.ALL,
                    Authorization.Authority.ALL))));
    }

    private static Authentication roleManagerAuthentication() {
        return new UsernamePasswordAuthenticationToken("manager", null,
            List.of(new SimpleGrantedAuthority(authority(AuthorityType.API,
                "/api/v1/role/**", Authorization.Authority.HTTP_ALL))));
    }

    private static RoleEntity roleEntity(UUID roleId) {
        RoleEntity roleEntity = RoleEntity.builder().name("TEST_ROLE").build();
        roleEntity.setId(roleId);
        return roleEntity;
    }

    private static AuthorityEntity authorityEntity(UUID authorityId) {
        AuthorityEntity entity = AuthorityEntity.builder()
            .type(AuthorityType.API).target("/api/v1/role/**")
            .authority(Authorization.Authority.HTTP_ALL).allow(true).build();
        entity.setId(authorityId);
        return entity;
    }

    private static RoleAuthorityEntity existingRoleAuthority(UUID roleId, UUID authorityId) {
        return RoleAuthorityEntity.builder()
            .id(UuidV7Utils.generateUuid())
            .roleId(roleId).authorityId(authorityId)
            .build();
    }

    private Flux<Authority> addWithAuthentication(UUID roleId, UUID[] authorityIds,
                                                   Authentication authentication) {
        return defaultRoleAuthorityService.addAuthoritiesForRole(roleId, authorityIds)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
    }

    private Mono<Void> deleteWithAuthentication(UUID roleId, UUID[] authorityIds,
                                                 Authentication authentication) {
        return defaultRoleAuthorityService.deleteAuthoritiesForRole(roleId, authorityIds)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
    }

    @Test
    void addAuthoritiesForRole_nonMaster_shouldBeDenied() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        StepVerifier.create(addWithAuthentication(roleId, new UUID[] {authorityId},
                roleManagerAuthentication()))
            .expectError(AccessDeniedException.class)
            .verify();
        verifyNoInteractions(roleRepository, authorityRepository, roleAuthorityRepository);
    }

    @Test
    void addAuthoritiesForRole_roleNotFound_shouldBeNotFound() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.empty());
        StepVerifier.create(addWithAuthentication(roleId, new UUID[] {authorityId},
                masterAuthentication()))
            .expectError(NotFoundException.class)
            .verify();
        verifyNoInteractions(authorityRepository, roleAuthorityRepository);
    }

    @Test
    void addAuthoritiesForRole_authorityNotFound_shouldBeNotFound() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.just(roleEntity(roleId)));
        when(authorityRepository.findById(authorityId1))
            .thenReturn(Mono.just(authorityEntity(authorityId1)));
        when(authorityRepository.findById(authorityId2)).thenReturn(Mono.empty());
        StepVerifier.create(addWithAuthentication(roleId,
                new UUID[] {authorityId1, authorityId2}, masterAuthentication()))
            .expectError(NotFoundException.class)
            .verify();
        verifyNoInteractions(roleAuthorityRepository);
    }

    @Test
    void addAuthoritiesForRole_multipleAuthorities_shouldInsertAll() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.just(roleEntity(roleId)));
        when(authorityRepository.findById(authorityId1))
            .thenReturn(Mono.just(authorityEntity(authorityId1)));
        when(authorityRepository.findById(authorityId2))
            .thenReturn(Mono.just(authorityEntity(authorityId2)));
        when(roleAuthorityRepository.findByRoleId(roleId)).thenReturn(Flux.empty());
        when(roleAuthorityRepository.insert(any(RoleAuthorityEntity.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(addWithAuthentication(roleId,
                new UUID[] {authorityId1, authorityId2}, masterAuthentication()))
            .expectNextCount(2)
            .verifyComplete();
        verify(roleAuthorityRepository, times(2)).insert(any(RoleAuthorityEntity.class));
    }

    @Test
    void addAuthoritiesForRole_existingAssociation_shouldSkipDuplicate() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.just(roleEntity(roleId)));
        when(authorityRepository.findById(authorityId1))
            .thenReturn(Mono.just(authorityEntity(authorityId1)));
        when(authorityRepository.findById(authorityId2))
            .thenReturn(Mono.just(authorityEntity(authorityId2)));
        when(roleAuthorityRepository.findByRoleId(roleId))
            .thenReturn(Flux.just(existingRoleAuthority(roleId, authorityId1)));
        when(roleAuthorityRepository.insert(any(RoleAuthorityEntity.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(addWithAuthentication(roleId,
                new UUID[] {authorityId1, authorityId2}, masterAuthentication()))
            .expectNextCount(2)
            .verifyComplete();
        ArgumentCaptor<RoleAuthorityEntity> captor =
            ArgumentCaptor.forClass(RoleAuthorityEntity.class);
        verify(roleAuthorityRepository, times(1)).insert(captor.capture());
        assertThat(captor.getValue().getAuthorityId()).isEqualTo(authorityId2);
    }

    @Test
    void deleteAuthoritiesForRole_nonMaster_shouldBeDenied() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        StepVerifier.create(deleteWithAuthentication(roleId, new UUID[] {authorityId},
                roleManagerAuthentication()))
            .expectError(AccessDeniedException.class)
            .verify();
        verifyNoInteractions(roleRepository, authorityRepository, roleAuthorityRepository);
    }

    @Test
    void deleteAuthoritiesForRole_roleNotFound_shouldBeNotFound() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.empty());
        StepVerifier.create(deleteWithAuthentication(roleId, new UUID[] {authorityId},
                masterAuthentication()))
            .expectError(NotFoundException.class)
            .verify();
        verifyNoInteractions(authorityRepository, roleAuthorityRepository);
    }

    @Test
    void deleteAuthoritiesForRole_authorityNotFound_shouldBeNotFound() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.just(roleEntity(roleId)));
        when(authorityRepository.findById(authorityId1))
            .thenReturn(Mono.just(authorityEntity(authorityId1)));
        when(authorityRepository.findById(authorityId2)).thenReturn(Mono.empty());
        StepVerifier.create(deleteWithAuthentication(roleId,
                new UUID[] {authorityId1, authorityId2}, masterAuthentication()))
            .expectError(NotFoundException.class)
            .verify();
        verifyNoInteractions(roleAuthorityRepository);
    }

    @Test
    void deleteAuthoritiesForRole_success() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleRepository.findById(roleId)).thenReturn(Mono.just(roleEntity(roleId)));
        when(authorityRepository.findById(authorityId1))
            .thenReturn(Mono.just(authorityEntity(authorityId1)));
        when(authorityRepository.findById(authorityId2))
            .thenReturn(Mono.just(authorityEntity(authorityId2)));
        when(roleAuthorityRepository.deleteByRoleIdAndAuthorityId(
                any(UUID.class), any(UUID.class)))
            .thenReturn(Mono.just(true));

        StepVerifier.create(deleteWithAuthentication(roleId,
                new UUID[] {authorityId1, authorityId2}, masterAuthentication()))
            .verifyComplete();
        verify(roleAuthorityRepository)
            .deleteByRoleIdAndAuthorityId(roleId, authorityId1);
        verify(roleAuthorityRepository)
            .deleteByRoleIdAndAuthorityId(roleId, authorityId2);
    }

    @Test
    void getAuthoritiesForRole_found() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId1 = UuidV7Utils.generateUuid();
        UUID authorityId2 = UuidV7Utils.generateUuid();
        when(roleAuthorityRepository.findByRoleId(roleId))
            .thenReturn(Flux.just(
                existingRoleAuthority(roleId, authorityId1),
                existingRoleAuthority(roleId, authorityId2)));
        when(authorityRepository.findById(any(UUID.class)))
            .thenAnswer(invocation -> Mono.just(
                authorityEntity(invocation.getArgument(0))));

        StepVerifier.create(defaultRoleAuthorityService.getAuthoritiesForRole(roleId))
            .expectNextCount(2)
            .verifyComplete();
    }

    @Test
    void getAuthoritiesForRole_empty() {
        UUID roleId = UuidV7Utils.generateUuid();
        when(roleAuthorityRepository.findByRoleId(roleId)).thenReturn(Flux.empty());
        StepVerifier.create(defaultRoleAuthorityService.getAuthoritiesForRole(roleId))
            .verifyComplete();
    }
}
