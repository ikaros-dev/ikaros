package run.ikaros.server.core.user;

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
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.store.entity.UserEntity;

class UserEndpointTest {

    private UserService userService;
    private UserEndpoint endpoint;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        endpoint = new UserEndpoint(userService);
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
                                         String pathVariableName, String pathVariableValue,
                                         Object body) {
        MockServerRequest.Builder builder = MockServerRequest.builder()
            .method(method)
            .uri(URI.create(path));
        if (pathVariableName != null) {
            builder.pathVariable(pathVariableName, pathVariableValue);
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
    void putUser_normalUser_forbidden() {
        UpdateUserRequest updateUserRequest = new UpdateUserRequest();
        updateUserRequest.setUsername("attacker");
        ServerRequest request = request(HttpMethod.PUT, "/api/v1/user", null, null,
            Mono.just(updateUserRequest));
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::putUser), HttpStatus.FORBIDDEN);
        verify(userService, never()).update(any());
    }

    @Test
    void putUser_master_ok() {
        UUID userId = UuidV7Utils.generateUuid();
        UpdateUserRequest updateUserRequest = new UpdateUserRequest();
        updateUserRequest.setUsername("tomoki");
        when(userService.update(any(UpdateUserRequest.class)))
            .thenReturn(Mono.just(user(userId, "tomoki")));
        ServerRequest request = request(HttpMethod.PUT, "/api/v1/user", null, null,
            Mono.just(updateUserRequest));
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::putUser), HttpStatus.OK);
        verify(userService).update(any(UpdateUserRequest.class));
    }

    @Test
    void postUser_normalUser_forbidden() {
        CreateUserReqParams params = new CreateUserReqParams();
        params.setUsername("attacker");
        params.setPassword("Password123!");
        ServerRequest request = request(HttpMethod.POST, "/api/v1/user", null, null,
            Mono.just(params));
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::postUser), HttpStatus.FORBIDDEN);
        verify(userService, never()).create(any());
    }

    @Test
    void deleteById_normalUser_forbidden() {
        UUID targetId = UuidV7Utils.generateUuid();
        ServerRequest request = request(HttpMethod.DELETE,
            "/api/v1/user/id/" + targetId, "id", targetId.toString(), null);
        verifyStatus(withAuthentication(request, normalAuthentication("low"),
            endpoint::deleteById), HttpStatus.FORBIDDEN);
        verify(userService, never()).deleteById(any());
    }

    @Test
    void deleteById_master_ok() {
        UUID targetId = UuidV7Utils.generateUuid();
        when(userService.deleteById(targetId)).thenReturn(Mono.empty());
        ServerRequest request = request(HttpMethod.DELETE,
            "/api/v1/user/id/" + targetId, "id", targetId.toString(), null);
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::deleteById), HttpStatus.OK);
        verify(userService).deleteById(targetId);
    }
}
