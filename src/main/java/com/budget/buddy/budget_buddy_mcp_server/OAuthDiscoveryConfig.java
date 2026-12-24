package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.security.config.Customizer.withDefaults;

import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpProperties.class)
class OAuthDiscoveryConfig {
  // Spring Security's RFC 9728 path constant is package-private.
  private static final String METADATA_PATH = "/.well-known/oauth-protected-resource";

  @Bean
  BearerTokenAuthenticationEntryPoint mcpChallenge(
      McpProperties mcp, McpServerStreamableHttpProperties transport) {
    var metadata =
        UriComponentsBuilder.fromUri(mcp.publicOrigin())
            .replacePath(METADATA_PATH)
            .path(transport.getMcpEndpoint())
            .toUriString();
    var challenge = new BearerTokenAuthenticationEntryPoint();
    challenge.setResourceMetadataParameterResolver(request -> metadata);
    return challenge;
  }

  @Bean
  Customizer<OAuth2ResourceServerConfigurer<HttpSecurity>> resourceServer(
      McpProperties mcp,
      McpServerStreamableHttpProperties transport,
      OAuth2ResourceServerProperties properties,
      BearerTokenAuthenticationEntryPoint challenge) {
    var jwt = properties.getJwt();
    var issuer = jwt.getIssuerUri();
    Assert.hasText(issuer, "An OAuth issuer is required");
    Assert.isTrue(
        jwt.getAudiences().stream().anyMatch(StringUtils::hasText), "An MCP audience is required");

    var resource = mcp.publicOrigin().resolve(transport.getMcpEndpoint()).toString();

    return oauth ->
        oauth
            .jwt(withDefaults())
            .authenticationEntryPoint(challenge)
            .protectedResourceMetadata(config ->
                config.protectedResourceMetadataCustomizer(builder ->
                    builder
                        .resource(resource)
                        .authorizationServer(issuer)
                        .tlsClientCertificateBoundAccessTokens(false)));
  }
}
