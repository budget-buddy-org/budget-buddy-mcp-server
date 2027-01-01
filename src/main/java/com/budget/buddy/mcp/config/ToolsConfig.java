package com.budget.buddy.mcp.config;

import static org.springframework.security.oauth2.core.ClientAuthenticationMethod.PRIVATE_KEY_JWT;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.AUDIENCE;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.CLIENT_ID;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.REQUESTED_TOKEN_TYPE;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.SUBJECT_TOKEN_TYPE;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.AUD;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.EXP;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.SUB;

import com.budget.buddy.mcp.client.ApiTokenExchange;
import com.budget.buddy.mcp.client.BudgetBuddyApi;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.oauth2.sdk.token.TokenTypeURI;
import io.modelcontextprotocol.common.McpTransportContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "budget-buddy", types = BudgetBuddyApi.class)
class ToolsConfig {
  @Bean
  RestClientHttpServiceGroupConfigurer apiClient(McpProperties settings) {
    return groups ->
        groups
            .filterByName("budget-buddy")
            .forEachClient((group, builder) ->
                builder
                    .baseUrl(settings.apiOrigin())
                    .defaultStatusHandler(
                        status -> !status.is2xxSuccessful() && !status.isError(),
                        (request, response) -> {
                          throw new RestClientException("Unexpected API response");
                        }));
  }

  @Bean
  OAuth2TokenValidator<Jwt> requiredApiClaims(McpProperties settings) {
    return new DelegatingOAuth2TokenValidator<>(
        new JwtAudienceValidator(settings.apiAudience()),
        new JwtClaimValidator<>(CLIENT_ID, settings.callerClientId()::equals),
        new JwtClaimValidator<String>(SUB, StringUtils::hasText),
        new JwtClaimValidator<>(EXP, Objects::nonNull));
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
  ClientRegistration exchangeRegistration(
      McpProperties settings, ClientRegistrationRepository registrations) {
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
  ApiTokenExchange apiTokenExchange(
      McpProperties settings,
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
    return new ApiTokenExchange(registration, exchangeClient(settings, builder), decoder);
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
      McpProperties settings, RestClient.Builder builder) {
    var exchange = new RestClientTokenExchangeTokenResponseClient();
    exchange.addParametersConverter(
        clientAssertion(signingKey(settings.keyFile()), settings.assertionAudience()));
    exchange.setRestClient(
        builder
            .defaultStatusHandler(
                status -> !status.is2xxSuccessful(),
                (request, response) -> {
                  throw new RestClientException("Token exchange failed");
                })
            // The identity provider is outside the application trace boundary.
            .requestInterceptor((request, body, execution) -> {
              var headers = request.getHeaders();
              headers.remove("traceparent");
              headers.remove("tracestate");
              headers.remove("baggage");
              return execution.execute(request, body);
            })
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
