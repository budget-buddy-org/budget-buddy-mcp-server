package com.budget.buddy.budget_buddy_mcp_server;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.HOST;
import static org.springframework.http.HttpHeaders.ORIGIN;
import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.proc.SingleKeyJWSKeySelector;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.util.Date;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwkSetUriJwtDecoderBuilderCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "MCP_PUBLIC_ORIGIN=https://mcp.example.org",
      "OIDC_ISSUER_URI=https://issuer.invalid",
      "OIDC_AUDIENCES=budget-buddy-mcp",
      "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.invalid/keys"
    })
@AutoConfigureMockMvc
class ApplicationIntegrationTest {
  @Autowired private MockMvc mvc;

  @Test
  void readToolsDisabledByDefault(
      @Autowired ObjectProvider<CategoryTools> categories,
      @Autowired ObjectProvider<TransactionTools> transactions) {
    assertNull(categories.getIfAvailable());
    assertNull(transactions.getIfAvailable());
  }

  @Autowired private RSAKey key;

  @TestConfiguration(proxyBeanMethods = false)
  static class SigningKeys {
    @Bean
    RSAKey signingKey() throws Exception {
      return new RSAKeyGenerator(2048).keyID("test").generate();
    }

    @Bean
    JwkSetUriJwtDecoderBuilderCustomizer testKeys(RSAKey key) throws Exception {
      var publicKey = key.toRSAPublicKey();
      return builder ->
          builder.jwtProcessorCustomizer(processor ->
              processor.setJWSKeySelector(
                  new SingleKeyJWSKeySelector<>(JWSAlgorithm.RS256, publicKey)));
    }
  }

  private String bearer(String audience) throws Exception {
    return bearer(audience, "https://issuer.invalid", 300000);
  }

  private String bearer(String audience, String issuer, long lifetimeMillis) throws Exception {
    return bearer(audience, issuer, lifetimeMillis, key);
  }

  private static String bearer(
      String audience, String issuer, long lifetimeMillis, RSAKey signingKey) throws Exception {
    var token =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
            new JWTClaimsSet.Builder()
                .subject("user")
                .issuer(issuer)
                .audience(audience)
                .expirationTime(new Date(System.currentTimeMillis() + lifetimeMillis))
                .build());
    token.sign(new RSASSASigner(signingKey));
    return "Bearer " + token.serialize();
  }

  @Test
  void shouldDiscoverIssuer() throws Exception {
    for (String suffix : new String[] {"/mcp", ""}) {
      mvc.perform(
              get("/.well-known/oauth-protected-resource" + suffix)
                  .header(HOST, "untrusted.invalid"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.resource").value("https://mcp.example.org/mcp"))
          .andExpect(jsonPath("$.authorization_servers[0]").value("https://issuer.invalid"))
          .andExpect(jsonPath("$.bearer_methods_supported[0]").value("header"))
          .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
    }
  }

  @Test
  void shouldRejectApiToken() throws Exception {
    mvc.perform(initialize().header(AUTHORIZATION, bearer("budget-buddy-api")))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(WWW_AUTHENTICATE, Matchers.containsString("invalid_token")));
  }

  @Test
  void shouldRejectAnonymousRequests() throws Exception {
    mvc.perform(
            initialize()
                .header("X-Forwarded-Host", "untrusted.invalid")
                .header("X-Forwarded-Proto", "https"))
        .andExpect(result -> assertNull(result.getRequest().getSession(false)))
        .andExpect(status().isUnauthorized())
        .andExpect(
            header()
                .string(
                    WWW_AUTHENTICATE,
                    Matchers.containsString(
                        "resource_metadata=\"http://localhost/.well-known/oauth-protected-resource\"")));
  }

  @Test
  void rejectsSessionAuthenticationWithoutBearerHeader() throws Exception {
    var user = new TestingAuthenticationToken("user", null, "ROLE_USER");
    mvc.perform(
            initialize().sessionAttr(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(user)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsValidAccessTokenInCookie() throws Exception {
    String token = bearer("budget-buddy-mcp").substring("Bearer ".length());
    mvc.perform(initialize().cookie(new Cookie("access_token", token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void allowsMcpPreflightWithoutCredentials() throws Exception {
    mvc.perform(
            options("/mcp")
                .header(ORIGIN, "https://mcp.example.org")
                .header(ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
                .header(
                    ACCESS_CONTROL_REQUEST_HEADERS,
                    "Authorization, Content-Type, MCP-Protocol-Version"))
        .andExpect(status().isOk())
        .andExpect(header().string(ACCESS_CONTROL_ALLOW_ORIGIN, "https://mcp.example.org"))
        .andExpect(header().doesNotExist(ACCESS_CONTROL_ALLOW_CREDENTIALS));
  }

  @Test
  void rejectsOtherPreflightMethods() throws Exception {
    mvc.perform(
            options("/mcp")
                .header(ORIGIN, "https://mcp.example.org")
                .header(ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.DELETE.name()))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectsUntrustedOriginBeforeChallenge() throws Exception {
    mvc.perform(initialize().header(ORIGIN, "https://untrusted.invalid"))
        .andExpect(status().isForbidden());
  }

  @Test
  void stillRequiresCsrfOutsideMcp() throws Exception {
    mvc.perform(post("/other")).andExpect(status().isForbidden());
  }

  @Test
  void shouldInitializeAuthenticatedMcpClient() throws Exception {
    mvc.perform(initialize().header(AUTHORIZATION, bearer("budget-buddy-mcp")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result.serverInfo.name").value("budget-buddy-mcp-server"));
  }

  @Test
  void rejectsUntrustedOriginEvenWithValidToken() throws Exception {
    mvc.perform(
            initialize()
                .header(ORIGIN, "https://untrusted.invalid")
                .header(AUTHORIZATION, bearer("budget-buddy-mcp")))
        .andExpect(status().isForbidden());
  }

  @Test
  void deniesUnlistedEndpointsEvenWithValidToken() throws Exception {
    mvc.perform(get("/actuator/env").with(jwt())).andExpect(status().isForbidden());
  }

  @Test
  void rejectsSignatureFromUnknownKey() throws Exception {
    var otherKey = new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate();
    var token = bearer("budget-buddy-mcp", "https://issuer.invalid", 300000, otherKey);
    mvc.perform(initialize().header(AUTHORIZATION, token)).andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsWrongIssuer() throws Exception {
    mvc.perform(
            initialize()
                .header(AUTHORIZATION, bearer("budget-buddy-mcp", "https://other.invalid", 300000)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsExpiredToken() throws Exception {
    mvc.perform(
            initialize()
                .header(
                    AUTHORIZATION, bearer("budget-buddy-mcp", "https://issuer.invalid", -300000)))
        .andExpect(status().isUnauthorized());
  }

  private static MockHttpServletRequestBuilder initialize() {
    return post("/mcp")
        .contentType(APPLICATION_JSON)
        .accept(APPLICATION_JSON, TEXT_EVENT_STREAM)
        .content(
            """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
              "protocolVersion":"2025-06-18","capabilities":{},
              "clientInfo":{"name":"integration-test","version":"1.0"}}}
            """);
  }
}
