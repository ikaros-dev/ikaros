package run.ikaros.authorization.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import run.ikaros.authentication.api.AuthenticatedPrincipal;
import run.ikaros.authentication.api.SecurityVerificationLevel;
import run.ikaros.authorization.AccessControlService;
import run.ikaros.authorization.SecurityPolicy;
import run.ikaros.authorization.api.PlatformPermission;

/** 回归 GHSA-2693：编码路径、管理路由 fallback 与任务权限隔离。 */
class ResourceAuthorizationHardeningTest {
    @Test
    void deniesAdministrativeAndSensitiveRoutesToPlainResourcePermissions() {
        List<String[]> routes = List.of(
            new String[] {"GET", "/api/admin/search/projection-failures"},
            new String[] {"POST", "/api/admin/search/rebuild"},
            new String[] {"GET", "/api/admin/integration/events"},
            new String[] {"POST", "/api/admin/integration/events/" + UUID.randomUUID() + "/actions/retry"},
            new String[] {"GET", "/api/plugins"},
            new String[] {"POST", "/api/plugins"},
            new String[] {"GET", "/api/health/operations"},
            new String[] {"GET", "/api/storage/gc/candidates"},
            new String[] {"POST", "/api/storage/gc/request"},
            new String[] {"POST", "/api/storage/restore-operations/" + UUID.randomUUID() + "/actions/reconcile"},
            new String[] {"GET", "/api/metadata/sync-sources"},
            new String[] {"POST", "/api/metadata/sync-sources"},
            new String[] {"POST", "/api/storage/blobs/" + UUID.randomUUID() + "/actions/verify"},
            new String[] {"POST", "/api/storage/blobs/" + UUID.randomUUID() + "/retention-holds"},
            new String[] {"DELETE", "/api/storage/blobs/" + UUID.randomUUID() + "/retention-holds/" + UUID.randomUUID()},
            new String[] {"POST", "/api/admin/backup/restore-points"},
            new String[] {"POST", "/api/ingestion/scans"},
            new String[] {"POST", "/api/background-tasks"},
            new String[] {"GET", "/api/background-tasks"});
        for (String[] route : routes) {
            UUID actor = UUID.randomUUID();
            MockServerWebExchange exchange = exchange(route[0], route[1], actor,
                List.of("resource.read", "resource.write", "resource.delete"), SecurityVerificationLevel.SVL_0, null);
            WebFilterChain chain = mock(WebFilterChain.class);
            new ResourceAuthorizationWebFilter(mock(AccessControlService.class)).filter(exchange, chain).block();
            assertEquals(403, exchange.getResponse().getStatusCode().value(), route[0] + " " + route[1]);
            verify(chain, never()).filter(any());
        }
    }

    @Test
    void writeSubresourcesRequireResourceWriteInsteadOfRead() {
        UUID actor = UUID.randomUUID();
        MockServerWebExchange exchange = exchange("POST",
            "/api/attachments/" + UUID.randomUUID() + "/delivery-grants", actor,
            List.of("resource.read"), SecurityVerificationLevel.SVL_0, null);
        new ResourceAuthorizationWebFilter(mock(AccessControlService.class))
            .filter(exchange, mock(WebFilterChain.class)).block();
        assertEquals(403, exchange.getResponse().getStatusCode().value());
    }

    @Test
    void deniesBackupAdministrationToStorageRestoreManageOperator() {
        UUID actor = UUID.randomUUID();
        MockServerWebExchange exchange = exchange("POST", "/api/admin/backup/restore-points", actor,
            List.of(PlatformPermission.STORAGE_RESTORE_MANAGE.key()), SecurityVerificationLevel.SVL_2,
            Instant.now().plusSeconds(60));
        new ResourceAuthorizationWebFilter(mock(AccessControlService.class))
            .filter(exchange, mock(WebFilterChain.class)).block();
        assertEquals(403, exchange.getResponse().getStatusCode().value());
    }

    @Test
    void canonicalizesEncodedAndMatrixPathsBeforePermissionMapping() {
        List<String[]> routes = List.of(
            new String[] {"GET", "/api/%61udit-events"},
            new String[] {"GET", "/api/admin;x=1/search/projection-failures"},
            new String[] {"POST", "/api/%70lugins"},
            new String[] {"POST", "/api/storage/gc/request;x=1"});
        for (String[] route : routes) {
            UUID actor = UUID.randomUUID();
            MockServerWebExchange exchange = exchange(route[0], route[1], actor,
                List.of("resource.read", "resource.write"), SecurityVerificationLevel.SVL_0, null);
            new ResourceAuthorizationWebFilter(mock(AccessControlService.class))
                .filter(exchange, mock(WebFilterChain.class)).block();
            assertEquals(403, exchange.getResponse().getStatusCode().value(), route[0] + " " + route[1]);
        }
    }

    @Test
    void mapsAdminRoutesToDedicatedPermissionsInsteadOfResourceFallback() {
        List<String[]> cases = List.of(
            new String[] {"POST", "/api/admin/backup/restore-points", "backup.manage"},
            new String[] {"POST", "/api/admin/search/rebuild", "system.diagnostics.manage"},
            new String[] {"GET", "/api/admin/search/projection-failures", "system.diagnostics.read"},
            new String[] {"GET", "/api/health/operations", "system.diagnostics.read"},
            new String[] {"POST", "/api/plugins", "system.plugin.manage"},
            new String[] {"GET", "/api/plugins", "system.plugin.read"},
            new String[] {"POST", "/api/storage/gc/request", "storage.maintenance.manage"},
            new String[] {"GET", "/api/storage/gc/candidates", "storage.maintenance.read"},
            new String[] {"POST", "/api/storage/blobs/" + UUID.randomUUID() + "/actions/verify", "storage.provider.manage"},
            new String[] {"POST", "/api/storage/restore-operations/" + UUID.randomUUID() + "/actions/reconcile", "storage.restore.manage"},
            new String[] {"POST", "/api/metadata/sync-sources", "ingestion.source.manage"},
            new String[] {"GET", "/api/metadata/sync-sources", "ingestion.read"},
            new String[] {"POST", "/api/admin/integration/events/" + UUID.randomUUID() + "/actions/retry", "integration.manage"},
            new String[] {"GET", "/api/admin/integration/events", "integration.read"});
        for (String[] route : cases) {
            UUID actor = UUID.randomUUID();
            MockServerWebExchange exchange = exchange(route[0], route[1], actor, List.of(route[2]),
                SecurityVerificationLevel.SVL_2, Instant.now().plusSeconds(60));
            AccessControlService accessControl = mock(AccessControlService.class);
            when(accessControl.require(eq(actor), any(), any(), any())).thenReturn(Mono.empty());
            WebFilterChain chain = mock(WebFilterChain.class);
            when(chain.filter(exchange)).thenReturn(Mono.empty());
            new ResourceAuthorizationWebFilter(accessControl).filter(exchange, chain).block();
            ArgumentCaptor<SecurityPolicy> policy = ArgumentCaptor.forClass(SecurityPolicy.class);
            verify(accessControl).require(eq(actor), any(), any(), policy.capture());
            assertEquals(route[2], policy.getValue().permission().key(), route[0] + " " + route[1]);
            verify(chain).filter(exchange);
        }
    }

    @Test
    void playbackSessionsUseResourcePermissionsRatherThanSystemSessionAdministration() {
        UUID actor = UUID.randomUUID();
        MockServerWebExchange exchange = exchange("PATCH", "/api/media/playback/sessions/" + UUID.randomUUID(), actor,
            List.of("resource.write"), SecurityVerificationLevel.SVL_0, null);
        AccessControlService accessControl = mock(AccessControlService.class);
        when(accessControl.require(eq(actor), any(), any(), any())).thenReturn(Mono.empty());
        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(exchange)).thenReturn(Mono.empty());
        new ResourceAuthorizationWebFilter(accessControl).filter(exchange, chain).block();
        ArgumentCaptor<SecurityPolicy> policy = ArgumentCaptor.forClass(SecurityPolicy.class);
        verify(accessControl).require(eq(actor), any(), any(), policy.capture());
        assertEquals(PlatformPermission.RESOURCE_WRITE, policy.getValue().permission());
        verify(chain).filter(exchange);
    }

    private MockServerWebExchange exchange(String method, String path, UUID actor, List<String> permissions,
                                          SecurityVerificationLevel svl, Instant expiresAt) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.method(HttpMethod.valueOf(method), java.net.URI.create(path)).build());
        exchange.getAttributes().put(AuthenticatedPrincipal.EXCHANGE_ATTRIBUTE,
            new AuthenticatedPrincipal(actor, UUID.randomUUID(), 0L, permissions, svl, expiresAt, null, null));
        return exchange;
    }
}
