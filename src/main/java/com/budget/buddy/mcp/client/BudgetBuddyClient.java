package com.budget.buddy.mcp.client;

import io.modelcontextprotocol.common.McpTransportContext;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

/** Exchanges the authenticated caller's token for one API invocation. */
@Component
public final class BudgetBuddyClient {
  private static final Logger log = LoggerFactory.getLogger(BudgetBuddyClient.class);
  private static final String UNCONFIRMED =
      "Could not confirm the Budget Buddy request. Check the current data before retrying.";
  private static final String INVALID = "Check the tool arguments and try again.";
  private static final Set<String> FIELDS =
      Set.of(
          "categoryId",
          "transactionId",
          "amount",
          "type",
          "currency",
          "date",
          "description",
          "name",
          "monthlyBudget",
          "page",
          "size",
          "query",
          "amountMin",
          "amountMax",
          "start",
          "end",
          "sort",
          "month",
          "from",
          "to");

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
    } catch (RuntimeException failure) {
      log.warn("MCP could not confirm the Budget Buddy request");
      // Spring AI exposes the root cause in tool errors. Never propagate OAuth or API response
      // bodies.
      throw new IllegalStateException(
          failure instanceof HttpClientErrorException clientError
              ? message(clientError)
              : UNCONFIRMED);
    }
  }

  private static String message(HttpClientErrorException failure) {
    return switch (failure) {
      case HttpClientErrorException.BadRequest badRequest -> validationMessage(badRequest);
      case HttpClientErrorException.Unauthorized _ ->
          "Budget Buddy authentication failed. Reconnect your account.";
      case HttpClientErrorException.Forbidden _ ->
          "You do not have permission to perform this action.";
      case HttpClientErrorException.NotFound _ ->
          "The requested record is unavailable. Check the ID.";
      case HttpClientErrorException.Conflict _ ->
          "The request conflicts with current data. Refresh the record before retrying.";
      case HttpClientErrorException.TooManyRequests _ ->
          "Too many requests. Wait before trying again.";
      default -> UNCONFIRMED;
    };
  }

  private static String validationMessage(HttpClientErrorException.BadRequest failure) {
    try {
      var problem = failure.getResponseBodyAs(ProblemDetail.class);
      var properties = problem == null ? null : problem.getProperties();
      if (properties == null || !(properties.get("errors") instanceof List<?> errors)) {
        return INVALID;
      }
      var fields = new LinkedHashSet<String>();
      for (var error : errors) {
        if (error instanceof Map<?, ?> entry
            && entry.get("field") instanceof String field
            && FIELDS.contains(field)) {
          fields.add(field);
        }
      }
      return fields.isEmpty()
          ? INVALID
          : "Check the following fields: " + String.join(", ", fields) + ".";
    } catch (RuntimeException _) {
      return INVALID;
    }
  }
}
