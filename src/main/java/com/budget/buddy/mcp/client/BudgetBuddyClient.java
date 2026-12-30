package com.budget.buddy.mcp.client;

import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

public final class BudgetBuddyClient {
  private final ApiTokenExchange tokenExchange;
  private final RestClient api;

  public BudgetBuddyClient(ApiTokenExchange tokenExchange, RestClient api) {
    this.tokenExchange = tokenExchange;
    this.api = api;
  }

  public <T> T get(McpTransportContext context, Class<T> type, Function<UriBuilder, URI> uri) {
    return execute(context, type, api.get().uri(uri));
  }

  public <T> T post(McpTransportContext context, Class<T> type, String path, Object body) {
    return execute(context, type, api.post().uri(path).body(body));
  }

  public <T> T put(McpTransportContext context, Class<T> type, String path, UUID id, Object body) {
    return execute(context, type, api.put().uri(path, id).body(body));
  }

  private <T> T execute(
      McpTransportContext context, Class<T> type, RestClient.RequestHeadersSpec<?> request) {
    try {
      var token = tokenExchange.exchange((Jwt) context.get(Jwt.class.getName()));
      return request
          .headers(headers -> headers.setBearerAuth(token.getTokenValue()))
          .retrieve()
          .requiredBody(type);
    } catch (RuntimeException _) {
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException(
          "Could not confirm the Budget Buddy request. Check the current data before retrying.");
    }
  }
}
