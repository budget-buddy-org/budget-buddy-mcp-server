package com.budget.buddy.budget_buddy_mcp_server;

import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.util.function.Function;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

record BudgetBuddyClient(ApiTokenExchange exchange, RestClient api) {
  <T> T get(McpTransportContext context, Class<T> type, Function<UriBuilder, URI> uri) {
    try {
      var token = exchange.exchange((Jwt) context.get(Jwt.class.getName()));
      return api.get()
          .uri(uri)
          .headers(headers -> headers.setBearerAuth(token))
          .retrieve()
          .requiredBody(type);
    } catch (RuntimeException failure) {
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException("Could not retrieve the requested Budget Buddy data.");
    }
  }
}
