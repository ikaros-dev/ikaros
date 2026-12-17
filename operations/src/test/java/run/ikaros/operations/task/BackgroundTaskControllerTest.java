package run.ikaros.operations.task;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.authentication.api.AuthenticatedPrincipal;
import run.ikaros.authorization.api.BackgroundTaskAuthorization;
import run.ikaros.common.ForbiddenException;
import run.ikaros.operations.api.BackgroundTask;
import run.ikaros.operations.api.SubmitBackgroundTaskRequest;
import run.ikaros.operations.api.TaskStatus;

class BackgroundTaskControllerTest {
    @Test
    void submitsDurablyAndReturnsAcceptedLocation() {
        BackgroundTaskOperations service = mock(BackgroundTaskOperations.class);
        BackgroundTaskAuthorization authorization = mock(BackgroundTaskAuthorization.class);
        UUID actorId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        BackgroundTask task = new BackgroundTask(id, "import", TaskStatus.PENDING, Map.of(), "request-1",
            Instant.now(), null, null, null, null, 0, null, Map.of(), Map.of(), Instant.now(), Instant.now(), null, actorId);
        when(authorization.requireSubmit(eq(actorId), any(), any(), eq("import"))).thenReturn(Mono.empty());
        when(service.submit(eq(actorId), eq("import"), eq(Map.of("source", "drive")), eq("request-1")))
            .thenReturn(Mono.just(task));

        StepVerifier.create(new BackgroundTaskController(service, authorization).submit(actorId, "request-1",
                new SubmitBackgroundTaskRequest("import", Map.of("source", "drive")), exchange(actorId)))
            .assertNext(response -> {
                org.junit.jupiter.api.Assertions.assertEquals(202, response.getStatusCode().value());
                org.junit.jupiter.api.Assertions.assertEquals("/api/background-tasks/" + id,
                    response.getHeaders().getLocation().toString());
                org.junit.jupiter.api.Assertions.assertEquals(id, response.getBody().id());
                org.junit.jupiter.api.Assertions.assertEquals(actorId, response.getBody().actorId());
            })
            .verifyComplete();
        verify(authorization).requireSubmit(eq(actorId), any(), any(), eq("import"));
        verify(service).submit(actorId, "import", Map.of("source", "drive"), "request-1");
    }

    @Test
    void rejectsNullRequestBeforeCallingService() {
        BackgroundTaskOperations service = mock(BackgroundTaskOperations.class);
        BackgroundTaskAuthorization authorization = mock(BackgroundTaskAuthorization.class);
        StepVerifier.create(new BackgroundTaskController(service, authorization).submit(UUID.randomUUID(), null, null,
                exchange(UUID.randomUUID())))
            .expectError(IllegalArgumentException.class)
            .verify();
        verify(service, never()).submit(any(UUID.class), any(), any(), any());
    }

    @Test
    void doesNotSubmitWhenTypeAuthorizationRejects() {
        BackgroundTaskOperations service = mock(BackgroundTaskOperations.class);
        BackgroundTaskAuthorization authorization = mock(BackgroundTaskAuthorization.class);
        UUID actorId = UUID.randomUUID();
        when(authorization.requireSubmit(eq(actorId), any(), any(), eq("storage.delivery-provider-rotate-signing-key")))
            .thenReturn(Mono.error(new ForbiddenException("not allowed")));

        StepVerifier.create(new BackgroundTaskController(service, authorization).submit(actorId, "request-1",
                new SubmitBackgroundTaskRequest("storage.delivery-provider-rotate-signing-key", Map.of()),
                exchange(actorId)))
            .expectError(ForbiddenException.class)
            .verify();
        verify(service, never()).submit(any(UUID.class), any(), any(), any());
    }

    @Test
    void exposesAttemptHistoryForAnExistingTask() {
        BackgroundTaskOperations service = mock(BackgroundTaskOperations.class);
        UUID taskId = UUID.randomUUID();
        BackgroundTaskAttemptEntity attempt = new BackgroundTaskAttemptEntity(UUID.randomUUID(), taskId, 1,
            "LEASE_LOST", "runner", Instant.now(), Instant.now(), Instant.now(), Instant.now(),
            "LEASE_LOST", Instant.now());
        when(service.attempts(taskId)).thenReturn(Flux.just(attempt));

        StepVerifier.create(new BackgroundTaskController(service, mock(BackgroundTaskAuthorization.class)).attempts(taskId))
            .assertNext(value -> org.junit.jupiter.api.Assertions.assertEquals("LEASE_LOST", value.status()))
            .verifyComplete();
        verify(service).attempts(taskId);
    }

    private MockServerWebExchange exchange(UUID actorId) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/background-tasks").build());
        exchange.getAttributes().put(AuthenticatedPrincipal.EXCHANGE_ATTRIBUTE,
            new AuthenticatedPrincipal(actorId, UUID.randomUUID(), 0L, List.of("platform.task.submit")));
        return exchange;
    }
}
