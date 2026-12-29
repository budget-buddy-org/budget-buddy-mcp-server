package com.budget.buddy.budget_buddy_mcp_server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.CLIENT_ASSERTION;

import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;

class ReadToolsConfigTest {
  @TempDir Path directory;
  private final ReadToolsConfig config = new ReadToolsConfig();

  private McpProperties settings(String audience) {
    return new McpProperties(
        URI.create("https://mcp.invalid"),
        "https://issuer.invalid",
        "mcp",
        "chatgpt",
        directory.resolve("client.jwk"),
        "",
        audience,
        "https://api.invalid");
  }

  private ClientRegistration.Builder client() {
    return ClientRegistration.withRegistrationId("budget-buddy")
        .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
        .clientId("exchange")
        .clientAuthenticationMethod(ClientAuthenticationMethod.PRIVATE_KEY_JWT)
        .tokenUri("https://issuer.invalid/token")
        .jwkSetUri("https://issuer.invalid/keys");
  }

  @Test
  void usesTheDiscoveredSigningKeys() {
    assertThat(config.apiJwtDecoder(client().build())).isNotNull();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = "http://issuer.invalid/keys")
  void requiresSecureSigningKeys(String keys) {
    var registration = client().jwkSetUri(keys).build();
    assertThatIllegalStateException()
        .isThrownBy(() -> config.apiJwtDecoder(registration))
        .withMessageContaining("HTTPS");
  }

  @Test
  void requiresSecureTokenEndpoint() {
    var registration = client().tokenUri("http://issuer.invalid/token").build();
    assertThatIllegalStateException()
        .isThrownBy(() -> config.exchangeRegistration(settings("api"), id -> registration))
        .withMessageContaining("HTTPS");
  }

  @ParameterizedTest
  @CsvSource({
    "chatgpt,private_key_jwt,api,separate Private Key JWT client",
    "exchange,client_secret_basic,api,separate Private Key JWT client",
    "exchange,none,api,separate Private Key JWT client",
    "exchange,private_key_jwt,mcp,audiences must be distinct",
    "exchange,private_key_jwt,chatgpt,audiences must be distinct"
  })
  void requiresSeparateClientAndAudience(
      String clientId, String method, String apiAudience, String error) {
    var registration =
        client()
            .clientId(clientId)
            .clientAuthenticationMethod(new ClientAuthenticationMethod(method))
            .build();
    assertThatIllegalStateException()
        .isThrownBy(() -> config.exchangeRegistration(settings(apiAudience), id -> registration))
        .withMessageContaining(error);
  }

  @Test
  void canOverrideTheDefaultClientAssertionAudience() throws Exception {
    var key = new RSAKeyGenerator(2048).keyID("signing").generate();
    var converter = ReadToolsConfig.clientAssertion(key, "https://issuer.invalid");
    var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "input", null, null);
    var parameters =
        converter.convert(new TokenExchangeGrantRequest(client().build(), access, null));
    var assertion = SignedJWT.parse(parameters.getFirst(CLIENT_ASSERTION));
    assertThat(assertion.getJWTClaimsSet().getAudience()).containsExactly("https://issuer.invalid");
  }

  @Test
  void rejectsPublicKeysAndMissingKeyIds() throws Exception {
    var key = new RSAKeyGenerator(2048).generate();
    var file = directory.resolve("client.jwk");
    rejectsKey(Files.writeString(file, key.toPublicJWK().toJSONString()));
    rejectsKey(Files.writeString(file, key.toJSONString()));
  }

  @Test
  void rejectsMissingAndUnreadableKeysWithoutDisclosingContent() throws Exception {
    var file = directory.resolve("key.json");
    rejectsKey(file);
    Files.writeString(file, "sensitive-data");
    rejectsKey(file);
  }

  private void rejectsKey(Path file) {
    assertThatIllegalStateException()
        .isThrownBy(() -> ReadToolsConfig.signingKey(file))
        .withMessageNotContaining("sensitive-data")
        .withNoCause();
  }
}
