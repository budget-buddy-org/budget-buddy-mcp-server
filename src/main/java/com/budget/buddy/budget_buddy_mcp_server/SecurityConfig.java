package com.budget.buddy.budget_buddy_mcp_server;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

/** Stateless bearer authentication for the MCP transport. */
@Configuration
class SecurityConfig {
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      @Value("${mcp.public-origin}") URI origin,
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
    boolean local =
        "http".equals(origin.getScheme())
            && ("localhost".equals(origin.getHost())
                || "127.0.0.1".equals(origin.getHost())
                || "[::1]".equals(origin.getHost()));
    if (origin.getHost() == null
        || (!local && !"https".equals(origin.getScheme()))
        || origin.getUserInfo() != null
        || origin.getQuery() != null
        || origin.getFragment() != null
        || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
      throw new IllegalArgumentException(
          "MCP_PUBLIC_ORIGIN requires an HTTPS origin or local HTTP origin");
    }
    var challenge = new BearerTokenAuthenticationEntryPoint();
    challenge.setResourceMetadataParameterResolver(
        request -> origin.resolve("/.well-known/oauth-protected-resource/mcp").toString());
    return http.authorizeHttpRequests(auth ->
            auth.requestMatchers(
                    "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")
                .permitAll()
                .anyRequest()
                .authenticated())
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(Customizer.withDefaults())
                .authenticationEntryPoint(challenge)
                .protectedResourceMetadata(metadata ->
                    metadata.protectedResourceMetadataCustomizer(builder ->
                        builder
                            .resource(origin.resolve("/mcp").toString())
                            .authorizationServer(issuer)
                            .tlsClientCertificateBoundAccessTokens(false))))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(csrf -> csrf.ignoringRequestMatchers("/mcp"))
        .build();
  }
}
