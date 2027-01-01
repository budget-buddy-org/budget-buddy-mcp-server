package com.budget.buddy.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.budget.buddy.mcp.client.ApiTokenExchange;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.SocketTimeoutException;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestExpectationManager;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.client.SimpleRequestExpectationManager;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

@TestPropertySource(
    properties = {
      "logging.level.com.budget.buddy.mcp.client.BudgetBuddyClient=DEBUG",
      "management.tracing.export.enabled=true",
      "management.tracing.export.otlp.enabled=false",
      "management.tracing.sampling.probability=1"
    })
class ToolsIntegrationTest extends McpIntegrationTest {
  private static RSAKey apiKey;
  private final Set<String> assertionIds = new HashSet<>();

  private static final String API = "https://api.invalid/v1/";
  private static final String CATEGORIES = API + "categories";
  private static final String CALL = call("list_categories", "{}");

  private static String call(String tool, String arguments) {
    return """
    {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"%s","arguments":%s}}
    """
        .formatted(tool, arguments);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Upstreams {
    @Bean
    RequestExpectationManager requests() {
      return new SimpleRequestExpectationManager();
    }

    @Bean
    RestClientCustomizer mockUpstreams(RequestExpectationManager requests) {
      // Share request ordering across Boot's independent token and API client builders.
      return builder -> MockRestServiceServer.bindTo(builder).build(requests);
    }
  }

  @TestBean(name = "apiJwtDecoder")
  private NimbusJwtDecoder apiDecoder;

  private static NimbusJwtDecoder apiDecoder() throws Exception {
    apiKey = new RSAKeyGenerator(2048).generate();
    return NimbusJwtDecoder.withPublicKey(apiKey.toRSAPublicKey()).build();
  }

  @Autowired private RSAKey key;
  @Autowired private MockMvc mvc;
  @Autowired private RequestExpectationManager requests;

  @AfterEach
  void verify() {
    try {
      requests.verify();
    } finally {
      requests.reset();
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

  @ParameterizedTest
  @ValueSource(strings = {"chatgpt", "other"})
  void listsOnlySupportedCategoryAndTransactionTools(String additionalAudience) throws Exception {
    var response =
        rpc(
                token("alice", "chatgpt", additionalAudience, "mcp", "api"),
                """
                {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
                """)
            .andReturn()
            .getResponse()
            .getContentAsString();
    var tools = JsonMapper.builder().build().readTree(response).path("result").path("tools");
    var required =
        Map.ofEntries(
            Map.entry("list_categories", List.<String>of()),
            Map.entry("delete_category", List.of("categoryId")),
            Map.entry("delete_transaction", List.of("transactionId")),
            Map.entry("get_category", List.of("categoryId")),
            Map.entry("create_category", List.of("name")),
            Map.entry("update_category", List.of("categoryId", "name")),
            Map.entry("get_categories_summary", List.of("month", "currency")),
            Map.entry("list_transactions", List.<String>of()),
            Map.entry("get_transaction", List.of("transactionId")),
            Map.entry("get_transactions_summary", List.of("month", "currency")),
            Map.entry("get_transactions_summary_trend", List.of("from", "to", "currency")),
            Map.entry(
                "create_transaction", List.of("categoryId", "amount", "type", "currency", "date")),
            Map.entry(
                "update_transaction",
                List.of("transactionId", "categoryId", "amount", "type", "currency", "date")));
    assertThat(tools.size()).isEqualTo(required.size());
    var names = new HashSet<String>();
    for (var tool : tools) {
      var name = tool.path("name").asString();
      assertThat(names.add(name)).isTrue();
      assertThat(required).containsKey(name);
      var hints = tool.path("annotations");
      boolean create = name.startsWith("create_");
      boolean destructive = name.startsWith("update_") || name.startsWith("delete_");
      assertThat(hints.path("readOnlyHint").asBoolean()).isEqualTo(!create && !destructive);
      assertThat(hints.path("destructiveHint").asBoolean()).isEqualTo(destructive);
      assertThat(hints.path("idempotentHint").asBoolean()).isEqualTo(!create);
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
    requests
        .expectRequest(once(), requestTo(TOKEN_URI))
        .andExpect(MockRestRequestMatchers.headerDoesNotExist("traceparent"))
        .andExpect(MockRestRequestMatchers.headerDoesNotExist("tracestate"))
        .andExpect(MockRestRequestMatchers.headerDoesNotExist("baggage"))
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
    requests
        .expectRequest(once(), requestTo(API + path))
        .andExpect(method(HttpMethod.GET))
        .andExpect(outbound ->
            assertThat(outbound.getHeaders().get(AUTHORIZATION))
                .containsExactly("Bearer " + output))
        .andRespond(withSuccess(response, APPLICATION_JSON));
    var result =
        rpc(input, call(tool, args))
            .andExpect(jsonPath("$.result.structuredContent").exists())
            .andExpect(MockMvcResultMatchers.content().string(not(containsString(input))))
            .andExpect(MockMvcResultMatchers.content().string(not(containsString(output))));
    verify();
    return result;
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void createsTransactionWithOptionalNote(boolean withNote) throws Exception {
    var id = UUID.randomUUID();
    var fields =
        """
        "categoryId":"%s","amount":1299,"type":"EXPENSE","currency":"EUR","date":"2026-03-05"
        """
            .formatted(UUID.randomUUID());
    var note = withNote ? "\"Coffee\"" : "null";
    var body = "{" + fields + ",\"description\":" + note + "}";
    var args = withNote ? body : "{" + fields + "}";
    write(
            call("create_transaction", args),
            HttpMethod.POST,
            API + "transactions",
            body,
            withStatus(HttpStatus.CREATED)
                .contentType(APPLICATION_JSON)
                .body("{\"id\":\"" + id + "\"," + body.substring(1)))
        .andExpect(jsonPath("$.result.structuredContent.id").value(id.toString()))
        .andExpect(jsonPath("$.result.structuredContent.amount").value(1299));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void replacesTransactionWithExplicitNoteChoice(boolean clear) throws Exception {
    var id = UUID.randomUUID();
    var fields =
        """
        "categoryId":"%s","amount":3000000000,"type":"INCOME","currency":"USD","date":"2026-03-06"
        """
            .formatted(UUID.randomUUID());
    var note = clear ? "\"clearDescription\":true" : "\"description\":\"Salary\"";
    var args = "{\"transactionId\":\"" + id + "\"," + fields + "," + note + "}";
    var body = "{" + fields + "," + (clear ? "\"description\":null" : note) + "}";
    var result =
        write(
                call("update_transaction", args),
                HttpMethod.PUT,
                API + "transactions/" + id,
                body,
                withSuccess("{\"id\":\"" + id + "\"," + body.substring(1), APPLICATION_JSON))
            .andExpect(jsonPath("$.result.structuredContent.id").value(id.toString()));
    var description = jsonPath("$.result.structuredContent.description");
    result.andExpect(clear ? description.doesNotHaveJsonPath() : description.value("Salary"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", ",\"description\":\"Coffee\",\"clearDescription\":true"})
  void rejectsAmbiguousDescriptionBeforeExchange(String choice) throws Exception {
    var args =
        """
        {"transactionId":"%s","categoryId":"%s","amount":100,"type":"EXPENSE","currency":"EUR","date":"2026-03-05"%s}
        """
            .formatted(UUID.randomUUID(), UUID.randomUUID(), choice);
    rpc(token("alice", "chatgpt", "mcp", "api"), call("update_transaction", args))
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  @Test
  void createsCategoryWithDelegatedIdentityAndReturnsAssignedId() throws Exception {
    var id = UUID.randomUUID().toString();
    var body =
        """
        {"name":"Travel","monthlyBudget":15000}
        """;
    write(
            call(
                "create_category",
                """
                {"name":"Travel","monthlyBudget":15000,"userId":"bob","url":"https://other.invalid"}
                """),
            HttpMethod.POST,
            CATEGORIES,
            body,
            withStatus(HttpStatus.CREATED)
                .contentType(APPLICATION_JSON)
                .body(
                    """
                    {"id":"%s","name":"Travel","monthlyBudget":15000}
                    """
                        .formatted(id)))
        .andExpect(jsonPath("$.result.structuredContent.id").value(id))
        .andExpect(jsonPath("$.result.structuredContent.monthlyBudget").value(15000));
  }

  @Test
  void renamesCategoryAndKeepsZeroBudget() throws Exception {
    var id = UUID.randomUUID();
    var category =
        """
        {"id":"%s","name":"Food","monthlyBudget":0}
        """
            .formatted(id);
    write(
            call(
                "update_category",
                """
                {"categoryId":"%s","name":"Food","monthlyBudget":0}
                """
                    .formatted(id)),
            HttpMethod.PUT,
            CATEGORIES + "/" + id,
            """
            {"name":"Food","monthlyBudget":0}
            """,
            withSuccess(category, APPLICATION_JSON))
        .andExpect(jsonPath("$.result.structuredContent.name").value("Food"))
        .andExpect(jsonPath("$.result.structuredContent.monthlyBudget").value(0));
  }

  @Test
  void clearsBudgetOnlyOnExplicitRequest() throws Exception {
    var id = UUID.randomUUID();
    write(
            call(
                "update_category",
                """
                {"categoryId":"%s","name":"Food","clearMonthlyBudget":true}
                """
                    .formatted(id)),
            HttpMethod.PUT,
            CATEGORIES + "/" + id,
            """
            {"name":"Food","monthlyBudget":null}
            """,
            withSuccess(
                """
                {"id":"%s","name":"Food","monthlyBudget":null}
                """
                    .formatted(id),
                APPLICATION_JSON))
        .andExpect(jsonPath("$.result.structuredContent.id").value(id.toString()))
        .andExpect(jsonPath("$.result.structuredContent.monthlyBudget").doesNotHaveJsonPath());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        """
        {"categoryId":"%s","name":"Food"}
        """,
        """
        {"categoryId":"%s","name":"Food","monthlyBudget":100,"clearMonthlyBudget":true}
        """
      })
  void rejectsAmbiguousBudgetUpdatesBeforeExchange(String template) throws Exception {
    var arguments = template.formatted(UUID.randomUUID());
    rpc(token("alice", "chatgpt", "mcp", "api"), call("update_category", arguments))
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  @ExtendWith(OutputCaptureExtension.class)
  @ParameterizedTest
  @CsvSource({
    "400,DEBUG,Check the tool arguments",
    "401,WARN,Reconnect your account",
    "403,WARN,do not have permission",
    "404,DEBUG,requested record is unavailable",
    "409,DEBUG,conflicts with current data",
    "429,WARN,Too many requests",
    "408,WARN,Check the current data before retrying",
    "500,WARN,Check the current data before retrying",
    "503,WARN,Check the current data before retrying"
  })
  void returnsSafeApiGuidanceWithoutRetrying(
      int status, String level, String guidance, CapturedOutput console) throws Exception {
    write(
            call("create_category", "{\"name\":\"Food\"}"),
            HttpMethod.POST,
            CATEGORIES,
            "{\"name\":\"Food\",\"monthlyBudget\":null}",
            withStatus(HttpStatus.valueOf(status))
                .contentType(APPLICATION_PROBLEM_JSON)
                .body("private failure"))
        .andExpect(jsonPath("$.result.isError").value(true))
        .andExpect(jsonPath("$.result.content[0].text", containsString(guidance)))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private failure"))));
    assertThat(console.getAll())
        .containsPattern(level + ".*Budget Buddy API returned HTTP " + status)
        .doesNotContain("private failure");
  }

  private ResultActions invalidCategory(ResponseCreator response) throws Exception {
    return write(
            call("create_category", "{\"name\":\"Food\"}"),
            HttpMethod.POST,
            CATEGORIES,
            "{\"name\":\"Food\",\"monthlyBudget\":null}",
            response)
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void returnsContractFieldMessagesWithoutLoggingThem(CapturedOutput console) throws Exception {
    invalidCategory(
            withBadRequest()
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(
                    """
                    {"type":"about:blank","title":"Bad Request","status":400,"detail":"One or more fields are invalid",
                     "instance":"/v1/categories","errors":[{"field":"name","message":"must not be blank"},
                     {"field":"monthlyBudget","message":"must be nonnegative"}]}
                    """))
        .andExpect(
            jsonPath(
                "$.result.content[0].text",
                containsString("name: must not be blank; monthlyBudget: must be nonnegative")))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("/v1/categories"))));
    assertThat(console.getAll()).doesNotContain("must not be blank", "must be nonnegative");
  }

  @Test
  void ignoresNonProblemResponses() throws Exception {
    invalidCategory(
            withBadRequest()
                .contentType(APPLICATION_JSON)
                .body(
                    """
                    {"title":"Bad Request","status":400,"detail":"private"}
                    """))
        .andExpect(jsonPath("$.result.content[0].text", containsString("Check the tool arguments")))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private"))));
  }

  @Test
  void returnsValidationDetailWithoutFieldErrors() throws Exception {
    invalidCategory(
            withBadRequest()
                .contentType(APPLICATION_PROBLEM_JSON)
                .body(
                    """
                    {"title":"Bad Request","status":400,"detail":"Invalid request parameter"}
                    """))
        .andExpect(
            jsonPath("$.result.content[0].text", containsString("Invalid request parameter")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "{\"status\":400,\"detail\":\"private\"}",
        "{\"status\":500,\"title\":\"Error\",\"detail\":\"private\"}",
        "{\"status\":400,\"title\":\"Error\",\"errors\":[null]}",
        "{\"status\":400,\"title\":\"Error\",\"errors\":[{\"field\":\"private\"}]}",
        "{\"status\":400,\"title\":\"Error\"}",
        "{\"status\":400,\"title\":\"Error\",\"detail\":\"  \"}"
      })
  void fallsBackForIncompleteValidationProblems(String body) throws Exception {
    invalidCategory(withBadRequest().contentType(APPLICATION_PROBLEM_JSON).body(body))
        .andExpect(jsonPath("$.result.content[0].text", containsString("Check the tool arguments")))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private"))));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void warnsAboutUnconfirmedWritesAfterTimeout(CapturedOutput console) throws Exception {
    write(
            call("create_category", "{\"name\":\"Food\"}"),
            HttpMethod.POST,
            CATEGORIES,
            "{\"name\":\"Food\",\"monthlyBudget\":null}",
            withException(new SocketTimeoutException("private failure")))
        .andExpect(jsonPath("$.result.isError").value(true))
        .andExpect(
            jsonPath(
                "$.result.content[0].text",
                containsString("Check the current data before retrying")))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private failure"))));
    assertThat(console.getAll())
        .containsPattern("WARN.*upstream connection failed or timed out")
        .doesNotContain("private failure");
  }

  @Test
  void hidesUnavailableCategoryDetailsOnUpdate() throws Exception {
    var id = UUID.randomUUID();
    write(
            call(
                "update_category",
                """
                {"categoryId":"%s","name":"Travel","monthlyBudget":300}
                """
                    .formatted(id)),
            HttpMethod.PUT,
            CATEGORIES + "/" + id,
            """
            {"name":"Travel","monthlyBudget":300}
            """,
            withStatus(HttpStatus.NOT_FOUND).body("private failure"))
        .andExpect(jsonPath("$.result.isError").value(true))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private failure"))));
  }

  @Test
  void rejectsWriteWithAnotherUsersDelegatedToken() throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    expectExchange(input, apiToken("bob", "exchange", "api"));
    rpc(input, call("create_category", "{\"name\":\"Food\"}"))
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  private ResultActions write(
      String request, HttpMethod verb, String url, String body, ResponseCreator response)
      throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    var output = apiToken("alice", "exchange", "api");
    expectExchange(input, output);
    requests
        .expectRequest(once(), requestTo(url))
        .andExpect(method(verb))
        .andExpect(outbound ->
            assertThat(outbound.getHeaders().get(AUTHORIZATION))
                .containsExactly("Bearer " + output))
        .andExpect(MockRestRequestMatchers.content().contentTypeCompatibleWith(APPLICATION_JSON))
        .andExpect(MockRestRequestMatchers.content().json(body, JsonCompareMode.STRICT))
        .andRespond(response);
    return rpc(input, request)
        .andExpect(MockMvcResultMatchers.content().string(not(containsString(input))))
        .andExpect(MockMvcResultMatchers.content().string(not(containsString(output))));
  }

  @Test
  void propagatesTraceOnlyToBudgetBuddyApi() throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    expectExchange(input, apiToken("alice", "exchange", "api"));
    String traceId = "0123456789abcdef0123456789abcdef";
    requests
        .expectRequest(once(), requestTo(CATEGORIES))
        .andExpect(outbound ->
            assertThat(outbound.getHeaders().getFirst("traceparent"))
                .startsWith("00-" + traceId + "-"))
        .andRespond(
            withSuccess(
                """
                {"items":[],"meta":{"page":0,"size":20,"total":0}}
                """,
                APPLICATION_JSON));
    mvc.perform(
            request(input, CALL)
                .header("traceparent", "00-" + traceId + "-0123456789abcdef-01")
                .header("tracestate", "vendor=test")
                .header("baggage", "example=synthetic"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result.structuredContent").exists());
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
      read(
              subject,
              "list_transactions",
              "{}",
              "transactions",
              """
              {"items":[],"meta":{"page":0,"size":20,"total":0}}
              """)
          .andExpect(jsonPath("$.result.structuredContent.meta.total").value(0));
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

  @Nested
  class DelegatedReads {
    @Test
    void should_OmitUnusedFilters_When_SearchContainsReservedCharacters() throws Exception {
      // Given
      var args =
          """
          {"query":"tea/coffee?x=1&sort=asc#50%","sort":"desc"}
          """;
      var response =
          """
          {"items":[],"meta":{"page":0,"size":20,"total":0}}
          """;

      // When
      var result =
          read(
              "alice",
              "list_transactions",
              args,
              "transactions?query=tea%2Fcoffee%3Fx%3D1%26sort%3Dasc%2350%25&sort=desc",
              response);

      // Then
      result.andExpect(jsonPath("$.result.structuredContent.meta.total").value(0));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void should_ReturnSafeFailure_When_ApiSendsNoBody(CapturedOutput console) throws Exception {
      // Given
      var caller = token("alice", "chatgpt", "mcp", "api");
      var delegated = apiToken("alice", "exchange", "api");
      expectExchange(caller, delegated);
      requests
          .expectRequest(once(), requestTo(CATEGORIES))
          .andExpect(method(HttpMethod.GET))
          .andRespond(withStatus(HttpStatus.NO_CONTENT));

      // When
      var result = rpc(caller, CALL);

      // Then
      result.andExpect(jsonPath("$.result.isError").value(true));
      assertThat(console.getAll())
          .containsPattern("ERROR.*Unexpected failure during Budget Buddy tool execution")
          .doesNotContain(caller, delegated, "NullPointerException");
      assertThat(result.andReturn().getResponse().getContentAsString())
          .contains("Could not confirm the Budget Buddy request")
          .doesNotContain(caller, delegated, "NullPointerException");
    }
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
                + "&type=EXPENSE&query=A%2BB%20%26%20%7Bfood%7D&start=2026-03-01&end=2026-03-31&sort=asc",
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
  @CsvSource({
    "delete_category,categoryId,categories",
    "delete_transaction,transactionId,transactions"
  })
  void deletesOnlyRequestedRecordWithDelegatedIdentity(String tool, String parameter, String path)
      throws Exception {
    var id = UUID.randomUUID();
    var args =
        """
        {"%s":"%s","userId":"bob","url":"https://other.invalid"}
        """
            .formatted(parameter, id);
    delete(tool, args, path + "/" + id, withStatus(HttpStatus.NO_CONTENT))
        .andExpect(jsonPath("$.result.structuredContent.deletedId").value(id.toString()));
  }

  @ParameterizedTest
  @CsvSource({
    "delete_category,categoryId,categories,404",
    "delete_transaction,transactionId,transactions,500",
    "delete_transaction,transactionId,transactions,202"
  })
  void doesNotConfirmOrLeakUnsuccessfulDeletes(
      String tool, String parameter, String path, int status) throws Exception {
    var id = UUID.randomUUID();
    var args =
        """
        {"%s":"%s"}
        """
            .formatted(parameter, id);
    delete(
            tool,
            args,
            path + "/" + id,
            withStatus(HttpStatus.valueOf(status)).body("private failure"))
        .andExpect(jsonPath("$.result.isError").value(true))
        .andExpect(jsonPath("$.result.structuredContent").doesNotExist())
        .andExpect(MockMvcResultMatchers.content().string(not(containsString("private failure"))));
  }

  private ResultActions delete(String tool, String args, String path, ResponseCreator response)
      throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    var output = apiToken("alice", "exchange", "api");
    expectExchange(input, output);
    requests
        .expectRequest(once(), requestTo(API + path))
        .andExpect(method(HttpMethod.DELETE))
        .andExpect(outbound ->
            assertThat(outbound.getHeaders().get(AUTHORIZATION))
                .containsExactly("Bearer " + output))
        .andExpect(MockRestRequestMatchers.content().string(""))
        .andRespond(response);
    return rpc(input, call(tool, args));
  }

  @ParameterizedTest
  @ValueSource(strings = {"delete_current_user", "clear_current_user_data"})
  void unregisteredToolsCannotReachTheApi(String tool) throws Exception {
    rpc(token("alice", "chatgpt", "mcp", "api"), call(tool, "{}"))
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
    mvc.perform(request(token("alice", "chatgpt", "other"), CALL))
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
            apiToken("alice", "exchange", "api", "other"),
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
  void exchangesCallerWithAdditionalAudiencesForApiOnlyJwt(
      @Autowired ApiTokenExchange tokenExchange, @Autowired JwtDecoder callerDecoder)
      throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api", "other");
    var output = apiToken("alice", "exchange", "api");
    expectExchange(input, output);

    var delegated = tokenExchange.exchange(callerDecoder.decode(input));

    assertThat(delegated.getTokenValue()).isEqualTo(output);
    assertThat(delegated.getSubject()).isEqualTo("alice");
    assertThat(delegated.getAudience()).containsExactly("api");
  }

  @Test
  void rejectsRedirectsEvenWithAValidApiResponseBody() throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    expectExchange(input, apiToken("alice", "exchange", "api"));
    requests
        .expectRequest(once(), requestTo(CATEGORIES))
        .andRespond(
            withStatus(HttpStatus.TEMPORARY_REDIRECT)
                .header(HttpHeaders.LOCATION, "https://other.invalid/")
                .contentType(APPLICATION_JSON)
                .body(
                    """
                    {"items":[],"meta":{"page":0,"size":20,"total":0}}
                    """));

    rpc(input, CALL).andExpect(jsonPath("$.result.isError").value(true));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void hidesProviderAndApiErrors(CapturedOutput console) throws Exception {
    var input = token("alice", "chatgpt", "mcp", "api");
    var output = apiToken("alice", "exchange", "api");
    requests
        .expectRequest(once(), requestTo(TOKEN_URI))
        .andRespond(withBadRequest().body("private failure"));
    expectExchange(input, output);
    requests
        .expectRequest(once(), requestTo(CATEGORIES))
        .andRespond(withServerError().body("private failure"));
    for (int i = 0; i < 2; i++) {
      rpc(input, CALL)
          .andExpect(jsonPath("$.result.isError").value(true))
          .andExpect(jsonPath("$.result.content[0].text", containsString("Could not confirm")))
          .andExpect(
              MockMvcResultMatchers.content().string(not(containsString("private failure"))));
    }
    assertThat(console.getAll())
        .containsPattern("WARN.*Budget Buddy token exchange failed")
        .containsPattern("WARN.*Budget Buddy API returned HTTP 500")
        .doesNotContain("private failure", input, output);
  }
}
