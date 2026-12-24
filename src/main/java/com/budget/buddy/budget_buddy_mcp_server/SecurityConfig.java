package com.budget.buddy.budget_buddy_mcp_server;

import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.util.Assert;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/** Stateless bearer authentication for the MCP transport. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpProperties.class)
class SecurityConfig {
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http, McpProperties mcp, OAuth2ResourceServerProperties resourceServer) {
    var jwt = resourceServer.getJwt();
    Assert.hasText(jwt.getIssuerUri(), "OIDC_ISSUER_URI is required");
    Assert.notEmpty(jwt.getAudiences(), "OIDC_AUDIENCES is required");
    String issuer = Objects.requireNonNull(jwt.getIssuerUri());
    var mcpPost = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/mcp");
    var challenge = new BearerTokenAuthenticationEntryPoint();
    challenge.setResourceMetadataParameterResolver(request -> mcp.metadataUrl());
    return http.authorizeHttpRequests(auth ->
            auth.requestMatchers(
                    HttpMethod.GET,
                    "/actuator/health",
                    "/actuator/health/liveness",
                    "/actuator/health/readiness")
                .permitAll()
                .requestMatchers(mcpPost)
                .authenticated()
                .anyRequest()
                .denyAll())
        .cors(cors -> cors.configurationSource(mcpCors(mcp)))
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(Customizer.withDefaults())
                .authenticationEntryPoint(challenge)
                .protectedResourceMetadata(metadata ->
                    metadata.protectedResourceMetadataCustomizer(builder ->
                        builder
                            .resource(mcp.resource())
                            .authorizationServer(issuer)
                            .tlsClientCertificateBoundAccessTokens(false))))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // Anonymous MCP requests must reach the OAuth challenge instead of a CSRF 403.
        .csrf(csrf -> csrf.ignoringRequestMatchers(mcpPost))
        .build();
  }

  private static UrlBasedCorsConfigurationSource mcpCors(McpProperties mcp) {
    var policy = new CorsConfiguration();
    policy.setAllowedOrigins(List.of(mcp.publicOrigin().toString()));
    policy.setAllowedMethods(List.of("POST"));
    policy.setAllowedHeaders(List.of("Authorization", "Content-Type", "MCP-Protocol-Version"));
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/mcp", policy);
    return source;
  }
}
