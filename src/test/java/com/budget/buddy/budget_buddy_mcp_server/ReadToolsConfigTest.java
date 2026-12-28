package com.budget.buddy.budget_buddy_mcp_server;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class ReadToolsConfigTest {
  @TempDir Path directory;
  private final JsonMapper mapper = JsonMapper.builder().build();

  @Test
  void discoversApiSigningKeysOnlyWhenDecodingTheFirstExchange() {
    var settings =
        new ReadToolsConfig.Settings(
            "https://issuer.invalid",
            "mcp",
            "chatgpt",
            directory.resolve("key.json"),
            "api",
            "https://api.invalid");
    try (var discovery = mockStatic(JwtDecoders.class)) {
      var decoder = mock(JwtDecoder.class);
      discovery.when(() -> JwtDecoders.fromIssuerLocation(settings.issuer())).thenReturn(decoder);
      var apiDecoder = new ReadToolsConfig().apiJwtDecoder(settings);
      discovery.verifyNoInteractions();
      apiDecoder.decode("first");
      apiDecoder.decode("second");
      discovery.verify(() -> JwtDecoders.fromIssuerLocation(settings.issuer()));
      verify(decoder).decode("first");
      verify(decoder).decode("second");
    }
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
    var settings =
        new ReadToolsConfig.Settings(
            "https://issuer.invalid",
            "mcp",
            "chatgpt",
            directory.resolve("key.json"),
            apiAudience,
            "https://api.invalid");
    var registration =
        ClientRegistration.withRegistrationId("budget-buddy")
            .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
            .clientId(clientId)
            .clientAuthenticationMethod(new ClientAuthenticationMethod(method))
            .tokenUri("https://issuer.invalid/token")
            .build();

    assertThatIllegalStateException()
        .isThrownBy(() ->
            new ReadToolsConfig()
                .budgetBuddyClient(
                    settings,
                    id -> registration,
                    RestClient.builder(),
                    token -> {
                      throw new AssertionError("Unexpected token decoding");
                    },
                    mapper))
        .withMessageContaining(error);
  }

  @ParameterizedTest
  @CsvSource({
    "serviceaccount,exchange,id",
    "application,other,id",
    "application,exchange,''",
    "application,exchange,id"
  })
  void rejectsInvalidApplicationKeys(String type, String clientId, String keyId) {
    var file = directory.resolve("key.json");
    mapper.writeValue(
        file.toFile(),
        Map.of("type", type, "clientId", clientId, "keyId", keyId, "key", "sensitive-data"));
    rejectsKey(file);
  }

  @Test
  void rejectsNonRsaApplicationKeys() throws Exception {
    var file = directory.resolve("key.json");
    var key = KeyPairGenerator.getInstance("EC").generateKeyPair().getPrivate();
    var pem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder().encodeToString(key.getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    mapper.writeValue(
        file.toFile(),
        Map.of("type", "application", "clientId", "exchange", "keyId", "id", "key", pem));
    rejectsKey(file);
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
        .isThrownBy(() -> ZitadelApplicationKey.load(file, "exchange", mapper))
        .withMessageNotContaining("sensitive-data")
        .withNoCause();
  }
}
