package run.ikaros.server.core.user.role;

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
import run.ikaros.api.core.role.Role;
import run.ikaros.api.core.user.UserRoleReqParams;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.core.user.User;
import run.ikaros.server.core.user.UserService;
import run.ikaros.server.store.entity.UserEntity;

class UserRoleEndpointTest {

    private UserRoleService userRoleService;
    private UserService userService;
    private UserRoleEndpoint endpoint;

    @BeforeEach
    void setUp() {
        userRoleService = mock(UserRoleService.class);
        userService = mock(UserService.class);
        endpoint = new UserRoleEndpoint(userRoleService, userService);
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

    private static Authentication normalAuthentication(String username) {
        return new UsernamePasswordAuthenticationToken(username, null,
            List.of(new SimpleGrantedAuthority(
                authority(AuthorityType.API, Authorization.Target.API_CORE_USER,
                    Authorization.Authority.HTTP_ALL))));
    }

    private static User user(UUID id, String username) {
        UserEntity entity = UserEntity.builder().username(username).build();
        entity.setId(id);
        return new User(entity);
    }

    private static ServerRequest request(HttpMethod method, String path,
                                         UUID pathUserId, Object body) {
        MockServerRequest.Builder builder = MockServerRequest.builder()
            .method(method)
            .uri(URI.create(path));
        if (pathUserId != null) {
            builder.pathVariable("userId", pathUserId.toString());
        }
        if (body != null) {
            return builder.body(body);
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
    void addUserRoles_normalUser_forbidden() {
        UUID userId = UuidV7Utils.generateUuid();
        UserRoleReqParams params = UserRoleReqParams.builder()
            .userId(userId)
            .roleIds(new UUID[] {UuidV7Utils.generateUuid()})
            .build();
        ServerRequest request = request(HttpMethod.POST, "/api/v1/user/roles", null,
            Mono.just(params));
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::addUserRoles), HttpStatus.FORBIDDEN);
        verify(userRoleService, never()).addUserRoles(any(), any());
    }

    @Test
    void addUserRoles_master_ok() {
        UUID userId = UuidV7Utils.generateUuid();
        UUID roleId = UuidV7Utils.generateUuid();
        UserRoleReqParams params = UserRoleReqParams.builder()
            .userId(userId)
            .roleIds(new UUID[] {roleId})
            .build();
        when(userRoleService.addUserRoles(eq(userId), any(UUID[].class)))
            .thenReturn(Flux.just(Role.builder().id(roleId).name("FRIEND").build()));
        ServerRequest request = request(HttpMethod.POST, "/api/v1/user/roles", null,
            Mono.just(params));
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::addUserRoles), HttpStatus.OK);
        verify(userRoleService).addUserRoles(eq(userId), any(UUID[].class));
    }

    @Test
    void addUserRoles_master_emptyParams_badRequest() {
        ServerRequest request = request(HttpMethod.POST, "/api/v1/user/roles", null,
            Mono.empty());
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::addUserRoles), HttpStatus.BAD_REQUEST);
        verify(userRoleService, never()).addUserRoles(any(), any());
    }

    @Test
    void deleteUserRoles_normalUser_forbidden() {
        UUID userId = UuidV7Utils.generateUuid();
        UserRoleReqParams params = UserRoleReqParams.builder()
            .userId(userId)
            .roleIds(new UUID[] {UuidV7Utils.generateUuid()})
            .build();
        ServerRequest request = request(HttpMethod.DELETE, "/api/v1/user/role", null,
            Mono.just(params));
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::deleteUserRoles), HttpStatus.FORBIDDEN);
        verify(userRoleService, never()).deleteUserRoles(any(), any());
    }

    @Test
    void getRolesForUser_normalUser_otherUser_forbidden() {
        UUID selfId = UuidV7Utils.generateUuid();
        UUID otherId = UuidV7Utils.generateUuid();
        when(userService.getUserByUsername("low")).thenReturn(Mono.just(user(selfId, "low")));
        ServerRequest request = request(HttpMethod.GET,
            "/api/v1/user/role/userId/" + otherId, otherId, null);
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::getRolesForUser), HttpStatus.FORBIDDEN);
        verify(userRoleService, never()).getRolesForUser(any());
    }

    @Test
    void getRolesForUser_normalUser_self_ok() {
        UUID selfId = UuidV7Utils.generateUuid();
        when(userService.getUserByUsername("low")).thenReturn(Mono.just(user(selfId, "low")));
        when(userRoleService.getRolesForUser(selfId))
            .thenReturn(Flux.just(Role.builder().id(UuidV7Utils.generateUuid())
                .name("FRIEND").build()));
        ServerRequest request = request(HttpMethod.GET,
            "/api/v1/user/role/userId/" + selfId, selfId, null);
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::getRolesForUser), HttpStatus.OK);
        verify(userRoleService).getRolesForUser(selfId);
    }

    @Test
    void getRolesForUser_master_otherUser_ok() {
        UUID otherId = UuidV7Utils.generateUuid();
        when(userRoleService.getRolesForUser(otherId))
            .thenReturn(Flux.just(Role.builder().id(UuidV7Utils.generateUuid())
                .name("MASTER").build()));
        ServerRequest request = request(HttpMethod.GET,
            "/api/v1/user/role/userId/" + otherId, otherId, null);
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::getRolesForUser), HttpStatus.OK);
        verify(userRoleService).getRolesForUser(otherId);
        verify(userService, never()).getUserByUsername(any());
    }
}
