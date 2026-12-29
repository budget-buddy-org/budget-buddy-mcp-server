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
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.json.JsonMapper;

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

  @TestConfiguration(proxyBeanMethods = false)
  static class Upstreams {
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

  @Test
  void listsOnlyReadOnlyCategoryAndTransactionTools() throws Exception {
    var response =
        rpc(
                token("alice", "chatgpt", "chatgpt", "mcp", "api"),
                """
                {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
                """)
            .andReturn()
            .getResponse()
            .getContentAsString();
    var tools = JsonMapper.builder().build().readTree(response).path("result").path("tools");
    var required =
        Map.of(
            "list_categories", List.<String>of(),
            "get_category", List.of("categoryId"),
            "get_categories_summary", List.of("month", "currency"),
            "list_transactions", List.<String>of(),
            "get_transaction", List.of("transactionId"),
            "get_transactions_summary", List.of("month", "currency"),
            "get_transactions_summary_trend", List.of("from", "to", "currency"));
    assertThat(tools.size()).isEqualTo(required.size());
    var names = new HashSet<String>();
    for (var tool : tools) {
      var name = tool.path("name").asString();
      assertThat(names.add(name)).isTrue();
      assertThat(required).containsKey(name);
      var hints = tool.path("annotations");
      assertThat(hints.path("readOnlyHint").asBoolean()).isTrue();
      assertThat(hints.path("destructiveHint").asBoolean()).isFalse();
      assertThat(hints.path("idempotentHint").asBoolean()).isTrue();
      assertThat(hints.path("openWorldHint").asBoolean()).isFalse();
      var schema = tool.path("inputSchema");
      assertThat(schema.path("properties").propertyNames())
          .doesNotContain("userId", "token", "context", "url");
      assertThat(schema.path("required").values().stream().map(n -> n.asString()).toList())
          .as(name)
          .containsExactlyInAnyOrderElementsOf(required.get(name));
      assertThat(tool.path("outputSchema").path("type").asString()).isEqualTo("object");
    }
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
  void readsCategoryDetailsAndPaginatedCategories() throws Exception {
    var id = UUID.randomUUID();
    read(
            "alice",
            "list_categories",
            """
            {"page":1,"size":10}
            """,
            "categories?page=1&size=10",
            """
            {"items":[],"meta":{"page":1,"size":10,"total":2}}
            """)
        .andExpect(jsonPath("$.result.structuredContent.meta.total").value(2));
    read(
            "alice",
            "get_category",
            """
            {"categoryId":"%s"}
            """
                .formatted(id),
            "categories/" + id,
            """
            {"id":"%s","name":"Food","monthlyBudget":null}
            """
                .formatted(id))
        .andExpect(jsonPath("$.result.structuredContent.name").value("Food"));
  }

  @Test
  void getsCategorySpendingInMinorUnits() throws Exception {
    read(
            "alice",
            "get_categories_summary",
            """
            {"month":"2026-03","currency":"EUR"}
            """,
            "categories/summary?month=2026-03&currency=EUR",
            """
            {"month":"2026-03","currency":"EUR","items":[{"categoryId":"%s","categoryName":"Food",
            "monthlyBudget":null,"spent":1850,"transactionCount":1,"excludedTransactionCount":2}]}
            """
                .formatted(UUID.randomUUID()))
        .andExpect(jsonPath("$.result.structuredContent.items[0].spent").value(1850))
        .andExpect(
            jsonPath("$.result.structuredContent.items[0].excludedTransactionCount").value(2));
  }

  @Test
  void listsTransactionsWithApiDefaultsAndAllFiltersAndGetsOneById() throws Exception {
    var category = UUID.randomUUID();
    var id = UUID.randomUUID();
    var transaction =
        """
        {"id":"%s","categoryId":"%s","amount":1299,"type":"EXPENSE","date":"2026-03-05","currency":"EUR","description":"Coffee"}
        """
            .formatted(id, category);
    var page =
        """
        {"items":[%s],"meta":{"page":0,"size":20,"total":1}}
        """
            .formatted(transaction);
    read("alice", "list_transactions", "{}", "transactions", page)
        .andExpect(jsonPath("$.result.structuredContent.items[0].amount").value(1299));
    read(
            "alice",
            "list_transactions",
            """
            {"page":0,"size":20,"query":"A+B & {food}","amountMin":1,"amountMax":5000,"categoryId":"%s",
            "start":"2026-03-01","end":"2026-03-31","type":"EXPENSE","sort":"asc"}
            """
                .formatted(category),
            "transactions?page=0&size=20&amountMin=1&amountMax=5000&categoryId="
                + category
                + "&start=2026-03-01&end=2026-03-31&type=EXPENSE&query=A%2BB%20%26%20%7Bfood%7D&sort=asc",
            page)
        .andExpect(jsonPath("$.result.structuredContent.items[0].date").value("2026-03-05"));
    read(
            "alice",
            "get_transaction",
            """
            {"transactionId":"%s"}
            """
                .formatted(id),
            "transactions/" + id,
            transaction)
        .andExpect(jsonPath("$.result.structuredContent.id").value(id.toString()));
  }

  @Test
  void omitsAbsentOptionalFieldsAndKeepsZeroBudgets() throws Exception {
    var id = UUID.randomUUID();
    read(
            "alice",
            "list_categories",
            "{}",
            "categories",
            """
            {"items":[{"id":"%s","name":"Travel","monthlyBudget":null},{"id":"%s","name":"Food","monthlyBudget":0}],
             "meta":{"page":0,"size":20,"total":2}}
            """
                .formatted(UUID.randomUUID(), id))
        .andExpect(
            jsonPath("$.result.structuredContent.items[0].monthlyBudget").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.result.structuredContent.items[1].monthlyBudget").value(0));
    read(
            "alice",
            "list_transactions",
            "{}",
            "transactions",
            """
            {"items":[{"id":"%s","categoryId":"%s","date":"2026-03-05","currency":"EUR","amount":900,
            "type":"EXPENSE","description":null}],"meta":{"page":0,"size":20,"total":1}}
            """
                .formatted(UUID.randomUUID(), id))
        .andExpect(
            jsonPath("$.result.structuredContent.items[0].description").doesNotHaveJsonPath());
  }

  @Test
  void readsMonthlySummaryAndOrderedTrend() throws Exception {
    var summary =
        """
        {"month":"2026-03","currency":"EUR","income":0,"expense":1299,"balance":-1299,
         "incomeCount":0,"expenseCount":1,"excludedTransactionCount":1}
        """;
    read(
            "alice",
            "get_transactions_summary",
            """
            {"month":"2026-03","currency":"EUR"}
            """,
            "transactions/summary?month=2026-03&currency=EUR",
            summary)
        .andExpect(jsonPath("$.result.structuredContent.balance").value(-1299));
    read(
            "alice",
            "get_transactions_summary_trend",
            """
            {"from":"2026-02","to":"2026-03","currency":"EUR"}
            """,
            "transactions/summary/trend?from=2026-02&to=2026-03&currency=EUR",
            """
            [{"month":"2026-02","currency":"EUR","income":0,"expense":0,"balance":0,
            "incomeCount":0,"expenseCount":0,"excludedTransactionCount":0},%s]
            """
                .formatted(summary))
        .andExpect(jsonPath("$.result.structuredContent.months[0].month").value("2026-02"))
        .andExpect(jsonPath("$.result.structuredContent.months[1].expense").value(1299));
  }

  @ParameterizedTest
  @ValueSource(strings = {"create_category", "update_transaction", "delete_transaction"})
  void unregisteredToolsCannotReachTheApi(String tool) throws Exception {
    rpc(token("alice", "chatgpt", "mcp", "api"), CALL.replace("list_categories", tool))
        .andExpect(jsonPath("$.error").exists());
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
