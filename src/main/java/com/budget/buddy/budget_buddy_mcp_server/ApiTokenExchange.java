package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.security.oauth2.core.OAuth2AccessToken.TokenType.BEARER;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.CLIENT_ID;

import java.util.List;
import java.util.Objects;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

record ApiTokenExchange(
    String audience,
    ClientRegistration registration,
    OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> client,
    JwtDecoder decoder) {

  String exchange(Jwt caller) {
    // ZITADEL treats a JWT subject token type as impersonation. This is an OAuth access token.
    var access =
        new OAuth2AccessToken(
            BEARER, caller.getTokenValue(), caller.getIssuedAt(), caller.getExpiresAt());
    var request = new TokenExchangeGrantRequest(registration, access, null);
    var token = client.getTokenResponse(request).getAccessToken().getTokenValue();

    var delegated = decoder.decode(token);
    if (delegated.getExpiresAt() == null
        || !registration.getClientId().equals(delegated.getClaimAsString(CLIENT_ID))
        || !List.of(audience).equals(delegated.getAudience())
        || !Objects.equals(caller.getSubject(), delegated.getSubject())) {
      throw new AccessDeniedException("Invalid API delegation");
    }
    return token;
  }
}
