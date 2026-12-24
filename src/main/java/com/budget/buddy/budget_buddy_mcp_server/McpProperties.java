package com.budget.buddy.budget_buddy_mcp_server;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

@ConfigurationProperties("mcp")
record McpProperties(URI publicOrigin) {
  private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

  McpProperties {
    Assert.notNull(publicOrigin, "MCP_PUBLIC_ORIGIN is required");
    Assert.isTrue(
        publicOrigin.getHost() != null
            && publicOrigin.getRawUserInfo() == null
            && publicOrigin.getRawQuery() == null
            && publicOrigin.getRawFragment() == null
            && Set.of("", "/").contains(publicOrigin.getRawPath())
            && publicOrigin.getPort() != 0
            && publicOrigin.getPort() <= 65535,
        "MCP_PUBLIC_ORIGIN must be an origin without credentials, path, query or fragment");
    Assert.isTrue(
        "https".equals(publicOrigin.getScheme())
            || ("http".equals(publicOrigin.getScheme())
                && LOOPBACK.contains(publicOrigin.getHost())),
        "MCP_PUBLIC_ORIGIN requires HTTPS outside loopback");
  }

  String resource() {
    return publicOrigin.resolve("/mcp").toString();
  }

  String metadataUrl() {
    return publicOrigin.resolve("/.well-known/oauth-protected-resource/mcp").toString();
  }
}
