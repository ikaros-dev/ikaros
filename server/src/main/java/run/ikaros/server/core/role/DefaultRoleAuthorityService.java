package run.ikaros.server.core.role;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.ikaros.api.core.authority.Authority;
import run.ikaros.api.infra.exception.NotFoundException;
import run.ikaros.api.infra.utils.ReactiveBeanUtils;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.security.authorization.MasterAuthorityChecker;
import run.ikaros.server.store.entity.AuthorityEntity;
import run.ikaros.server.store.entity.RoleAuthorityEntity;
import run.ikaros.server.store.repository.AuthorityRepository;
import run.ikaros.server.store.repository.RoleAuthorityRepository;
import run.ikaros.server.store.repository.RoleRepository;

/**
 * 角色权限关系服务默认实现，权限变更前校验调用者为 MASTER 且目标角色与权限存在.
 */
@Slf4j
@Service
public class DefaultRoleAuthorityService implements RoleAuthorityService {
    private final RoleAuthorityRepository roleAuthorityRepository;
    private final AuthorityRepository authorityRepository;
    private final RoleRepository roleRepository;

    /**
     * 构造角色权限关系服务.
     *
     * @param roleAuthorityRepository 角色权限关系仓库
     * @param authorityRepository 权限仓库
     * @param roleRepository 角色仓库
     */
    public DefaultRoleAuthorityService(RoleAuthorityRepository roleAuthorityRepository,
                                       AuthorityRepository authorityRepository,
                                       RoleRepository roleRepository) {
        this.roleAuthorityRepository = roleAuthorityRepository;
        this.authorityRepository = authorityRepository;
        this.roleRepository = roleRepository;
    }

    private Mono<Authority> getAuthorityByAuthorityId(UUID authorityId) {
        Assert.notNull(authorityId, "'authorityId' must not null.");
        return authorityRepository.findById(authorityId)
            .flatMap(entity -> ReactiveBeanUtils.copyProperties(entity, new Authority()));
    }

    @Override
    public Flux<Authority> addAuthoritiesForRole(UUID roleId, UUID[] authorityIds) {
        Assert.notNull(roleId, "'roleId' must not null.");
        Assert.notNull(authorityIds, "'authorityIds' must not null.");
        Assert.isTrue(authorityIds.length > 0, "authorityIds must be greater than 0");
        Assert.noNullElements(authorityIds, "'authorityIds' must not contain null.");
        List<UUID> uniqueAuthorityIds = Arrays.stream(authorityIds).distinct().toList();
        return requireMaster()
            .then(requireRoleExists(roleId))
            .thenMany(Flux.fromIterable(uniqueAuthorityIds)
                .concatMap(this::requireAuthorityExists))
            .collectList()
            .flatMapMany(authorities -> roleAuthorityRepository.findByRoleId(roleId)
                .map(RoleAuthorityEntity::getAuthorityId)
                .collect(Collectors.toSet())
                .flatMapMany(existingAuthorityIds ->
                    Flux.fromIterable(authorities)
                        .filter(authority ->
                            !existingAuthorityIds.contains(authority.getId()))
                        .concatMap(authority -> roleAuthorityRepository.insert(
                            RoleAuthorityEntity.builder()
                                .id(UuidV7Utils.generateUuid())
                                .roleId(roleId).authorityId(authority.getId())
                                .build()))
                        .thenMany(Flux.fromIterable(authorities))
                        .concatMap(authority ->
                            ReactiveBeanUtils.copyProperties(authority, new Authority()))));
    }

    @Override
    public Mono<Void> deleteAuthoritiesForRole(UUID roleId, UUID[] authorityIds) {
        Assert.notNull(roleId, "'roleId' must not null.");
        Assert.notNull(authorityIds, "'authorityIds' must not null.");
        Assert.isTrue(authorityIds.length > 0, "authorityIds must be greater than 0");
        Assert.noNullElements(authorityIds, "'authorityIds' must not contain null.");
        List<UUID> uniqueAuthorityIds = Arrays.stream(authorityIds).distinct().toList();
        return requireMaster()
            .then(requireRoleExists(roleId))
            .thenMany(Flux.fromIterable(uniqueAuthorityIds)
                .concatMap(this::requireAuthorityExists)
                .collectList())
            .concatMap(authorities -> Flux.fromIterable(authorities)
                .flatMap(authority -> roleAuthorityRepository
                    .deleteByRoleIdAndAuthorityId(roleId, authority.getId())))
            .then();
    }

    @Override
    public Flux<Authority> getAuthoritiesForRole(UUID roleId) {
        Assert.notNull(roleId, "'roleId' must not null.");
        return roleAuthorityRepository.findByRoleId(roleId)
            .map(RoleAuthorityEntity::getAuthorityId)
            .flatMap(this::getAuthorityByAuthorityId);
    }

    private Mono<Void> requireMaster() {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return Mono.<Void>error(new AccessDeniedException(
                        "Only MASTER can manage role authorities."));
                }
                return Mono.<Void>empty();
            });
    }

    private Mono<Void> requireRoleExists(UUID roleId) {
        return Mono.defer(() -> roleRepository.findById(roleId))
            .switchIfEmpty(Mono.error(new NotFoundException(
                "Role not found for id=" + roleId)))
            .then();
    }

    private Mono<AuthorityEntity> requireAuthorityExists(UUID authorityId) {
        return Mono.defer(() -> authorityRepository.findById(authorityId))
            .switchIfEmpty(Mono.error(new NotFoundException(
                "Authority not found for id=" + authorityId)));
    }
}
