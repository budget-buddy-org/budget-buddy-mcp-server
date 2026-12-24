package com.budget.buddy.budget_buddy_mcp_server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class McpPropertiesTest {
  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://example.org",
        "https://example.org/path",
        "https://example.org?x",
        "https://example.org#fragment",
        "https://user@example.org",
        "https://example.org:65536"
      })
  void rejectsInvalidOrigins(String value) {
    URI origin = URI.create(value);
    assertThrows(IllegalArgumentException.class, () -> new McpProperties(origin));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://example.org",
        "http://localhost:8081",
        "http://127.0.0.1:8081",
        "http://[::1]:8081"
      })
  void resolvesPublicResource(String origin) {
    assertEquals(origin + "/mcp", new McpProperties(URI.create(origin + "/")).resource());
  }
}
