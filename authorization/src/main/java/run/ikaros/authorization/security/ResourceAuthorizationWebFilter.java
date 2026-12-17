package run.ikaros.authorization.security;

import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import run.ikaros.authorization.AccessControlService;
import run.ikaros.authorization.SecurityPolicy;
import run.ikaros.authentication.api.AuthenticatedPrincipal;
import run.ikaros.authentication.api.SecurityVerificationLevel;
import run.ikaros.authorization.api.PlatformPermission;
import run.ikaros.common.ForbiddenException;
import run.ikaros.common.RequestPathCanonicalizer;
import run.ikaros.operations.api.AuditActorType;
import run.ikaros.operations.api.AuditEventCommand;
import run.ikaros.operations.api.AuditResult;
import run.ikaros.operations.api.AuditRiskLevel;
import run.ikaros.operations.api.AuditService;

/** Resource HTTP 入口的统一 RBAC + JWT 校验。 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class ResourceAuthorizationWebFilter implements WebFilter {
    private final AccessControlService accessControl;
    private final boolean smsOtpEnabled;
    private final AuditService auditService;

    public ResourceAuthorizationWebFilter(AccessControlService accessControl) {
        this(accessControl, false, null);
    }

    @Autowired
    public ResourceAuthorizationWebFilter(AccessControlService accessControl,
                                          @Value("${ikaros.security.verification.sms.enabled:false}")
                                          boolean smsOtpEnabled) {
        this(accessControl, smsOtpEnabled, null);
    }

    public ResourceAuthorizationWebFilter(AccessControlService accessControl,
                                          @Value("${ikaros.security.verification.sms.enabled:false}")
                                          boolean smsOtpEnabled, AuditService auditService) {
        this.accessControl = accessControl;
        this.smsOtpEnabled = smsOtpEnabled;
        this.auditService = auditService;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path;
        try {
            path = RequestPathCanonicalizer.canonicalize(exchange.getRequest().getPath().value());
        } catch (IllegalArgumentException invalidPath) {
            return reject(exchange, HttpStatus.BAD_REQUEST);
        }
        if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS) return chain.filter(exchange);
        if (isAttachmentContentPath(path) && hasDeliveryGrant(exchange)) return chain.filter(exchange);
        if (!path.startsWith("/api/") || path.equals("/api/health/live") || path.equals("/api/health/ready")
            || path.equals("/api/auth/register") || path.equals("/api/auth/login")
            || path.equals("/api/auth/refresh-token") || path.equals("/api/refresh-token")
            || path.equals("/api/auth/logout") || path.equals("/api/logout")) {
            return chain.filter(exchange);
        }
        // A share token is the credential for this public endpoint; it must not
        // require a separate account JWT before the sharing service can explain
        // why the token is invalid, revoked, or expired.
        if (path.equals("/api/shares/redeem")) return chain.filter(exchange);
        AuthenticatedPrincipal jwtPrincipal = exchange.getAttribute(AuthenticatedPrincipal.EXCHANGE_ATTRIBUTE);
        if (jwtPrincipal == null) return reject(exchange, HttpStatus.UNAUTHORIZED);
        if (path.startsWith("/api/security/step-up") || path.startsWith("/api/security/verification-challenges")) {
            return chain.filter(exchange);
        }
        if (path.equals("/api/me/actions/invalidate-tokens")) return chain.filter(exchange);
        PlatformPermission permission = permission(exchange.getRequest().getMethod().name(), path);
        if (!hasPermission(jwtPrincipal, permission)) {
            return rejectDenied(exchange, jwtPrincipal, permission, AuditRiskLevel.SENSITIVE);
        }
        SecurityPolicy securityPolicy = policy(permission);
        Mono<Void> currentAuthorization = accessControl.require(jwtPrincipal.actorId(),
            jwtPrincipal.verificationLevel(), jwtPrincipal.verificationExpiresAt(), securityPolicy);
        if (currentAuthorization != null) {
            // 只把授权判定失败收敛为 403；下游 Handler 的异常必须保持原样（通常为 5xx），
            // 否则任何业务/映射错误都会被伪装成 Forbidden，掩盖真实故障。
            return currentAuthorization.then(Mono.defer(() -> chain.filter(exchange)))
                .onErrorResume(ForbiddenException.class, error -> rejectDenied(exchange, jwtPrincipal,
                    permission, securityPolicy.requireFreshVerification() ? AuditRiskLevel.HIGH : AuditRiskLevel.SENSITIVE));
        }
        return chain.filter(exchange);
    }

    private boolean isResourcePermission(PlatformPermission permission) {
        return permission == PlatformPermission.RESOURCE_READ
            || permission == PlatformPermission.RESOURCE_WRITE
            || permission == PlatformPermission.RESOURCE_DELETE
            || permission == PlatformPermission.RESOURCE_DOWNLOAD
            || permission == PlatformPermission.RESOURCE_SHARE;
    }

    private boolean hasPermission(AuthenticatedPrincipal principal, PlatformPermission required) {
        if (principal.permissions().contains(required.key())) return true;
        return (required == PlatformPermission.SYSTEM_USER_READ
                && principal.permissions().contains(PlatformPermission.SYSTEM_USER_MANAGE.key()))
            || (required == PlatformPermission.SYSTEM_ROLE_READ
                && principal.permissions().contains(PlatformPermission.SYSTEM_ROLE_MANAGE.key()));
    }

    private PlatformPermission permission(String method, String path) {
        PlatformPermission taskPermission = backgroundTaskPermission(method, path);
        if (taskPermission != null) {
            return taskPermission;
        }
        boolean read = "GET".equals(method) || "HEAD".equals(method);
        // Identity and access control: match complete route prefixes, never substrings.
        if (isPath(path, "/api/users") || isPath(path, "/api/admin/users")) {
            if (path.contains("/roles")) return PlatformPermission.SYSTEM_ROLE_MANAGE;
            return read ? PlatformPermission.SYSTEM_USER_READ : PlatformPermission.SYSTEM_USER_MANAGE;
        }
        if (isPath(path, "/api/roles") || isPath(path, "/api/admin/roles")) {
            return read ? PlatformPermission.SYSTEM_ROLE_READ : PlatformPermission.SYSTEM_ROLE_MANAGE;
        }
        if (isPath(path, "/api/permissions") || isPath(path, "/api/admin/permissions")) {
            return PlatformPermission.SYSTEM_ROLE_READ;
        }
        if (isPath(path, "/api/audit-events") || isPath(path, "/api/admin/audit-events")) {
            return PlatformPermission.SYSTEM_AUDIT_READ;
        }
        // Admin observability and maintenance surfaces must never fall back to resource.*.
        if (isPath(path, "/api/admin/backup")) {
            return read ? PlatformPermission.BACKUP_READ : PlatformPermission.BACKUP_MANAGE;
        }
        if (isPath(path, "/api/admin/search")) {
            return read ? PlatformPermission.SYSTEM_DIAGNOSTICS_READ : PlatformPermission.SYSTEM_DIAGNOSTICS_MANAGE;
        }
        if (isPath(path, "/api/health/operations")) return PlatformPermission.SYSTEM_DIAGNOSTICS_READ;
        if (isPath(path, "/api/admin/integration/events")) {
            return read ? PlatformPermission.INTEGRATION_READ : PlatformPermission.INTEGRATION_MANAGE;
        }
        if (isPath(path, "/api/plugins")) {
            return read ? PlatformPermission.SYSTEM_PLUGIN_READ : PlatformPermission.SYSTEM_PLUGIN_MANAGE;
        }
        // Storage administration and maintenance.
        if (isPath(path, "/api/admin/attachments")) return PlatformPermission.STORAGE_ATTACHMENT_MANAGE;
        if (isPath(path, "/api/admin/delivery-providers") || path.contains("/delivery-bindings")) {
            return read ? PlatformPermission.STORAGE_DELIVERY_READ : PlatformPermission.STORAGE_DELIVERY_MANAGE;
        }
        if (isPath(path, "/api/admin/storage-providers") || isPath(path, "/api/storage/providers")) {
            return read ? PlatformPermission.STORAGE_PROVIDER_READ : PlatformPermission.STORAGE_PROVIDER_MANAGE;
        }
        if (isPath(path, "/api/storage/gc")) {
            return read ? PlatformPermission.STORAGE_MAINTENANCE_READ
                : PlatformPermission.STORAGE_MAINTENANCE_MANAGE;
        }
        if (isPath(path, "/api/storage/blobs") || isPath(path, "/api/admin/blobs")) {
            if (path.endsWith("/actions/verify")) return PlatformPermission.STORAGE_PROVIDER_MANAGE;
            return read ? PlatformPermission.STORAGE_MAINTENANCE_READ
                : PlatformPermission.STORAGE_MAINTENANCE_MANAGE;
        }
        if (isPath(path, "/api/storage/placements")) return PlatformPermission.STORAGE_TIERING_MANAGE;
        if (path.contains("restore-budget")) return PlatformPermission.STORAGE_TIERING_MANAGE;
        if (isPath(path, "/api/storage/restore-operations")) return PlatformPermission.STORAGE_RESTORE_MANAGE;
        if (path.contains("/restore-requests")) {
            return "POST".equals(method) && (path.endsWith("/restore-requests")
                || path.endsWith("/restore-requests/attachments"))
                ? PlatformPermission.STORAGE_RESTORE_REQUEST : PlatformPermission.STORAGE_RESTORE_READ;
        }
        // Ingestion owns the whole route family, including metadata sync sources and scan runs.
        if (isPath(path, "/api/ingestion") || isPath(path, "/api/metadata/sync-sources")) {
            return read ? PlatformPermission.INGESTION_READ : PlatformPermission.INGESTION_SOURCE_MANAGE;
        }
        // Attachment playback sub-resources: only reads may use resource.read.
        if (path.contains("/availability") || path.contains("/delivery-grants")
            || path.contains("/delivery-leases") || path.contains("/content")) {
            return read ? PlatformPermission.RESOURCE_READ : PlatformPermission.RESOURCE_WRITE;
        }
        if (isPath(path, "/api/delivery-leases")) {
            return read ? PlatformPermission.RESOURCE_READ : PlatformPermission.RESOURCE_WRITE;
        }
        // Unknown admin routes fail closed with an admin-level capability, not resource.*.
        if (isPath(path, "/api/admin")) {
            return read ? PlatformPermission.SYSTEM_DIAGNOSTICS_READ : PlatformPermission.SYSTEM_DIAGNOSTICS_MANAGE;
        }
        if (read) return PlatformPermission.RESOURCE_READ;
        if ("DELETE".equals(method)) return PlatformPermission.RESOURCE_DELETE;
        return PlatformPermission.RESOURCE_WRITE;
    }

    private static boolean isPath(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    /** 任务是泛化入口，必须使用独立于普通资源的平台任务权限，禁止回退到 resource.read/write。 */
    private PlatformPermission backgroundTaskPermission(String method, String path) {
        if (!path.equals("/api/background-tasks") && !path.startsWith("/api/background-tasks/")) {
            return null;
        }
        if ("GET".equals(method)) {
            return PlatformPermission.PLATFORM_TASK_READ;
        }
        if ("DELETE".equals(method) || path.endsWith("/actions/cancel")) {
            return PlatformPermission.PLATFORM_TASK_CANCEL;
        }
        if (path.endsWith("/actions/retry")) {
            return PlatformPermission.PLATFORM_TASK_RETRY;
        }
        if (path.endsWith("/actions/progress")) {
            return PlatformPermission.PLATFORM_TASK_SUBMIT;
        }
        if (path.equals("/api/background-tasks")) {
            return PlatformPermission.PLATFORM_TASK_SUBMIT;
        }
        return PlatformPermission.PLATFORM_TASK_SUBMIT;
    }

    private SecurityPolicy policy(PlatformPermission permission) {
        boolean highRisk = permission == PlatformPermission.SYSTEM_USER_MANAGE
            || permission == PlatformPermission.SYSTEM_ROLE_MANAGE
            || permission == PlatformPermission.SYSTEM_SESSION_MANAGE
            || permission == PlatformPermission.STORAGE_PROVIDER_MANAGE
            || permission == PlatformPermission.STORAGE_DELIVERY_MANAGE
            || permission == PlatformPermission.STORAGE_TIERING_MANAGE
            || permission == PlatformPermission.STORAGE_RESTORE_MANAGE
            || permission == PlatformPermission.INGESTION_SOURCE_MANAGE
            || permission == PlatformPermission.PLATFORM_TASK_SUBMIT
            || permission == PlatformPermission.PLATFORM_TASK_CANCEL
            || permission == PlatformPermission.PLATFORM_TASK_RETRY
            || permission == PlatformPermission.BACKUP_MANAGE
            || permission == PlatformPermission.STORAGE_MAINTENANCE_MANAGE
            || permission == PlatformPermission.SYSTEM_DIAGNOSTICS_MANAGE
            || permission == PlatformPermission.INTEGRATION_MANAGE
            || permission == PlatformPermission.SYSTEM_PLUGIN_MANAGE;
        SecurityVerificationLevel minimumSvl = permission == PlatformPermission.STORAGE_PROVIDER_MANAGE
            ? (smsOtpEnabled ? SecurityVerificationLevel.SVL_3 : SecurityVerificationLevel.SVL_2)
            : permission == PlatformPermission.SYSTEM_USER_MANAGE
            ? SecurityVerificationLevel.SVL_1
            : highRisk ? SecurityVerificationLevel.SVL_2 : SecurityVerificationLevel.SVL_0;
        return new SecurityPolicy("resource.http", permission, minimumSvl, highRisk);
    }

    private boolean hasDeliveryGrant(ServerWebExchange exchange) {
        String header = exchange.getRequest().getHeaders().getFirst("X-Ikaros-Delivery-Grant");
        String query = exchange.getRequest().getQueryParams().getFirst("delivery_grant");
        return (header != null && !header.isBlank()) || (query != null && !query.isBlank());
    }

    private boolean isAttachmentContentPath(String path) {
        return (path.startsWith("/api/attachments/") || path.startsWith("/api/attachments/"))
            && path.endsWith("/content");
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        String body = "{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
            + "\",\"status\":" + status.value() + ",\"code\":\""
            + (status == HttpStatus.UNAUTHORIZED ? "authentication.required" : "authorization.denied") + "\"}";
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory()
            .wrap(body.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    private Mono<Void> rejectDenied(ServerWebExchange exchange, AuthenticatedPrincipal principal,
                                    PlatformPermission permission, AuditRiskLevel riskLevel) {
        if (auditService == null) return reject(exchange, HttpStatus.FORBIDDEN);
        String details = "{\"permission\":\"" + permission.key() + "\"}";
        return auditService.record(new AuditEventCommand(AuditActorType.USER, principal.actorId(),
                "authorization.request", "HTTP_OPERATION", null, AuditResult.DENIED, riskLevel, details, 1, null))
            .onErrorResume(ignored -> Mono.empty())
            .then(reject(exchange, HttpStatus.FORBIDDEN));
    }
}
