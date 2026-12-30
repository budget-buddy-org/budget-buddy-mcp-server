package com.budget.buddy.budget_buddy_mcp_server;

import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

final class BudgetBuddyClient {
  private final ApiTokenExchange tokenExchange;
  private final RestClient api;

  BudgetBuddyClient(ApiTokenExchange tokenExchange, RestClient api) {
    this.tokenExchange = tokenExchange;
    this.api = api;
  }

  <T> T get(McpTransportContext context, Function<String, T> request) {
    return execute(context, request);
  }

  <T> T get(McpTransportContext context, Class<T> type, Function<UriBuilder, URI> uri) {
    return execute(
        context,
        token ->
            api.get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve()
                .requiredBody(type));
  }

  <T> T post(McpTransportContext context, Class<T> type, String path, Object body) {
    return execute(
        context,
        token ->
            api.post()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .body(body)
                .retrieve()
                .requiredBody(type));
  }

  <T> T put(McpTransportContext context, Class<T> type, String path, UUID id, Object body) {
    return execute(
        context,
        token ->
            api.put()
                .uri(path, id)
                .headers(headers -> headers.setBearerAuth(token))
                .body(body)
                .retrieve()
                .requiredBody(type));
  }

  private <T> T execute(McpTransportContext context, Function<String, T> request) {
    try {
      var token = tokenExchange.exchange((Jwt) context.get(Jwt.class.getName()));
      return request.apply(token.getTokenValue());
    } catch (RuntimeException _) {
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException(
          "Could not confirm the Budget Buddy request. Check the current data before retrying.");
    }
  }
}
