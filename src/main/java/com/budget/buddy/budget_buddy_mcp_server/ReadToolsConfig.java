package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.security.oauth2.core.ClientAuthenticationMethod.PRIVATE_KEY_JWT;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.AUDIENCE;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.CLIENT_ID;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.REQUESTED_TOKEN_TYPE;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.SUBJECT_TOKEN_TYPE;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.AUD;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.EXP;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.SUB;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.oauth2.sdk.token.TokenTypeURI;
import io.modelcontextprotocol.common.McpTransportContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.hibernate.validator.constraints.URL;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.client.endpoint.NimbusJwtClientAuthenticationParametersConverter;
import org.springframework.security.oauth2.client.endpoint.RestClientTokenExchangeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Configuration(proxyBeanMethods = false)
@Profile("mcp-read")
@EnableConfigurationProperties(ReadToolsConfig.Settings.class)
class ReadToolsConfig {
  @Validated
  @ConfigurationProperties("mcp.read")
  record Settings(
      @NotBlank @URL(protocol = "https") String issuer,
      @NotBlank @Pattern(regexp = "[^,\\s]+") String audience,
      @NotBlank String callerClientId,
      @NotNull Path keyFile,
      String assertionAudience,
      @NotBlank @Pattern(regexp = "[^,\\s]+") String apiAudience,
      @NotBlank @URL(protocol = "https") String apiOrigin) {}

  @Bean
  OAuth2TokenValidator<Jwt> requiredApiClaims(Settings settings) {
    var allowedAudiences =
        List.of(settings.audience(), settings.apiAudience(), settings.callerClientId());
    return new DelegatingOAuth2TokenValidator<>(
        List.of(
            new JwtAudienceValidator(settings.apiAudience()),
            new JwtClaimValidator<List<String>>(AUD, allowedAudiences::containsAll),
            new JwtClaimValidator<>(CLIENT_ID, settings.callerClientId()::equals),
            new JwtClaimValidator<String>(SUB, StringUtils::hasText),
            new JwtClaimValidator<>(EXP, Objects::nonNull)));
  }

  @Bean
  McpServerCustomizer<WebMvcStatelessServerTransport.Builder> authenticatedContext() {
    return builder ->
        builder.contextExtractor(request -> {
          var principal = (JwtAuthenticationToken) request.principal().orElseThrow();
          return McpTransportContext.create(Map.of(Jwt.class.getName(), principal.getToken()));
        });
  }

  @Bean
  CategoryTools categoryTools(BudgetBuddyClient client) {
    return new CategoryTools(client);
  }

  @Bean
  TransactionTools transactionTools(BudgetBuddyClient client) {
    return new TransactionTools(client);
  }

  @Bean
  ClientRegistration exchangeRegistration(
      Settings settings, ClientRegistrationRepository registrations) {
    var registration = Objects.requireNonNull(registrations.findByRegistrationId("budget-buddy"));
    if (registration.getClientId().equals(settings.callerClientId())
        || !PRIVATE_KEY_JWT.equals(registration.getClientAuthenticationMethod())) {
      throw new IllegalStateException("API exchange requires a separate Private Key JWT client");
    }
    if (List.of(settings.audience(), settings.callerClientId()).contains(settings.apiAudience())) {
      throw new IllegalStateException("API and MCP audiences must be distinct");
    }
    if (!registration.getProviderDetails().getTokenUri().startsWith("https://")) {
      throw new IllegalStateException("Exchange requires an HTTPS token endpoint");
    }
    return registration;
  }

  // Boot's resource server decoder validates the incoming token against the MCP audience.
  @Bean(defaultCandidate = false)
  NimbusJwtDecoder apiJwtDecoder(ClientRegistration registration) {
    var jwkSetUri = registration.getProviderDetails().getJwkSetUri();
    if (jwkSetUri == null || !jwkSetUri.startsWith("https://")) {
      throw new IllegalStateException("Exchange requires an HTTPS signing key endpoint");
    }
    return NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
  }

  @Bean
  BudgetBuddyClient budgetBuddyClient(
      Settings settings,
      ClientRegistration registration,
      RestClient.Builder builder,
      @Qualifier("apiJwtDecoder") NimbusJwtDecoder decoder) {
    var timestamps = new JwtTimestampValidator();
    timestamps.setAllowEmptyExpiryClaim(false);
    decoder.setJwtValidator(
        JwtValidators.createDefaultWithValidators(
            List.of(
                timestamps,
                new JwtIssuerValidator(settings.issuer()),
                new JwtClaimValidator<>(CLIENT_ID, registration.getClientId()::equals),
                new JwtClaimValidator<>(AUD, List.of(settings.apiAudience())::equals))));
    builder.defaultStatusHandler(
        status -> !status.is2xxSuccessful(),
        (request, response) -> {
          throw new RestClientException("API request failed");
        });
    var exchange = exchangeClient(settings, builder.clone());
    var api = builder.baseUrl(settings.apiOrigin()).build();
    return new BudgetBuddyClient(new ApiTokenExchange(registration, exchange, decoder), api);
  }

  static RSAKey signingKey(Path file) {
    try {
      var key = RSAKey.parse(Files.readString(file));
      if (key.isPrivate() && StringUtils.hasText(key.getKeyID())) {
        return key;
      }
    } catch (IOException | ParseException | RuntimeException _) {
      // Parser exceptions may include private key material.
    }
    throw new IllegalStateException("Expected a private RSA JWK with a key ID");
  }

  static NimbusJwtClientAuthenticationParametersConverter<TokenExchangeGrantRequest>
      clientAssertion(RSAKey key, String audience) {
    var assertion =
        new NimbusJwtClientAuthenticationParametersConverter<TokenExchangeGrantRequest>(
            registration -> key);
    if (StringUtils.hasText(audience)) {
      assertion.setJwtClientAssertionCustomizer(
          context -> context.getClaims().audience(List.of(audience)));
    }
    return assertion;
  }

  private static RestClientTokenExchangeTokenResponseClient exchangeClient(
      Settings settings, RestClient.Builder builder) {
    var exchange = new RestClientTokenExchangeTokenResponseClient();
    exchange.addParametersConverter(
        clientAssertion(signingKey(settings.keyFile()), settings.assertionAudience()));
    exchange.setRestClient(
        builder
            .configureMessageConverters(converters ->
                converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .build());
    exchange.setParametersCustomizer(parameters -> {
      parameters.set(AUDIENCE, settings.apiAudience());
      // Spring infers JWT from the Java type. The credential represents an access token.
      parameters.set(SUBJECT_TOKEN_TYPE, TokenTypeURI.ACCESS_TOKEN.toString());
      parameters.set(REQUESTED_TOKEN_TYPE, TokenTypeURI.JWT.toString());
    });
    return exchange;
  }
}
