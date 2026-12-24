package run.ikaros.server.core.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization;
import run.ikaros.api.core.role.Role;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * 角色管理接口的 MASTER 授权校验单元测试.
 */
class RoleEndpointTest {

    private RoleService roleService;
    private RoleEndpoint endpoint;

    @BeforeEach
    void setUp() {
        roleService = mock(RoleService.class);
        endpoint = new RoleEndpoint(roleService);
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
                    "/api/v1/roles/**", Authorization.Authority.HTTP_ALL))
            ));
    }

    private static ServerRequest request(HttpMethod method, String path, Object body) {
        MockServerRequest.Builder builder = MockServerRequest.builder()
            .method(method).uri(URI.create(path));
        if (body != null) {
            return builder.body(Mono.just(body));
        }
        return builder.build();
    }

    private static ServerRequest deleteRequest(UUID roleId) {
        return MockServerRequest.builder()
            .method(HttpMethod.DELETE)
            .uri(URI.create("/api/v1/role/id/" + roleId))
            .pathVariable("id", roleId.toString())
            .build();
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
    void postRole_roleManager_forbidden() {
        Role role = Role.builder().name("NEW_ROLE").build();
        ServerRequest request = request(HttpMethod.POST, "/api/v1/role", role);
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::postRole), HttpStatus.FORBIDDEN);
        verify(roleService, never()).save(any(Role.class));
    }

    @Test
    void putRole_roleManager_forbidden() {
        Role role = Role.builder().id(UuidV7Utils.generateUuid()).name("NEW_ROLE").build();
        ServerRequest request = request(HttpMethod.PUT, "/api/v1/role", role);
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::putRole), HttpStatus.FORBIDDEN);
        verify(roleService, never()).save(any(Role.class));
    }

    @Test
    void deleteRoleById_roleManager_forbidden() {
        UUID roleId = UuidV7Utils.generateUuid();
        verifyStatus(withAuthentication(deleteRequest(roleId), roleManagerAuthentication(),
            endpoint::deleteRoleById), HttpStatus.FORBIDDEN);
        verify(roleService, never()).deleteById(any(UUID.class));
    }

    @Test
    void postRole_master_ok() {
        Role role = Role.builder().name("NEW_ROLE").build();
        when(roleService.save(any(Role.class))).thenReturn(Mono.just(role));
        ServerRequest request = request(HttpMethod.POST, "/api/v1/role", role);
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::postRole), HttpStatus.OK);
        verify(roleService).save(any(Role.class));
    }

    @Test
    void putRole_master_ok() {
        Role role = Role.builder().id(UuidV7Utils.generateUuid()).name("NEW_ROLE").build();
        when(roleService.save(any(Role.class))).thenReturn(Mono.just(role));
        ServerRequest request = request(HttpMethod.PUT, "/api/v1/role", role);
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::putRole), HttpStatus.OK);
        verify(roleService).save(any(Role.class));
    }

    @Test
    void deleteRoleById_master_ok() {
        UUID roleId = UuidV7Utils.generateUuid();
        when(roleService.deleteById(roleId)).thenReturn(Mono.empty());
        verifyStatus(withAuthentication(deleteRequest(roleId), masterAuthentication(),
            endpoint::deleteRoleById), HttpStatus.OK);
        verify(roleService).deleteById(roleId);
    }
}
