package com.budget.buddy.budget_buddy_mcp_server;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateCrtKey;
import org.springframework.boot.ssl.pem.PemContent;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

/** Adapts ZITADEL's application key download to Spring Security's JWK resolver. */
final class ZitadelApplicationKey {
  private ZitadelApplicationKey() {}

  static RSAKey load(Path file, String clientId, ObjectMapper mapper) {
    try {
      var json = mapper.readTree(file);
      var keyId = json.path("keyId").asString("");
      if ("application".equals(json.path("type").asString(""))
          && clientId.equals(json.path("clientId").asString(""))
          && StringUtils.hasText(keyId)
          && PemContent.of(json.path("key").asString("")).getPrivateKey()
              instanceof RSAPrivateCrtKey rsa) {
        return new RSAKey.Builder(
                Base64URL.encode(rsa.getModulus()), Base64URL.encode(rsa.getPublicExponent()))
            .privateKey(rsa)
            .keyID(keyId)
            .build();
      }
    } catch (RuntimeException ignored) {
      // JSON and PEM parser diagnostics can include private key material in startup logs.
    }
    throw new IllegalStateException(
        "Cannot load the ZITADEL application key for the exchange client");
  }
}
