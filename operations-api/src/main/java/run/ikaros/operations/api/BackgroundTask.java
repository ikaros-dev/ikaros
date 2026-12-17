package run.ikaros.operations.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record BackgroundTask(UUID id, String taskType, TaskStatus status, Map<String, Object> payload,
    String idempotencyKey, Instant availableAt, Instant timeoutAt, String leaseOwner,
    UUID leaseToken, Instant leaseExpiresAt, int attempt, Instant cancelRequestedAt,
    Map<String, Object> progress, Map<String, Object> result,
    Instant createdAt, Instant updatedAt, UUID parentTaskId, UUID actorId) {
    public BackgroundTask {
        payload = Map.copyOf(payload == null ? Map.of() : payload);
        progress = Map.copyOf(progress == null ? Map.of() : progress);
        result = Map.copyOf(result == null ? Map.of() : result);
    }

    /** 兼容既有调用方的构造器；未提供 actorId 时任务为系统任务。 */
    public BackgroundTask(UUID id, String taskType, TaskStatus status, Map<String, Object> payload,
        String idempotencyKey, Instant availableAt, Instant timeoutAt, String leaseOwner,
        UUID leaseToken, Instant leaseExpiresAt, int attempt, Instant cancelRequestedAt,
        Map<String, Object> progress, Map<String, Object> result,
        Instant createdAt, Instant updatedAt, UUID parentTaskId) {
        this(id, taskType, status, payload, idempotencyKey, availableAt, timeoutAt, leaseOwner,
            leaseToken, leaseExpiresAt, attempt, cancelRequestedAt, progress, result,
            createdAt, updatedAt, parentTaskId, null);
    }
}
