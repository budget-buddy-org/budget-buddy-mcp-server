package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest.to;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.security.config.http.SessionCreationPolicy.STATELESS;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.withDefaults;

import java.util.Optional;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpProperties.class)
class SecurityConfig {
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      McpProperties mcp,
      McpServerStreamableHttpProperties transport,
      OAuth2ResourceServerProperties properties,
      Optional<AuthorizationManager<RequestAuthorizationContext>> mcpAccess) {
    var jwt = properties.getJwt();
    var issuer = jwt.getIssuerUri();
    Assert.hasText(issuer, "An OAuth issuer is required");
    // Boot skips audience validation when no audiences are configured.
    var audiences = jwt.getAudiences().stream().filter(StringUtils::hasText).toList();
    Assert.notEmpty(audiences, "An MCP audience is required");
    var endpoint = transport.getMcpEndpoint();
    var resource = mcp.publicOrigin().resolve(endpoint).toString();
    var mcpPost = withDefaults().matcher(POST, endpoint);
    return http.authorizeHttpRequests(auth ->
            auth.requestMatchers(to(HealthEndpoint.class).withHttpMethod(GET))
                .permitAll()
                .requestMatchers(mcpPost)
                .access(mcpAccess.orElseGet(AuthenticatedAuthorizationManager::authenticated))
                .anyRequest()
                .denyAll())
        .cors(Customizer.withDefaults())
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(Customizer.withDefaults())
                .protectedResourceMetadata(config ->
                    config.protectedResourceMetadataCustomizer(builder ->
                        builder
                            .resource(resource)
                            .authorizationServer(issuer)
                            .tlsClientCertificateBoundAccessTokens(false))))
        // Only this stateless, bearer-only POST needs an anonymous OAuth challenge.
        .csrf(csrf -> csrf.ignoringRequestMatchers(mcpPost))
        .sessionManagement(session -> session.sessionCreationPolicy(STATELESS))
        .build();
  }

  @Bean
  @ConfigurationProperties("security.cors")
  CorsConfiguration corsConfiguration() {
    return new CorsConfiguration();
  }

  @Bean
  UrlBasedCorsConfigurationSource corsConfigurationSource(
      CorsConfiguration policy, McpServerStreamableHttpProperties transport) {
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration(transport.getMcpEndpoint(), policy);
    return source;
  }
}
