package com.budget.buddy.budget_buddy_mcp_server;

import static io.modelcontextprotocol.spec.HttpHeaders.PROTOCOL_VERSION;
import static org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest.to;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.security.config.http.SessionCreationPolicy.STATELESS;
import static org.springframework.security.web.csrf.CsrfFilter.DEFAULT_CSRF_MATCHER;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.withDefaults;

import java.util.List;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.util.UriComponentsBuilder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpProperties.class)
class SecurityConfig {
  // Spring Security's RFC 9728 path constant is package-private.
  private static final String METADATA_PATH = "/.well-known/oauth-protected-resource";

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      McpProperties mcp,
      McpServerStreamableHttpProperties transport,
      OAuth2ResourceServerProperties properties) {
    var jwt = properties.getJwt();
    var issuer = jwt.getIssuerUri();
    Assert.hasText(issuer, "An OAuth issuer is required");
    // Boot skips audience validation when no audiences are configured.
    Assert.isTrue(
        jwt.getAudiences().stream().anyMatch(StringUtils::hasText), "An MCP audience is required");
    var endpoint = transport.getMcpEndpoint();
    var resource = mcp.publicOrigin().resolve(endpoint).toString();
    var mcpPost = withDefaults().matcher(POST, endpoint);
    return http.authorizeHttpRequests(auth ->
            auth.requestMatchers(to(HealthEndpoint.class).withHttpMethod(GET))
                .permitAll()
                .requestMatchers(mcpPost)
                .authenticated()
                .anyRequest()
                .denyAll())
        .cors(Customizer.withDefaults())
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(Customizer.withDefaults())
                .authenticationEntryPoint(challenge(mcp, endpoint))
                .protectedResourceMetadata(config ->
                    config.protectedResourceMetadataCustomizer(builder ->
                        builder
                            .resource(resource)
                            .authorizationServer(issuer)
                            .tlsClientCertificateBoundAccessTokens(false))))
        // Let unauthenticated discovery reach the bearer entry point without a CSRF session.
        .csrf(csrf ->
            csrf.requireCsrfProtectionMatcher(request ->
                DEFAULT_CSRF_MATCHER.matches(request)
                    && (!mcpPost.matches(request) || request.getHeader(AUTHORIZATION) != null)))
        .sessionManagement(session -> session.sessionCreationPolicy(STATELESS))
        .build();
  }

  private static BearerTokenAuthenticationEntryPoint challenge(McpProperties mcp, String endpoint) {
    var metadata =
        UriComponentsBuilder.fromUri(mcp.publicOrigin())
            .replacePath(METADATA_PATH)
            .path(endpoint)
            .toUriString();
    var challenge = new BearerTokenAuthenticationEntryPoint();
    challenge.setResourceMetadataParameterResolver(request -> metadata);
    return challenge;
  }

  @Bean
  UrlBasedCorsConfigurationSource corsConfigurationSource(
      McpProperties mcp, McpServerStreamableHttpProperties transport) {
    var policy = new CorsConfiguration();
    policy.setAllowedOrigins(List.of(mcp.publicOrigin().toString()));
    policy.setAllowedMethods(List.of(POST.name()));
    policy.setAllowedHeaders(List.of(AUTHORIZATION, CONTENT_TYPE, PROTOCOL_VERSION));
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration(transport.getMcpEndpoint(), policy);
    return source;
  }
}
