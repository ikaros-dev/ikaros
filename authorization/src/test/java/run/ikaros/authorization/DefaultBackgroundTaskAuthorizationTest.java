package run.ikaros.authorization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import run.ikaros.authentication.api.SecurityVerificationLevel;
import run.ikaros.authorization.api.PlatformPermission;

class DefaultBackgroundTaskAuthorizationTest {
    @Test
    void requiresGenericSubmitPlusTaskTypePermission() {
        AccessControlService accessControl = mock(AccessControlService.class);
        when(accessControl.require(any(), any(), any(), any())).thenReturn(Mono.empty());
        DefaultBackgroundTaskAuthorization authorization = new DefaultBackgroundTaskAuthorization(accessControl, false);
        UUID actor = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(60);

        StepVerifier.create(authorization.requireSubmit(actor, SecurityVerificationLevel.SVL_2, expiresAt,
            "storage.delivery-provider-rotate-signing-key")).verifyComplete();

        ArgumentCaptor<SecurityPolicy> captor = ArgumentCaptor.forClass(SecurityPolicy.class);
        verify(accessControl, times(2)).require(eq(actor), eq(SecurityVerificationLevel.SVL_2), eq(expiresAt), captor.capture());
        List<SecurityPolicy> policies = captor.getAllValues();
        assertEquals(PlatformPermission.PLATFORM_TASK_SUBMIT, policies.get(0).permission());
        assertEquals(PlatformPermission.STORAGE_DELIVERY_MANAGE, policies.get(1).permission());
        assertEquals(true, policies.get(1).requireFreshVerification());
    }

    @Test
    void rejectsUnregisteredTaskTypesBeforeAnyAuthorizationQuery() {
        AccessControlService accessControl = mock(AccessControlService.class);
        DefaultBackgroundTaskAuthorization authorization = new DefaultBackgroundTaskAuthorization(accessControl, false);
        StepVerifier.create(authorization.requireSubmit(UUID.randomUUID(), SecurityVerificationLevel.SVL_2,
                Instant.now(), "storage.delivery-provider-rotate-signing-key;evil"))
            .expectError(IllegalArgumentException.class).verify();
        verify(accessControl, never()).require(any(), any(), any(), any());
    }

    @Test
    void keepsStorageProviderManageStepUpSvl3WhenSmsIsEnabled() {
        AccessControlService accessControl = mock(AccessControlService.class);
        when(accessControl.require(any(), any(), any(), any())).thenReturn(Mono.empty());
        DefaultBackgroundTaskAuthorization authorization = new DefaultBackgroundTaskAuthorization(accessControl, true);
        UUID actor = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(60);
        authorization.requireSubmit(actor, SecurityVerificationLevel.SVL_3, expiresAt, "storage.provider-drain").block();
        ArgumentCaptor<SecurityPolicy> captor = ArgumentCaptor.forClass(SecurityPolicy.class);
        verify(accessControl, times(2)).require(eq(actor), eq(SecurityVerificationLevel.SVL_3), eq(expiresAt), captor.capture());
        assertEquals(SecurityVerificationLevel.SVL_3, captor.getAllValues().get(1).minimumSvl());
    }
}
