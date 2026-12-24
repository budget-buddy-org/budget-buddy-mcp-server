package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** Initiates discovery for anonymous MCP clients. Spring Security handles all token processing. */
final class McpChallengeFilter extends OncePerRequestFilter {
  private final RequestMatcher endpoint;
  private final BearerTokenAuthenticationEntryPoint challenge =
      new BearerTokenAuthenticationEntryPoint();

  McpChallengeFilter(RequestMatcher endpoint) {
    this.endpoint = endpoint;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (endpoint.matches(request) && request.getHeader(AUTHORIZATION) == null) {
      challenge.commence(
          request, response, new InsufficientAuthenticationException("Bearer token required"));
      return;
    }
    chain.doFilter(request, response);
  }
}
