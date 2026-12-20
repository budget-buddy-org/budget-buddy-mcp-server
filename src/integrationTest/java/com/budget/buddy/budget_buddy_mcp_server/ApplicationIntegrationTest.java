package com.budget.buddy.budget_buddy_mcp_server;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {"OIDC_ISSUER_URI=https://issuer.invalid", "OIDC_AUDIENCES=budget-buddy-mcp"})
@AutoConfigureMockMvc
class ApplicationIntegrationTest {
  @Autowired private MockMvc mvc;

  @Test
  void shouldRejectAnonymousRequests() throws Exception {
    mvc.perform(initialize())
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", Matchers.startsWith("Bearer")));
  }

  @Test
  void shouldInitializeAuthenticatedMcpClient() throws Exception {
    mvc.perform(initialize().with(jwt()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result.serverInfo.name").value("budget-buddy-mcp-server"));
  }

  private static MockHttpServletRequestBuilder initialize() {
    return post("/mcp")
        .contentType("application/json")
        .accept("application/json", "text/event-stream")
        .content(
            """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
              "protocolVersion":"2025-06-18","capabilities":{},
              "clientInfo":{"name":"integration-test","version":"1.0"}}}
            """);
  }
}
