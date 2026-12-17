package run.ikaros.operations.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;
import run.ikaros.common.ConflictException;

class BackgroundTaskActorBindingTest {
    @Test
    void bindsActorFromContextAndOverridesForgedPayloadActorFields() {
        InMemoryBackgroundTaskService service = new InMemoryBackgroundTaskService();
        UUID actor = UUID.randomUUID();
        UUID victim = UUID.randomUUID();
        UUID taskId = service.submit(actor, "ingestion.scan",
            Map.of("actor_id", victim.toString(), "requested_by", victim.toString()), "bind-once")
            .block().id();
        var task = service.get(taskId).block();
        assertEquals(actor, task.actorId());
        assertEquals(actor.toString(), task.payload().get("actor_id"));
        assertEquals(actor.toString(), task.payload().get("requested_by"));
        assertNotEquals(victim, task.actorId());
    }

    @Test
    void preservesActorAcrossClaimAndComplete() {
        InMemoryBackgroundTaskService service = new InMemoryBackgroundTaskService();
        UUID actor = UUID.randomUUID();
        UUID taskId = service.submit(actor, "photo.thumbnail", Map.of(), "actor-history").block().id();
        var claimed = service.claim("runner-1", Duration.ofSeconds(60)).block();
        assertEquals(actor, claimed.actorId());
        var completed = service.complete(taskId, claimed.leaseToken(), Map.of("ok", true)).block();
        assertEquals(actor, completed.actorId());
    }

    @Test
    void doesNotReuseAnotherActorsIdempotencyKey() {
        InMemoryBackgroundTaskService service = new InMemoryBackgroundTaskService();
        UUID actor = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        service.submit(actor, "photo.thumbnail", Map.of(), "same-key").block();
        StepVerifier.create(service.submit(other, "photo.thumbnail", Map.of(), "same-key"))
            .expectError(ConflictException.class).verify();
    }
}
