package com.budget.buddy.mcp.client;

import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Objects;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** Exchanges the authenticated caller's token for one API invocation. */
@Component
public final class BudgetBuddyClient {
  private static final Logger log = LoggerFactory.getLogger(BudgetBuddyClient.class);
  private final ApiTokenExchange tokenExchange;
  private final BudgetBuddyApi api;

  public BudgetBuddyClient(ApiTokenExchange tokenExchange, BudgetBuddyApi api) {
    this.tokenExchange = tokenExchange;
    this.api = api;
  }

  public <T> T execute(
      McpTransportContext context, BiFunction<BudgetBuddyApi, String, T> operation) {
    try {
      var token = tokenExchange.exchange((Jwt) context.get(Jwt.class.getName()));
      return Objects.requireNonNull(operation.apply(api, "Bearer " + token.getTokenValue()));
    } catch (RuntimeException _) {
      log.warn("MCP could not confirm the Budget Buddy request");
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException(
          "Could not confirm the Budget Buddy request. Check the current data before retrying.");
    }
  }
}
