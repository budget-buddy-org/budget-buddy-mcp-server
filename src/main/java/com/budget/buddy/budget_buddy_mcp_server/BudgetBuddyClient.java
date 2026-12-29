package com.budget.buddy.budget_buddy_mcp_server;

import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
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

  <T> T get(McpTransportContext context, Class<T> type, Function<UriBuilder, URI> uri) {
    try {
      var token = tokenExchange.exchange((Jwt) context.get(Jwt.class.getName()));
      return api.get()
          .uri(uri)
          .headers(headers -> headers.setBearerAuth(token.getTokenValue()))
          .retrieve()
          .requiredBody(type);
    } catch (RuntimeException _) {
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException("Could not retrieve the requested Budget Buddy data.");
    }
  }
}
