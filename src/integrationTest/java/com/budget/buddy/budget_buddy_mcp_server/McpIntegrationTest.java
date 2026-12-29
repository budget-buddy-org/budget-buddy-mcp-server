package com.budget.buddy.budget_buddy_mcp_server;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.proc.SingleKeyJWSKeySelector;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwkSetUriJwtDecoderBuilderCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    properties = {
      "MCP_PUBLIC_ORIGIN=https://mcp.example.org",
      "OIDC_ISSUER_URI=https://issuer.invalid",
      "OIDC_AUDIENCES=mcp",
      "MCP_CALLER_CLIENT_ID=chatgpt",
      "MCP_EXCHANGE_CLIENT_ID=exchange",
      "MCP_API_AUDIENCE=api",
      "MCP_API_ORIGIN=https://api.invalid",
      "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.invalid/keys"
    })
@Import(McpIntegrationTest.SigningKeys.class)
@AutoConfigureMockMvc
abstract class McpIntegrationTest {
  static final String TOKEN_URI = "https://issuer.invalid/custom/token";
  @TempDir static Path directory;
  static RSAKey clientKey;

  @DynamicPropertySource
  static void issuerAndSigningKey(DynamicPropertyRegistry registry) throws Exception {
    clientKey = new RSAKeyGenerator(2048).keyID("test-signing-key").generate();
    var file = Files.writeString(directory.resolve("client.jwk"), clientKey.toJSONString());
    registry.add("MCP_EXCHANGE_KEY_FILE", file::toString);

    discovery = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var issuer = "http://127.0.0.1:" + discovery.getAddress().getPort();
    var metadata =
        """
        {"issuer":"%s","authorization_endpoint":"https://issuer.invalid/login",
         "token_endpoint":"%s","jwks_uri":"https://issuer.invalid/keys",
         "response_types_supported":["code"],"subject_types_supported":["public"],
         "id_token_signing_alg_values_supported":["RS256"]}
        """
            .formatted(issuer, TOKEN_URI)
            .getBytes(StandardCharsets.UTF_8);
    discovery.createContext(
        "/.well-known/openid-configuration",
        exchange -> {
          try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, metadata.length);
            exchange.getResponseBody().write(metadata);
          }
        });
    discovery.start();
    registry.add("spring.security.oauth2.client.provider.budget-buddy.issuer-uri", () -> issuer);
  }

  private static HttpServer discovery;

  @AfterAll
  static void stopDiscovery() {
    discovery.stop(0);
  }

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
}
