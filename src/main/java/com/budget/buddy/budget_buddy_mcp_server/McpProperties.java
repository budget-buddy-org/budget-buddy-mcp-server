package com.budget.buddy.budget_buddy_mcp_server;

import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("mcp")
record McpProperties(@NotNull URI publicOrigin) {}
