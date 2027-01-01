package com.budget.buddy.mcp.client;

import com.budget.buddy.contracts.generated.model.FieldError;
import com.budget.buddy.contracts.generated.model.Problem;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Exchanges the authenticated caller's token for one API invocation. */
@Component
public final class BudgetBuddyClient {
  private static final Logger log = LoggerFactory.getLogger(BudgetBuddyClient.class);
  private static final String UNCONFIRMED =
      "Could not confirm the Budget Buddy request. Check the current data before retrying.";
  private static final String INVALID = "Check the tool arguments and try again.";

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
    } catch (RestClientResponseException failure) {
      int status = failure.getStatusCode().value();
      var level =
          switch (status) {
            case 400, 404, 409 -> Level.DEBUG;
            default -> Level.WARN;
          };
      log.atLevel(level).log("Budget Buddy API returned HTTP {}", status);
      throw new IllegalStateException(
          failure instanceof HttpClientErrorException clientError
              ? message(clientError)
              : UNCONFIRMED);
    } catch (OAuth2AuthorizationException | JwtException | AccessDeniedException _) {
      log.warn("Budget Buddy token exchange failed");
    } catch (ResourceAccessException _) {
      log.warn("Budget Buddy upstream connection failed or timed out");
    } catch (RestClientException _) {
      log.warn("Budget Buddy upstream request failed");
    } catch (RuntimeException _) {
      log.error("Unexpected failure during Budget Buddy tool execution");
    }
    // Spring AI exposes root causes. Keep exception text and upstream bodies private.
    throw new IllegalStateException(UNCONFIRMED);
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
      var headers = failure.getResponseHeaders();
      if (headers == null
          || !MediaType.APPLICATION_PROBLEM_JSON.includes(headers.getContentType())) {
        return INVALID;
      }
      var problem = failure.getResponseBodyAs(Problem.class);
      if (problem == null
          || !StringUtils.hasText(problem.title())
          || !Objects.equals(problem.status(), failure.getStatusCode().value())) {
        return INVALID;
      }
      return validationMessage(problem);
    } catch (RestClientException | IllegalArgumentException _) {
      return INVALID;
    }
  }

  private static String validationMessage(Problem problem) {
    var errors = problem.errors();
    if (errors == null || errors.isEmpty()) {
      var detail = problem.detail();
      return detail == null || detail.isBlank() ? INVALID : detail;
    }
    var messages = new StringJoiner("; ");
    for (FieldError error : errors) {
      if (error == null
          || !StringUtils.hasText(error.field())
          || !StringUtils.hasText(error.message())) {
        return INVALID;
      }
      messages.add(error.field() + ": " + error.message());
    }
    return messages.toString();
  }
}
