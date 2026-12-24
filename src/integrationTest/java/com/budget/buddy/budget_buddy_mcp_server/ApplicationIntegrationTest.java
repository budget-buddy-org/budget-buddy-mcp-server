package com.budget.buddy.budget_buddy_mcp_server;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.HOST;
import static org.springframework.http.HttpHeaders.ORIGIN;
import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "MCP_PUBLIC_ORIGIN=https://mcp.example.org",
      "OIDC_ISSUER_URI=https://issuer.invalid",
      "OIDC_AUDIENCES=budget-buddy-mcp"
    })
@AutoConfigureMockMvc
class ApplicationIntegrationTest {
  @Autowired private MockMvc mvc;

  private static HttpServer server;
  private static RSAKey key;

  @DynamicPropertySource
  static void keys(DynamicPropertyRegistry registry) throws Exception {
    key = new RSAKeyGenerator(2048).keyID("test").generate();
    byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/keys",
        exchange -> {
          try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    registry.add(
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
        () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/keys");
  }

  @AfterAll
  static void stopKeys() {
    server.stop(0);
  }

  private static String bearer(String audience) throws Exception {
    return bearer(audience, "https://issuer.invalid", 300000);
  }

  private static String bearer(String audience, String issuer, long lifetimeMillis)
      throws Exception {
    var token =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
            new JWTClaimsSet.Builder()
                .subject("user")
                .issuer(issuer)
                .audience(audience)
                .expirationTime(new Date(System.currentTimeMillis() + lifetimeMillis))
                .build());
    token.sign(new RSASSASigner(key));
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
    mvc.perform(initialize())
        .andExpect(result -> assertNull(result.getRequest().getSession(false)))
        .andExpect(status().isUnauthorized())
        .andExpect(
            header()
                .string(
                    WWW_AUTHENTICATE,
                    Matchers.containsString(
                        "resource_metadata=\"https://mcp.example.org/.well-known/oauth-protected-resource/mcp\"")));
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
    mvc.perform(get("/actuator/env").header(AUTHORIZATION, bearer("budget-buddy-mcp")))
        .andExpect(status().isForbidden());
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
