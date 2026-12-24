package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.http.HttpHeaders.WWW_AUTHENTICATE;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "MCP_PUBLIC_ORIGIN=https://mcp.example.org/",
      "OIDC_ISSUER_URI=https://issuer.invalid",
      "OIDC_AUDIENCES=budget-buddy-mcp",
      "spring.ai.mcp.server.streamable-http.mcp-endpoint=/custom/tools",
      "server.request.header.forwarded.strategy=framework",
      "management.endpoints.web.base-path=/manage"
    })
@AutoConfigureMockMvc
class ConfiguredPathsIntegrationTest {
  @Autowired private MockMvc mvc;

  @Test
  void challengeAndMetadataFollowTransport() throws Exception {
    mvc.perform(
            post("/custom/tools")
                .header("X-Forwarded-Host", "mcp.example.org")
                .header("X-Forwarded-Proto", "https"))
        .andExpect(status().isUnauthorized())
        .andExpect(
            header()
                .string(
                    WWW_AUTHENTICATE,
                    Matchers.containsString(
                        "https://mcp.example.org/.well-known/oauth-protected-resource\"")));
    mvc.perform(get("/.well-known/oauth-protected-resource"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.resource").value("https://mcp.example.org/custom/tools"));
    mvc.perform(post("/mcp").with(jwt())).andExpect(status().isForbidden());
  }

  @Test
  void onlyConfiguredHealthPathIsPublic() throws Exception {
    mvc.perform(get("/manage/health")).andExpect(status().isOk());
    mvc.perform(get("/actuator/health").with(jwt())).andExpect(status().isForbidden());
  }
}
