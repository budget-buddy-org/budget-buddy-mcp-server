package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.security.oauth2.core.ClientAuthenticationMethod.PRIVATE_KEY_JWT;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.AUDIENCE;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.CLIENT_ID;
import static org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.REQUESTED_TOKEN_TYPE;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.AUD;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.EXP;
import static org.springframework.security.oauth2.jwt.JwtClaimNames.SUB;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.oauth2.sdk.token.TokenTypeURI;
import io.modelcontextprotocol.common.McpTransportContext;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.nio.file.Path;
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
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.oauth2.client.endpoint.NimbusJwtClientAuthenticationParametersConverter;
import org.springframework.security.oauth2.client.endpoint.RestClientTokenExchangeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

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
            new JwtClaimValidator<String>(SUB, StringUtils::hasText),
            new JwtClaimValidator<>(EXP, Objects::nonNull)));
  }

  @Bean
  AuthorizationManager<RequestAuthorizationContext> mcpAccess(Settings settings) {
    return (authentication, request) ->
        new AuthorizationDecision(
            authentication.get() instanceof JwtAuthenticationToken jwt
                && settings.callerClientId().equals(jwt.getToken().getClaimAsString(CLIENT_ID)));
  }

  @Bean
  McpServerCustomizer<WebMvcStatelessServerTransport.Builder> authenticatedContext() {
    return builder ->
        builder.contextExtractor(request -> {
          var principal = (JwtAuthenticationToken) request.principal().orElseThrow();
          return McpTransportContext.create(Map.of(Jwt.class.getName(), principal.getToken()));
        });
  }

  // Keep the API decoder separate from Boot's inbound MCP audience validation.
  @Bean(defaultCandidate = false)
  JwtDecoder apiJwtDecoder(Settings settings) {
    return new SupplierJwtDecoder(() -> JwtDecoders.fromIssuerLocation(settings.issuer()));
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
  BudgetBuddyClient budgetBuddyClient(
      Settings settings,
      ClientRegistrationRepository registrations,
      RestClient.Builder builder,
      @Qualifier("apiJwtDecoder") JwtDecoder decoder,
      ObjectMapper mapper) {
    var registration = Objects.requireNonNull(registrations.findByRegistrationId("budget-buddy"));
    if (registration.getClientId().equals(settings.callerClientId())
        || !PRIVATE_KEY_JWT.equals(registration.getClientAuthenticationMethod())) {
      throw new IllegalStateException("API exchange requires a separate Private Key JWT client");
    }
    if (List.of(settings.audience(), settings.callerClientId()).contains(settings.apiAudience())) {
      throw new IllegalStateException("API and MCP audiences must be distinct");
    }
    builder.defaultStatusHandler(
        status -> !status.is2xxSuccessful(),
        (request, response) -> {
          throw new RestClientException("API request failed");
        });
    var key = ZitadelApplicationKey.load(settings.keyFile(), registration.getClientId(), mapper);
    var exchange = exchangeClient(settings, builder.clone(), key);
    var api = builder.baseUrl(settings.apiOrigin()).build();
    return new BudgetBuddyClient(
        new ApiTokenExchange(settings.apiAudience(), registration, exchange, decoder), api);
  }

  private static RestClientTokenExchangeTokenResponseClient exchangeClient(
      Settings settings, RestClient.Builder builder, RSAKey key) {
    var exchange = new RestClientTokenExchangeTokenResponseClient();
    var assertion =
        new NimbusJwtClientAuthenticationParametersConverter<TokenExchangeGrantRequest>(
            registration -> key);
    // ZITADEL expects its issuer as the assertion audience. Spring defaults to the token URI.
    assertion.setJwtClientAssertionCustomizer(
        context -> context.getClaims().audience(List.of(settings.issuer())));
    exchange.addParametersConverter(assertion);
    exchange.setRestClient(
        builder
            .configureMessageConverters(converters ->
                converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .build());
    exchange.setParametersCustomizer(parameters -> {
      parameters.set(AUDIENCE, settings.apiAudience());
      parameters.set(REQUESTED_TOKEN_TYPE, TokenTypeURI.JWT.toString());
    });
    return exchange;
  }
}
