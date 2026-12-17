package run.ikaros.authorization;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import run.ikaros.authentication.api.SecurityVerificationLevel;
import run.ikaros.authorization.api.BackgroundTaskAuthorization;
import run.ikaros.authorization.api.PlatformPermission;

/**
 * 泛化后台任务入口的类型白名单与二次授权。
 * 泛化入口只能提交已注册 Handler 的任务类型，并且必须在 {@code platform.task.submit}
 * 之外同时具备该任务类型对应领域权限，避免绕过各领域既有的 .manage / step-up 门禁。
 */
@Service
public class DefaultBackgroundTaskAuthorization implements BackgroundTaskAuthorization {
    private static final Map<String, PlatformPermission> TASK_PERMISSIONS = Map.of(
        "ingestion.scan", PlatformPermission.INGESTION_SOURCE_MANAGE,
        "photo.thumbnail", PlatformPermission.RESOURCE_WRITE,
        "storage.blob-gc", PlatformPermission.STORAGE_PROVIDER_MANAGE,
        "storage.delivery-provider-probe", PlatformPermission.STORAGE_DELIVERY_MANAGE,
        "storage.delivery-provider-rotate-signing-key", PlatformPermission.STORAGE_DELIVERY_MANAGE,
        "storage.placement.tiering", PlatformPermission.STORAGE_TIERING_MANAGE,
        "storage.provider-drain", PlatformPermission.STORAGE_PROVIDER_MANAGE,
        "storage.restore", PlatformPermission.STORAGE_RESTORE_MANAGE);

    private final AccessControlService accessControl;
    private final boolean smsOtpEnabled;

    public DefaultBackgroundTaskAuthorization(AccessControlService accessControl) {
        this(accessControl, false);
    }

    @Autowired
    public DefaultBackgroundTaskAuthorization(AccessControlService accessControl,
        @Value("${ikaros.security.verification.sms.enabled:false}") boolean smsOtpEnabled) {
        this.accessControl = accessControl;
        this.smsOtpEnabled = smsOtpEnabled;
    }

    @Override
    public Mono<Void> requireSubmit(UUID actorId, SecurityVerificationLevel verificationLevel,
                                    Instant verificationExpiresAt, String taskType) {
        PlatformPermission typePermission = taskType == null ? null : TASK_PERMISSIONS.get(taskType.trim());
        if (typePermission == null) {
            return Mono.error(new IllegalArgumentException("不支持的 Task 类型"));
        }
        SecurityPolicy submitPolicy = new SecurityPolicy("background-task.submit",
            PlatformPermission.PLATFORM_TASK_SUBMIT, SecurityVerificationLevel.SVL_0, false);
        return accessControl.require(actorId, verificationLevel, verificationExpiresAt, submitPolicy)
            .then(accessControl.require(actorId, verificationLevel, verificationExpiresAt,
                typePolicy(typePermission)));
    }

    private SecurityPolicy typePolicy(PlatformPermission permission) {
        boolean highRisk = permission == PlatformPermission.SYSTEM_USER_MANAGE
            || permission == PlatformPermission.SYSTEM_ROLE_MANAGE
            || permission == PlatformPermission.SYSTEM_SESSION_MANAGE
            || permission == PlatformPermission.STORAGE_PROVIDER_MANAGE
            || permission == PlatformPermission.STORAGE_DELIVERY_MANAGE
            || permission == PlatformPermission.STORAGE_TIERING_MANAGE
            || permission == PlatformPermission.STORAGE_RESTORE_MANAGE
            || permission == PlatformPermission.INGESTION_SOURCE_MANAGE;
        SecurityVerificationLevel minimumSvl = permission == PlatformPermission.STORAGE_PROVIDER_MANAGE
            ? (smsOtpEnabled ? SecurityVerificationLevel.SVL_3 : SecurityVerificationLevel.SVL_2)
            : permission == PlatformPermission.SYSTEM_USER_MANAGE
            ? SecurityVerificationLevel.SVL_1
            : highRisk ? SecurityVerificationLevel.SVL_2 : SecurityVerificationLevel.SVL_0;
        return new SecurityPolicy("background-task.submit", permission, minimumSvl, highRisk);
    }
}
