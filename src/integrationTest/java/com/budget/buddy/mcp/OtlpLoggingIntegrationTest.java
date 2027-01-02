package com.budget.buddy.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.budget.buddy.mcp.client.ApiTokenExchange;
import com.budget.buddy.mcp.client.BudgetBuddyClient;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.tracing.Tracer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.HttpServerErrorException;

@DirtiesContext
class OtlpLoggingIntegrationTest extends McpIntegrationTest {
  private static final LinkedBlockingQueue<byte[]> batches = new LinkedBlockingQueue<>();
  private static HttpServer receiver;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) throws IOException {
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.createContext(
        "/v1/logs",
        exchange -> {
          try (exchange) {
            batches.add(exchange.getRequestBody().readAllBytes());
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
          }
        });
    receiver.start();
    registry.add("management.logging.export.otlp.enabled", () -> true);
    registry.add(
        "management.opentelemetry.logging.export.otlp.endpoint",
        () -> "http://127.0.0.1:" + receiver.getAddress().getPort() + "/v1/logs");
    registry.add("management.tracing.export.enabled", () -> true);
    registry.add("management.tracing.export.otlp.enabled", () -> false);
  }

  @AfterAll
  static void stopReceiver() {
    receiver.stop(0);
  }

  @MockitoBean private ApiTokenExchange exchange;

  @Test
  void exportsCorrelatedApiStatusWithoutCredentialsOrResponseBody(
      @Autowired BudgetBuddyClient client, @Autowired Tracer tracer) throws Exception {
    var context = mock(McpTransportContext.class);
    var caller =
        Jwt.withTokenValue("private-caller").header("alg", "none").subject("private-user").build();
    var delegated =
        Jwt.withTokenValue("private-api").header("alg", "none").subject("private-user").build();
    when(context.get(Jwt.class.getName())).thenReturn(caller);
    when(exchange.exchange(caller)).thenReturn(delegated);
    var span = tracer.nextSpan().name("logging-test").start();
    try (var scope = tracer.withSpan(span);
        var ignored = MDC.putCloseable("userId", "private-user")) {
      assertThatThrownBy(() ->
              client.execute(
                  context,
                  (api, authorization) -> {
                    throw new HttpServerErrorException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "private-error",
                        "private-body".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8);
                  }))
          .isInstanceOf(IllegalStateException.class);
    } finally {
      span.end();
    }

    var batch = batches.poll(15, TimeUnit.SECONDS);
    assertThat(batch).isNotNull();
    assertThat(new String(batch, StandardCharsets.ISO_8859_1))
        .contains(BudgetBuddyClient.class.getName(), "Budget Buddy API returned HTTP 503")
        .doesNotContain("private-");
    assertThat(HexFormat.of().formatHex(batch))
        .contains(span.context().traceId(), span.context().spanId());
  }
}
