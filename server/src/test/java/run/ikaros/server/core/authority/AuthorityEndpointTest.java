package run.ikaros.server.core.authority;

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
import run.ikaros.api.core.authority.Authority;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * 权限管理接口的 MASTER 授权校验单元测试.
 */
class AuthorityEndpointTest {

    private AuthorityService authorityService;
    private AuthorityEndpoint endpoint;

    @BeforeEach
    void setUp() {
        authorityService = mock(AuthorityService.class);
        endpoint = new AuthorityEndpoint(authorityService);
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
                    "/api/v1/authority/**", Authorization.Authority.HTTP_ALL)),
                new SimpleGrantedAuthority(authority(AuthorityType.API,
                    "/api/v1/authorities/**", Authorization.Authority.HTTP_ALL))
            ));
    }

    private static Authority newAuthority() {
        return Authority.builder().id(UuidV7Utils.generateUuid())
            .allow(true).type(AuthorityType.API).target("/api/v1/subject/**")
            .authority(Authorization.Authority.HTTP_GET).build();
    }

    private static ServerRequest request(HttpMethod method, String path, Object body) {
        MockServerRequest.Builder builder = MockServerRequest.builder()
            .method(method).uri(URI.create(path));
        if (body != null) {
            return builder.body(Mono.just(body));
        }
        return builder.build();
    }

    private static ServerRequest deleteRequest(UUID authorityId) {
        return MockServerRequest.builder()
            .method(HttpMethod.DELETE)
            .uri(URI.create("/api/v1/authority/id/" + authorityId))
            .pathVariable("id", authorityId.toString())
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
    void postAuthority_roleManager_forbidden() {
        Authority authority = newAuthority();
        ServerRequest request = request(HttpMethod.POST, "/api/v1/authority", authority);
        verifyStatus(withAuthentication(request, roleManagerAuthentication(),
            endpoint::postAuthority), HttpStatus.FORBIDDEN);
        verify(authorityService, never()).save(any(Authority.class));
    }

    @Test
    void deleteAuthorityById_roleManager_forbidden() {
        UUID authorityId = UuidV7Utils.generateUuid();
        verifyStatus(withAuthentication(deleteRequest(authorityId),
            roleManagerAuthentication(), endpoint::deleteAuthorityById), HttpStatus.FORBIDDEN);
        verify(authorityService, never()).deleteById(any(UUID.class));
    }

    @Test
    void postAuthority_master_ok() {
        Authority authority = newAuthority();
        when(authorityService.save(any(Authority.class))).thenReturn(Mono.just(authority));
        ServerRequest request = request(HttpMethod.POST, "/api/v1/authority", authority);
        verifyStatus(withAuthentication(request, masterAuthentication(),
            endpoint::postAuthority), HttpStatus.OK);
        verify(authorityService).save(any(Authority.class));
    }

    @Test
    void deleteAuthorityById_master_ok() {
        UUID authorityId = UuidV7Utils.generateUuid();
        when(authorityService.deleteById(authorityId)).thenReturn(Mono.empty());
        verifyStatus(withAuthentication(deleteRequest(authorityId), masterAuthentication(),
            endpoint::deleteAuthorityById), HttpStatus.OK);
        verify(authorityService).deleteById(authorityId);
    }
}
