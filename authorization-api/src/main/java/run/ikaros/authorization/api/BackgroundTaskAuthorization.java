package run.ikaros.authorization.api;

import java.time.Instant;
import java.util.UUID;
import reactor.core.publisher.Mono;
import run.ikaros.authentication.api.SecurityVerificationLevel;

/** 授权模块向后台任务提交入口公开的类型级权限校验能力。 */
public interface BackgroundTaskAuthorization {
    /**
     * 校验当前主体是否同时拥有通用提交能力与目标 Task 类型所需的领域权限。
     *
     * @param actorId 当前认证主体
     * @param verificationLevel 当前 Token / Verification Grant 的安全验证等级
     * @param verificationExpiresAt 当前验证保证到期时间
     * @param taskType 任务类型
     * @return 校验通过时的完成信号，失败时返回拒绝异常
     */
    Mono<Void> requireSubmit(UUID actorId, SecurityVerificationLevel verificationLevel,
                             Instant verificationExpiresAt, String taskType);
}
