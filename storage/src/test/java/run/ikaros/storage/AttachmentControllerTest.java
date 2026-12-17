package run.ikaros.storage;

import run.ikaros.storage.api.*;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.ikaros.common.PageResponse;

/** 验证身份级附件列表的条件分页入口与内容读取。 */
class AttachmentControllerTest {
    private StorageService storageService;
    private AttachmentContentReader contentReader;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        storageService = mock(StorageService.class);
        contentReader = mock(AttachmentContentReader.class);
        client = WebTestClient.bindToController(new AttachmentController(storageService,
            contentReader,
            mock(DeliveryGrantService.class), mock(AttachmentPreviewService.class))).build();
    }

    @Test
    void listsAllAttachmentsWhenResourceFilterIsBlank() {
        UUID actorId = UUID.randomUUID();
        when(storageService.listPage(actorId, null, 2, 10))
            .thenReturn(Mono.just(new PageResponse<>(List.of(), 0, 2, 10)));

        client.get().uri("/api/attachments?resourceId=&page=2&size=10")
            .header("X-Ikaros-Actor-Id", actorId.toString())
            .exchange()
            .expectStatus().isOk();

        verify(storageService).listPage(eq(actorId), eq(null), eq(2), eq(10));
    }

    @Test
    void readsAttachmentContentDirectlyWithoutRedirectingToStoredUrl() {
        UUID actorId = UUID.randomUUID();
        UUID attachmentId = UUID.randomUUID();
        DataBuffer body = DefaultDataBufferFactory.sharedInstance.wrap("data".getBytes(StandardCharsets.UTF_8));
        when(contentReader.readContent(actorId, attachmentId, null)).thenReturn(Mono.just(new StorageContent(
            Flux.just(body), "video/mp4", 4, 4, 0, 3, false)));

        client.get().uri("/api/attachments/" + attachmentId + "/content")
            .header("X-Ikaros-Actor-Id", actorId.toString())
            .exchange()
            .expectStatus().isOk()
            .expectHeader().doesNotExist("Location");

        verify(contentReader).readContent(eq(actorId), eq(attachmentId), eq(null));
    }
}
