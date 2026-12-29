package com.budget.buddy.budget_buddy_mcp_server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi;
import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedCategories;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

@SpringBootTest(
    properties = {
      "MCP_PUBLIC_ORIGIN=https://mcp.example.org",
      "OIDC_ISSUER_URI=https://issuer.invalid",
      "OIDC_AUDIENCES=mcp",
      "MCP_CALLER_CLIENT_ID=chatgpt",
      "MCP_EXCHANGE_CLIENT_ID=exchange",
      "MCP_API_AUDIENCE=api",
      "MCP_API_ORIGIN=https://api.invalid",
      "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.invalid/keys"
    })
@ActiveProfiles("mcp-read")
@Import(ApplicationIntegrationTest.SigningKeys.class)
@AutoConfigureMockMvc
class ReadToolsIntegrationTest {
  @TempDir static Path directory;
  private static RSAKey clientKey;
  private static RSAKey apiKey;
  private final Set<String> assertionIds = new HashSet<>();

  @DynamicPropertySource
  static void issuerAndSigningKey(DynamicPropertyRegistry registry) throws Exception {
    apiKey = new RSAKeyGenerator(2048).generate();
    clientKey = new RSAKeyGenerator(2048).keyID("test-signing-key").generate();
    var file = Files.writeString(directory.resolve("client.jwk"), clientKey.toJSONString());
    registry.add("MCP_EXCHANGE_KEY_FILE", file::toString);

    discovery = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var issuer = "http://127.0.0.1:" + discovery.getAddress().getPort();
    var metadata =
        """
        {"issuer":"%s","authorization_endpoint":"https://issuer.invalid/login",
         "token_endpoint":"%s","jwks_uri":"https://issuer.invalid/keys",
         "response_types_supported":["code"],"subject_types_supported":["public"],
         "id_token_signing_alg_values_supported":["RS256"]}
        """
            .formatted(issuer, TOKEN_URI)
            .getBytes(StandardCharsets.UTF_8);
    discovery.createContext(
        "/.well-known/openid-configuration",
        exchange -> {
          try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, metadata.length);
            exchange.getResponseBody().write(metadata);
          }
        });
    discovery.start();
    registry.add("spring.security.oauth2.client.provider.budget-buddy.issuer-uri", () -> issuer);
  }

  private static HttpServer discovery;

  @AfterAll
  static void stopDiscovery() {
    discovery.stop(0);
  }

  private static final String TOKEN_URI = "https://issuer.invalid/custom/token";
  private static final String API = "https://api.invalid/v1/";
  private static final String CATEGORIES = API + "categories";
  private static final String CALL =
      """
      {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"list_categories","arguments":{}}}
      """;

  // Test-only tool to exercise authentication across the stateless MCP transport.
  record TestRead(BudgetBuddyClient client) {
    @McpTool(name = "list_categories", generateOutputSchema = true)
    public PaginatedCategories read(McpTransportContext context) {
      return client.get(
          context,
          PaginatedCategories.class,
          uri -> uri.path(CategoriesApi.PATH_LIST_CATEGORIES).build());
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Upstreams {
    @Bean
    TestRead testRead(BudgetBuddyClient client) {
      return new TestRead(client);
    }

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @Bean
    RestClient.Builder builder() {
      return builder;
    }

    @Bean
    MockRestServiceServer server() {
      return server;
    }
  }

  @TestBean(name = "apiJwtDecoder")
  private NimbusJwtDecoder apiDecoder;

  private static NimbusJwtDecoder apiDecoder() throws Exception {
    return NimbusJwtDecoder.withPublicKey(apiKey.toRSAPublicKey()).build();
  }

  @Autowired private RSAKey key;
  @Autowired private MockMvc mvc;
  @Autowired private MockRestServiceServer server;

  @AfterEach
  void verify() {
    try {
      server.verify();
    } finally {
      server.reset();
    }
  }

  private String token(String sub, String client, String... audiences) throws Exception {
    return signedToken(key, Instant.now().plusSeconds(120), sub, client, audiences);
  }

  private String apiToken(String sub, String client, String... audiences) throws Exception {
    return signedToken(apiKey, Instant.now().plusSeconds(120), sub, client, audiences);
  }

  private static String signedToken(
      RSAKey signingKey, Instant expiresAt, String sub, String client, String... audiences)
      throws Exception {
    var jwt =
        new SignedJWT(
            new JWSHeader(JWSAlgorithm.RS256),
            new JWTClaimsSet.Builder()
                .subject(sub)
                .issuer("https://issuer.invalid")
                .audience(List.of(audiences))
                .claim("client_id", client)
                .expirationTime(expiresAt == null ? null : Date.from(expiresAt))
                .build());
    jwt.sign(new RSASSASigner(signingKey));
    return jwt.serialize();
  }

  private static MockHttpServletRequestBuilder request(String caller, String body) {
    return post("/mcp")
        .header(AUTHORIZATION, "Bearer " + caller)
        .contentType(APPLICATION_JSON)
        .accept(APPLICATION_JSON, TEXT_EVENT_STREAM)
        .content(body);
  }

  private ResultActions rpc(String caller, String body) throws Exception {
    return mvc.perform(request(caller, body)).andExpect(status().isOk());
  }

  private void expectExchange(String input, String output) {
    var form = new LinkedMultiValueMap<String, String>();
    form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
    form.add("requested_token_type", "urn:ietf:params:oauth:token-type:jwt");
    form.add("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
    form.add("subject_token", input);
    form.add("audience", "api");
    form.add("client_id", "exchange");
    form.add("client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
    server
        .expect(requestTo(TOKEN_URI))
        .andExpect(method(HttpMethod.POST))
        .andExpect(MockRestRequestMatchers.headerDoesNotExist(AUTHORIZATION))
        .andExpect(request -> {
          var body = ((MockClientHttpRequest) request).getBodyAsString();
          var assertion =
              UriComponentsBuilder.newInstance()
                  .query(body)
                  .build()
                  .getQueryParams()
                  .getFirst("client_assertion");
          verifyClientAssertion(assertion);
          form.add("client_assertion", assertion);
          MockRestRequestMatchers.content().formData(form).match(request);
        })
        .andRespond(
            withSuccess(
                """
                {"access_token":"%s","token_type":"Bearer","expires_in":120,"issued_token_type":"urn:ietf:params:oauth:token-type:jwt"}
                """
                    .formatted(output),
                APPLICATION_JSON));
  }

  private void verifyClientAssertion(String value) {
    assertThat(value).isNotBlank();
    try {
      var assertion = SignedJWT.parse(value);
      assertThat(assertion.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
      assertThat(assertion.getHeader().getKeyID()).isEqualTo(clientKey.getKeyID());
      assertThat(assertion.verify(new RSASSAVerifier(clientKey.toPublicJWK()))).isTrue();
      var claims = assertion.getJWTClaimsSet();
      assertThat(claims.getIssuer()).isEqualTo("exchange");
      assertThat(claims.getSubject()).isEqualTo("exchange");
      assertThat(claims.getAudience()).containsExactly(TOKEN_URI);
      assertThat(claims.getExpirationTime()).isAfter(new Date());
      assertThat(claims.getExpirationTime().toInstant())
          .isAfter(claims.getIssueTime().toInstant())
          .isBeforeOrEqualTo(claims.getIssueTime().toInstant().plusSeconds(60));
      assertThat(claims.getJWTID()).isNotBlank();
      assertThat(assertionIds.add(claims.getJWTID())).isTrue();
    } catch (ParseException | JOSEException ex) {
      throw new AssertionError("Invalid client assertion", ex);
    }
  }

  private ResultActions read(String subject, String tool, String args, String path, String response)
      throws Exception {
    var input = token(subject, "chatgpt", "mcp", "api", "chatgpt");
    var output = apiToken(subject, "exchange", "api");
    expectExchange(input, output);
    server
        .expect(requestTo(API + path))
        .andExpect(method(HttpMethod.GET))
        .andExpect(MockRestRequestMatchers.header(AUTHORIZATION, "Bearer " + output))
        .andRespond(withSuccess(response, APPLICATION_JSON));
    var result =
        rpc(
                input,
                """
                {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"%s","arguments":%s}}
                """
                    .formatted(tool, args))
            .andExpect(jsonPath("$.result.structuredContent").exists())
            .andExpect(MockMvcResultMatchers.content().string(not(containsString(input))))
            .andExpect(MockMvcResultMatchers.content().string(not(containsString(output))));
    verify();
    return result;
  }

  @Test
  void exchangesEachUsersOwnTokenAndIgnoresUntrustedIdentityArguments() throws Exception {
    for (var subject : List.of("alice", "bob")) {
      var id = UUID.randomUUID().toString();
      read(
              subject,
              "list_categories",
              """
              {"userId":"someone-else","context":{},"url":"https://other.invalid"}
              """,
              "categories",
              """
              {"items":[{"id":"%s","name":"Travel","monthlyBudget":15000}],"meta":{"page":0,"size":20,"total":1}}
              """
                  .formatted(id))
          .andExpect(jsonPath("$.result.structuredContent.items[0].id").value(id))
          .andExpect(jsonPath("$.result.structuredContent.items[0].monthlyBudget").value(15000));
    }
  }

  @Test
  void rejectsExchangedAndUnapprovedClientsAtMcpEndpoint() throws Exception {
    mvc.perform(request(token("alice", null, "mcp", "api"), CALL))
        .andExpect(status().isUnauthorized());
    for (var client : List.of("exchange", "other", "web")) {
      mvc.perform(request(token("alice", client, "mcp", "api"), CALL))
          .andExpect(status().isUnauthorized());
    }
  }

  @Test
  void rejectsWrongAudienceOrBlankSubjectBeforeExchange() throws Exception {
    mvc.perform(request(token("alice", "chatgpt", "mcp"), CALL))
        .andExpect(status().isUnauthorized());
    mvc.perform(request(token("alice", "chatgpt", "mcp", "api", "other"), CALL))
        .andExpect(status().isUnauthorized());
    mvc.perform(request(token("alice", "chatgpt"), CALL)).andExpect(status().isUnauthorized());
    mvc.perform(request(token("alice", "chatgpt", "api"), CALL))
        .andExpect(status().isUnauthorized());
    mvc.perform(request(token(" ", "chatgpt", "mcp", "api"), CALL))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anonymousRequestStillGetsAnOAuthChallenge() throws Exception {
    mvc.perform(post("/mcp").contentType(APPLICATION_JSON).content(CALL))
        .andExpect(status().isUnauthorized())
        .andExpect(
            MockMvcResultMatchers.header()
                .string(HttpHeaders.WWW_AUTHENTICATE, containsString("resource_metadata")));
  }

  @Test
  void rejectsUnboundOrOverprivilegedResponsesBeforeApiCall() throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    for (var output :
        List.of(
            apiToken("bob", "exchange", "api"),
            signedToken(apiKey, null, "alice", "exchange", "api"),
            signedToken(
                new RSAKeyGenerator(2048).generate(),
                Instant.now().plusSeconds(120),
                "alice",
                "exchange",
                "api"),
            signedToken(apiKey, Instant.now().minusSeconds(300), "alice", "exchange", "api"),
            apiToken("alice", "chatgpt", "api"),
            apiToken("alice", null, "api"),
            apiToken("alice", "other", "api"),
            apiToken("alice", "exchange", "mcp"),
            input,
            apiToken("alice", "exchange", "mcp", "chatgpt"),
            apiToken("alice", "exchange", "mcp", "api"),
            "invalid")) {
      expectExchange(input, output);
      rpc(input, CALL).andExpect(jsonPath("$.result.isError").value(true));
      verify();
    }
  }

  @Test
  void cannotUseArgumentsToReplaceTheAuthenticatedClient() throws Exception {
    var injected =
        CALL.replace("\"arguments\":{}", "\"arguments\":{\"userId\":\"bob\",\"context\":{}}");
    mvc.perform(request(token("alice", "exchange", "mcp", "api"), injected))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void hidesProviderAndApiErrors() throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    var output = apiToken("alice", "exchange", "api");
    server.expect(requestTo(TOKEN_URI)).andRespond(withBadRequest().body("private failure"));
    expectExchange(input, output);
    server.expect(requestTo(CATEGORIES)).andRespond(withServerError().body("private failure"));
    for (int i = 0; i < 2; i++) {
      rpc(input, CALL)
          .andExpect(jsonPath("$.result.isError").value(true))
          .andExpect(
              MockMvcResultMatchers.content().string(not(containsString("private failure"))));
    }
  }
}
