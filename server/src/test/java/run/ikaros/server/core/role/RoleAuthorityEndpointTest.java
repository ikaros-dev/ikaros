package run.ikaros.server.core.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.reactive.function.server.MockServerRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.core.authority.Authority;
import run.ikaros.api.core.role.RoleAuthorityReqParams;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * 角色权限接口的 MASTER 授权校验单元测试.
 */
class RoleAuthorityEndpointTest {

    private RoleAuthorityService roleAuthorityService;
    private RoleAuthorityEndpoint endpoint;

    @BeforeEach
    void setUp() {
        roleAuthorityService = mock(RoleAuthorityService.class);
        endpoint = new RoleAuthorityEndpoint(roleAuthorityService);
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
            List.of(
                new SimpleGrantedAuthority(authority(AuthorityType.API,
                    "/api/v1/role/**", Authorization.Authority.HTTP_ALL)),
                new SimpleGrantedAuthority(authority(AuthorityType.API,
                    "/api/v1/roles/**", Authorization.Authority.HTTP_ALL)),
                new SimpleGrantedAuthority(authority(AuthorityType.API,
                    "/api/v1/authorities/**", Authorization.Authority.HTTP_ALL))
            ));
    }

    private static RoleAuthorityReqParams params(UUID roleId, UUID authorityId) {
        return RoleAuthorityReqParams.builder()
            .roleId(roleId)
            .authorityIds(new UUID[] {authorityId})
            .build();
    }

    private static ServerRequest request(HttpMethod method, String path, Object params) {
        MockServerRequest.Builder builder = MockServerRequest.builder()
            .method(method).uri(URI.create(path));
        if (params != null) {
            return builder.body(Mono.just(params));
        }
        return builder.build();
    }

    private Mono<ServerResponse> withAuthentication(ServerRequest request,
                                                     Authentication authentication,
                                                     java.util.function.Function<ServerRequest,
                                                         Mono<ServerResponse>> handler) {
        return handler.apply(request)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
    }

    private void verifyStatus(Mono<ServerResponse> response, HttpStatus expected) {
        StepVerifier.create(response)
            .assertNext(res -> assertThat(res.statusCode()).isEqualTo(expected))
            .verifyComplete();
    }

    @Test
    void addAuthoritiesForRole_roleManager_forbidden() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        ServerRequest request = request(HttpMethod.POST, "/api/v1/role/authorities",
            params(roleId, authorityId));
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::addAuthoritiesForRole), HttpStatus.FORBIDDEN);
        verify(roleAuthorityService, never()).addAuthoritiesForRole(any(), any());
    }

    @Test
    void addAuthoritiesForRole_master_ok() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        when(roleAuthorityService.addAuthoritiesForRole(eq(roleId), any(UUID[].class)))
            .thenReturn(Flux.just(Authority.builder().id(authorityId)
                .type(AuthorityType.ALL).target(Authorization.Target.ALL)
                .authority(Authorization.Authority.ALL).allow(true).build()));
        ServerRequest request = request(HttpMethod.POST, "/api/v1/role/authorities",
            params(roleId, authorityId));
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::addAuthoritiesForRole), HttpStatus.OK);
        verify(roleAuthorityService).addAuthoritiesForRole(eq(roleId), any(UUID[].class));
    }

    @Test
    void deleteAuthoritiesForRole_roleManager_forbidden() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        ServerRequest request = request(HttpMethod.DELETE, "/api/v1/role/authorities",
            params(roleId, authorityId));
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::deleteAuthoritiesForRole), HttpStatus.FORBIDDEN);
        verify(roleAuthorityService, never()).deleteAuthoritiesForRole(any(), any());
    }

    @Test
    void deleteAuthoritiesForRole_master_ok() {
        UUID roleId = UuidV7Utils.generateUuid();
        UUID authorityId = UuidV7Utils.generateUuid();
        when(roleAuthorityService.deleteAuthoritiesForRole(eq(roleId), any(UUID[].class)))
            .thenReturn(Mono.empty());
        ServerRequest request = request(HttpMethod.DELETE, "/api/v1/role/authorities",
            params(roleId, authorityId));
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::deleteAuthoritiesForRole), HttpStatus.OK);
        verify(roleAuthorityService).deleteAuthoritiesForRole(eq(roleId), any(UUID[].class));
    }

    @Test
    void getAuthoritiesForRole_roleManager_ok() {
        UUID roleId = UuidV7Utils.generateUuid();
        when(roleAuthorityService.getAuthoritiesForRole(roleId))
            .thenReturn(Flux.just(Authority.builder().id(UuidV7Utils.generateUuid())
                .type(AuthorityType.API).target("/api/v1/role/**")
                .authority(Authorization.Authority.HTTP_ALL).allow(true).build()));
        ServerRequest request = MockServerRequest.builder()
            .method(HttpMethod.GET)
            .uri(URI.create("/api/v1/role/authorities/roleId/" + roleId))
            .pathVariable("roleId", roleId.toString())
            .build();
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::getAuthoritiesForRole), HttpStatus.OK);
        verify(roleAuthorityService).getAuthoritiesForRole(roleId);
    }
}
