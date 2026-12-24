package com.budget.buddy.budget_buddy_mcp_server;

import static io.modelcontextprotocol.spec.HttpHeaders.PROTOCOL_VERSION;
import static org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest.to;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpHeaders.CONTENT_TYPE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.security.config.http.SessionCreationPolicy.STATELESS;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.withDefaults;

import java.util.List;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      BearerTokenAuthenticationEntryPoint challenge,
      McpServerStreamableHttpProperties transport,
      Customizer<OAuth2ResourceServerConfigurer<HttpSecurity>> resourceServer) {
    var mcpPost = withDefaults().matcher(POST, transport.getMcpEndpoint());
    return http.authorizeHttpRequests(auth ->
            auth.requestMatchers(to(HealthEndpoint.class).withHttpMethod(GET))
                .permitAll()
                .requestMatchers(mcpPost)
                .authenticated()
                .anyRequest()
                .denyAll())
        .cors(Customizer.withDefaults())
        .oauth2ResourceServer(resourceServer)
        .sessionManagement(session -> session.sessionCreationPolicy(STATELESS))
        // Challenge missing credentials before CSRF creates an anonymous session.
        .addFilterBefore(new McpChallengeFilter(mcpPost, challenge), CsrfFilter.class)
        .build();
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
