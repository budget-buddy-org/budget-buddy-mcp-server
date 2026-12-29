package com.budget.buddy.budget_buddy_mcp_server;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.nio.file.Path;
import org.hibernate.validator.constraints.URL;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("mcp")
record McpProperties(
    @NotNull URI publicOrigin,
    @NotBlank @URL(protocol = "https") String issuer,
    @NotBlank @Pattern(regexp = "[^,\\s]+") String audience,
    @NotBlank String callerClientId,
    @NotNull Path keyFile,
    String assertionAudience,
    @NotBlank @Pattern(regexp = "[^,\\s]+") String apiAudience,
    @NotBlank @URL(protocol = "https") String apiOrigin) {}
