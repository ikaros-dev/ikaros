package run.ikaros.server.core.subsonic.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RouterFunctions;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.core.subsonic.SubsonicResponse.SubsonicResponseBody;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.core.subsonic.SubsonicAuthenticationException;
import run.ikaros.server.core.subsonic.SubsonicContext;
import run.ikaros.server.core.subsonic.service.SubsonicService;

/**
 * SubsonicRouter 认证失败响应转换单元测试.
 * 验证认证失败时返回标准 Subsonic 错误码 40，且二进制接口不会先返回再鉴权；
 * 认证通过但无权限时返回错误码 50，且不会调用业务服务.
 *
 * @author Nekoli
 */
class SubsonicRouterTest {

    private SubsonicService subsonicService;
    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        subsonicService = Mockito.mock(SubsonicService.class);
        SubsonicRouter router = new SubsonicRouter(subsonicService);
        webTestClient = WebTestClient.bindToWebHandler(RouterFunctions.toWebHandler(router))
            .build();
    }

    @Test
    void pingWithoutCredentials_shouldReturnCode40() {
        when(subsonicService.authenticate(anyString(), anyString(), anyString(), anyString(),
            anyBoolean())).thenReturn(Mono.error(new SubsonicAuthenticationException()));

        webTestClient.get().uri("/rest/ping.view")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body)
                .contains("\"status\":\"failed\"")
                .contains("\"code\":40")
                .contains(SubsonicAuthenticationException.WRONG_CREDENTIALS_MESSAGE));
    }

    @Test
    void streamWithoutCredentials_shouldNotReturnBinary() {
        when(subsonicService.authenticate(anyString(), anyString(), anyString(), anyString(),
            anyBoolean())).thenReturn(Mono.error(new SubsonicAuthenticationException()));

        webTestClient.get().uri("/rest/stream.view?id=123")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().contentType("application/json")
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"code\":40"));

        verify(subsonicService, never()).stream(anyString());
    }

    @Test
    void pingWithHttpsForwardedProto_shouldPassAuthentication() {
        when(subsonicService.authenticate("admin", "secret", "", "", true))
            .thenReturn(Mono.just(SubsonicContext.builder()
                .username("admin").authenticated(true).build()));
        when(subsonicService.ping()).thenReturn(Mono.just(SubsonicResponseBody.builder()
            .status("ok").version("1.16.0")
            .type("ikaros").serverVersion("1.2.1").build()));

        webTestClient.get().uri("/rest/ping.view?u=admin&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
                .value(body -> assertThat(body).contains("\"status\":\"ok\""));
    }

    private SubsonicContext authenticatedContext(String... authorities) {
        return SubsonicContext.builder()
            .userId(run.ikaros.api.infra.utils.UuidV7Utils.generateUuid())
            .username("viewer")
            .authenticated(true)
            .authorities(Set.of(authorities))
            .build();
    }

    private void stubViewerAuthentication(SubsonicContext context) {
        when(subsonicService.authenticate("viewer", "secret", "", "", true))
            .thenReturn(Mono.just(context));
    }

    private String apiAuthority(String target, String method) {
        return AuthorityType.API.name() + SecurityConst.AUTHORITY_DIVIDE + target
            + SecurityConst.AUTHORITY_DIVIDE + method;
    }

    private SubsonicResponseBody okBody() {
        return SubsonicResponseBody.builder()
            .status("ok").version("1.16.0")
            .type("ikaros").serverVersion("1.2.1").build();
    }

    @Test
    void getArtistsWithoutRole_shouldReturnCode50AndNotCallService() {
        stubViewerAuthentication(authenticatedContext());

        webTestClient.get().uri("/rest/getArtists.view?u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body)
                .contains("\"status\":\"failed\"")
                .contains("\"code\":50"));

        verify(subsonicService, never()).getArtists();
    }

    @Test
    void streamWithoutRole_shouldReturnCode50InsteadOfBinary() {
        stubViewerAuthentication(authenticatedContext());

        webTestClient.get().uri("/rest/stream.view?id=123&u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().contentType("application/json")
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"code\":50"));

        verify(subsonicService, never()).stream(anyString());
    }

    @Test
    void createPlaylistWithoutRole_shouldReturnCode50AndNotCallService() {
        stubViewerAuthentication(authenticatedContext());

        webTestClient.get().uri("/rest/createPlaylist.view?name=new&u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"code\":50"));

        verify(subsonicService, never()).createPlaylist(
            any(SubsonicContext.class), anyString(), anyString(), anyList());
    }

    @Test
    void deletePlaylistWithoutRole_shouldReturnCode50AndNotCallService() {
        stubViewerAuthentication(authenticatedContext());

        webTestClient.get().uri("/rest/deletePlaylist.view?id=123&u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"code\":50"));

        verify(subsonicService, never()).deletePlaylist(
            any(SubsonicContext.class), anyString());
    }

    @Test
    void getArtistsWithSubjectReadAuthority_shouldReachService() {
        stubViewerAuthentication(authenticatedContext(
            apiAuthority("/api/v1/subject/**", "HTTP_GET")));
        when(subsonicService.getArtists()).thenReturn(Mono.just(okBody()));

        webTestClient.get().uri("/rest/getArtists.view?u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"status\":\"ok\""));

        verify(subsonicService).getArtists();
    }

    @Test
    void createPlaylistWithPlaylistPostAuthority_shouldPassContextToService() {
        SubsonicContext writer = authenticatedContext(
            apiAuthority("/api/v1/playlist/**", "HTTP_POST"));
        stubViewerAuthentication(writer);
        when(subsonicService.createPlaylist(any(SubsonicContext.class), anyString(),
            anyString(), anyList())).thenReturn(Mono.just(okBody()));

        webTestClient.get().uri("/rest/createPlaylist.view?name=new&u=viewer&p=secret")
            .header("X-Forwarded-Proto", "https")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"status\":\"ok\""));

        org.mockito.ArgumentCaptor<SubsonicContext> captor =
            org.mockito.ArgumentCaptor.forClass(SubsonicContext.class);
        verify(subsonicService).createPlaylist(
            captor.capture(), anyString(), anyString(), anyList());
        assertThat(captor.getValue().getUserId()).isEqualTo(writer.getUserId());
    }
}
