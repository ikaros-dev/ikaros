package run.ikaros.operations.task;

import java.time.Instant;
import java.util.UUID;
import io.r2dbc.postgresql.codec.Json;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

@Table("background_task")
public record BackgroundTaskEntity(@Id UUID id, @Column("task_type") String taskType, String status,
    @Column("payload") Json payload, @Column("idempotency_key") String idempotencyKey,
    @Column("available_at") Instant availableAt, @Column("timeout_at") Instant timeoutAt,
    @Column("lease_owner") String leaseOwner,
    @Column("lease_token") UUID leaseToken, @Column("lease_expires_at") Instant leaseExpiresAt,
    int attempt, @Column("cancel_requested_at") Instant cancelRequestedAt,
    @Column("progress") Json progress, @Column("result_summary") Json result,
    @Column("created_at") Instant createdAt, @Column("updated_at") Instant updatedAt,
    @Column("parent_task_id") UUID parentTaskId, @Column("actor_id") UUID actorId, @Version Long version) {
    public BackgroundTaskEntity(UUID id, String taskType, String status, String payload, String idempotencyKey,
        Instant availableAt, Instant timeoutAt, String leaseOwner, UUID leaseToken, Instant leaseExpiresAt,
        int attempt, Instant cancelRequestedAt, String progress, String result, Instant createdAt,
        Instant updatedAt, UUID parentTaskId) {
        this(id, taskType, status, Json.of(payload == null ? "{}" : payload), idempotencyKey, availableAt, timeoutAt,
            leaseOwner, leaseToken, leaseExpiresAt, attempt, cancelRequestedAt,
            Json.of(progress == null ? "{}" : progress), Json.of(result == null ? "{}" : result), createdAt, updatedAt,
            parentTaskId, null, null);
    }

    public BackgroundTaskEntity(UUID id, String taskType, String status, Json payload, String idempotencyKey,
        Instant availableAt, Instant timeoutAt, String leaseOwner, UUID leaseToken, Instant leaseExpiresAt,
        int attempt, Instant cancelRequestedAt, Json progress, Json result, Instant createdAt,
        Instant updatedAt, UUID parentTaskId) {
        this(id, taskType, status, payload, idempotencyKey, availableAt, timeoutAt, leaseOwner, leaseToken,
            leaseExpiresAt, attempt, cancelRequestedAt, progress, result, createdAt, updatedAt, parentTaskId, null, null);
    }

    /** 兼容旧调用方的版本化构造器；新代码应显式传入 actorId。 */
    public BackgroundTaskEntity(UUID id, String taskType, String status, Json payload, String idempotencyKey,
        Instant availableAt, Instant timeoutAt, String leaseOwner, UUID leaseToken, Instant leaseExpiresAt,
        int attempt, Instant cancelRequestedAt, Json progress, Json result, Instant createdAt,
        Instant updatedAt, UUID parentTaskId, Long version) {
        this(id, taskType, status, payload, idempotencyKey, availableAt, timeoutAt, leaseOwner, leaseToken,
            leaseExpiresAt, attempt, cancelRequestedAt, progress, result, createdAt, updatedAt, parentTaskId, null, version);
    }

    public BackgroundTaskEntity(UUID id, String taskType, String status, Json payload, String idempotencyKey,
        Instant availableAt, Instant timeoutAt, String leaseOwner, UUID leaseToken, Instant leaseExpiresAt,
        int attempt, Instant cancelRequestedAt, Json progress, Json result, Instant createdAt,
        Instant updatedAt, UUID parentTaskId, UUID actorId) {
        this(id, taskType, status, payload, idempotencyKey, availableAt, timeoutAt, leaseOwner, leaseToken,
            leaseExpiresAt, attempt, cancelRequestedAt, progress, result, createdAt, updatedAt, parentTaskId, actorId, null);
    }
}
