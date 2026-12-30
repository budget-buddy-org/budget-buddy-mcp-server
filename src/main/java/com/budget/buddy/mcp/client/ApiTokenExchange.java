package com.budget.buddy.mcp.client;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

public final class ApiTokenExchange {
  private final ClientRegistration registration;
  private final OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> client;
  private final JwtDecoder decoder;

  public ApiTokenExchange(
      ClientRegistration registration,
      OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> client,
      JwtDecoder decoder) {
    this.registration = registration;
    this.client = client;
    this.decoder = decoder;
  }

  public Jwt exchange(Jwt caller) {
    var request = new TokenExchangeGrantRequest(registration, caller, null);
    var token = client.getTokenResponse(request).getAccessToken().getTokenValue();

    var delegated = decoder.decode(token);
    if (!caller.getSubject().equals(delegated.getSubject())) {
      throw new AccessDeniedException("Invalid API delegation");
    }
    return delegated;
  }
}
