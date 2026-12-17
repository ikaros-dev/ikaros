package run.ikaros.storage;

import run.ikaros.storage.api.*;

import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.ikaros.operations.api.BackgroundTask;
import run.ikaros.operations.api.BackgroundTaskDispatcher;
import run.ikaros.operations.api.AuditService;
import run.ikaros.integration.api.DurableEventPublisher;
import run.ikaros.integration.api.EventAppendRequest;

/** storage.blob-gc 的受控执行 Handler；执行时重新判断引用，避免 TOCTOU 删除。 */
@Component
public class BlobGcTaskHandler {
    private final BackgroundTaskDispatcher dispatcher;
    private final StorageService storage;
    private final BlobGarbageCollector collector;
    private final DurableEventPublisher events;
    private final AuditService audit;

    public BlobGcTaskHandler(BackgroundTaskDispatcher dispatcher, StorageService storage,
                             BlobGarbageCollector collector, DurableEventPublisher events, AuditService audit) {
        this.dispatcher = dispatcher; this.storage = storage; this.collector = collector; this.events = events; this.audit = audit;
    }

    @PostConstruct
    void register() {
        dispatcher.register("storage.blob-gc", this::handle);
    }

    Mono<Map<String, Object>> handle(BackgroundTask task) {
        int limit = (int) number(task.payload().get("limit"), 100);
        long age = number(task.payload().get("minimum_age_seconds"), 86400L);
        return storage.findGarbageCollectionCandidates(limit, Duration.ofSeconds(age))
            .flatMapMany(reactor.core.publisher.Flux::fromIterable)
            .flatMap(candidate -> {
                String requested = "{\"blob_id\":\"" + candidate.blobId() + "\",\"task_id\":\"" + task.id() + "\"}";
                return events.append(new EventAppendRequest("storage.blob.gc-requested", 1, "storage", "blob", candidate.blobId(), requested))
                    .then(collector.purge(candidate.blobId()))
                    .flatMap(purgedCount -> audit.record(actorId(task), "blob.gc.purge", "BLOB", candidate.blobId(),
                        "{\"purged_placement_count\":" + purgedCount + ",\"task_id\":\"" + task.id() + "\"}")
                        .then(events.append(new EventAppendRequest("storage.blob.purged", 1, "storage", "blob", candidate.blobId(),
                            "{\"blob_id\":\"" + candidate.blobId() + "\",\"purged_placement_count\":" + purgedCount + "}"))
                            .thenReturn(candidate.blobId())));
            })
            .collectList()
            .map(purged -> {
                Map<String, Object> result = new HashMap<>();
                result.put("purged_count", purged.size());
                result.put("blob_ids", purged.stream().map(Object::toString).toList());
                return result;
            });
    }

    private long number(Object value, long fallback) {
        return value instanceof Number number ? number.longValue() : fallback;
    }

    private UUID actorId(BackgroundTask task) {
        if (task.actorId() != null) return task.actorId();
        Object value = task.payload().get("requested_by");
        if (value == null) return null;
        try {
            return UUID.fromString(value.toString());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
