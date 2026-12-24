package com.budget.buddy.budget_buddy_mcp_server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class McpPropertiesTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner().withUserConfiguration(Binding.class);

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(McpProperties.class)
  static class Binding {}

  @Test
  void requiresOrigin() {
    context.run(app ->
        assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class));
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
