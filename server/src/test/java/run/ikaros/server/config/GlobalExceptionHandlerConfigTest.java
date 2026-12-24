package run.ikaros.server.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class GlobalExceptionHandlerConfigTest {

    @Mock
    private ServerWebExchange exchange;
    @Mock
    private WebFilterChain chain;

    private GlobalExceptionHandlerConfig filter;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        filter = new GlobalExceptionHandlerConfig();
    }

    @Test
    void constructor_noArg_createsInstance() {
        assertThat(filter).isNotNull();
        assertThat(filter).isInstanceOf(GlobalExceptionHandlerConfig.class);
    }

    @Test
    void filter_chainsToNextWhenNoError() {
        // Arrange: chain.filter returns empty Mono (no error)
        when(chain.filter(exchange)).thenReturn(Mono.empty());

        // Act
        Mono<Void> result = filter.filter(exchange, chain);

        // Assert: result should complete successfully without error
        StepVerifier.create(result)
            .verifyComplete();

        verify(chain).filter(exchange);
    }

    @Test
    void filter_accessDenied_shouldReturnForbidden() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/api/v1/role/authorities").build());
        WebFilterChain chain = (currentExchange) ->
            Mono.error(new AccessDeniedException("denied"));

        StepVerifier.create(filter.filter(exchange, chain))
            .verifyComplete();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
