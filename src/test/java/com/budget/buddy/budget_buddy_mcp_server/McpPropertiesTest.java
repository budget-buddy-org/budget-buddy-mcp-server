package com.budget.buddy.budget_buddy_mcp_server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class McpPropertiesTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(Binding.class)
          .withPropertyValues(
              "OIDC_ISSUER_URI=https://issuer.invalid",
              "OIDC_AUDIENCES=mcp",
              "MCP_PUBLIC_ORIGIN=https://mcp.invalid",
              "MCP_CALLER_CLIENT_ID=caller",
              "MCP_EXCHANGE_CLIENT_ID=exchange",
              "MCP_EXCHANGE_KEY_FILE=/keys/client.jwk",
              "MCP_API_AUDIENCE=api",
              "MCP_API_ORIGIN=https://api.invalid");

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties({McpProperties.class, OAuth2ClientProperties.class})
  static class Binding {}

  @ParameterizedTest
  @ValueSource(
      strings = {
        "MCP_PUBLIC_ORIGIN=",
        "OIDC_ISSUER_URI=",
        "OIDC_ISSUER_URI=http://issuer.invalid",
        "OIDC_AUDIENCES=",
        "OIDC_AUDIENCES=mcp,other",
        "MCP_CALLER_CLIENT_ID=",
        "MCP_EXCHANGE_KEY_FILE=",
        "MCP_API_AUDIENCE=",
        "MCP_API_AUDIENCE=api,other",
        "MCP_API_ORIGIN=",
        "MCP_API_ORIGIN=http://api.invalid"
      })
  void rejectsMissingOrInvalidSettings(String setting) {
    context
        .withPropertyValues(setting)
        .run(app ->
            assertThat(app.getStartupFailure())
                .hasRootCauseInstanceOf(BindValidationException.class));
  }

  @Test
  void requiresExchangeClientRegistration() {
    context
        .withPropertyValues("MCP_EXCHANGE_CLIENT_ID=")
        .run(app ->
            assertThat(app.getStartupFailure())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("Client id of registration"));
  }

  @Test
  void rejectsMalformedUri() {
    context
        .withPropertyValues("mcp.public-origin=https://[::1")
        .run(app -> assertThat(app.getStartupFailure()).hasCauseInstanceOf(BindException.class));
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://example.org", "http://localhost:8081"})
  void bindsPublicOrigin(String origin) {
    context
        .withPropertyValues("mcp.public-origin=" + origin)
        .run(app ->
            assertThat(app.getBean(McpProperties.class).publicOrigin())
                .isEqualTo(URI.create(origin)));
  }
}
