# Budget Buddy MCP Server

Standalone Java 25 service using Spring Boot 4.2 and Spring AI 2.1 over stateless
Streamable HTTP. The server supports MCP initialization at `POST /mcp`.
The server registers seven read-only tools and six write tools.
Configure [delegated API access](#delegated-api-access) before starting the server.

## Read-only tools

| Tool | Budget Buddy GET route | Arguments |
|---|---|---|
| `list_categories` | `/v1/categories` | Optional `page`, `size` |
| `get_category` | `/v1/categories/{categoryId}` | `categoryId` (UUID) |
| `get_categories_summary` | `/v1/categories/summary` | `month`, `currency` |
| `list_transactions` | `/v1/transactions` | Optional `page`, `size`, `query`, `amountMin`, `amountMax`, `categoryId`, `start`, `end`, `type`, `sort` |
| `get_transaction` | `/v1/transactions/{transactionId}` | `transactionId` (UUID) |
| `get_transactions_summary` | `/v1/transactions/summary` | `month`, `currency` |
| `get_transactions_summary_trend` | `/v1/transactions/summary/trend` | `from`, `to`, `currency` |

Pages start at 0. The API defaults to 20 items and allows up to 200 per page.
Transaction dates use `YYYY-MM-DD` with inclusive bounds. Use `INCOME` or
`EXPENSE` for `type` and `asc` or `desc` for date order. Amounts use minor
currency units. A missing budget or description is omitted from tool results.

Summaries use `YYYY-MM` and one uppercase currency code, for example `EUR`.
Other currencies contribute only to exclusion counts. Trends return a
`months` array of up to 24 consecutive months, inclusive, oldest first.
The API determines ownership from the authenticated identity.

## API client

`BudgetBuddyApi` declares the thirteen upstream routes using Spring HTTP service
annotations, generated path constants and contract DTOs. Spring binds and
encodes typed parameters. Omitted filters stay absent so the API owns defaults
for pagination and sort order.

`BudgetBuddyClient` exchanges the authenticated caller's token per invocation
and handles failures before Spring AI can expose upstream details. Never store
credentials in the shared HTTP client. Boot supplies timeouts and redirect
policy. The API group configurer sets the validated origin and rejects
non-success responses.

Spring RestClient classifies API errors. For HTTP 400 the client decodes
`application/problem+json` using the generated `Problem` and `FieldError` records.
It returns field names and messages, or `detail` when no field errors exist.
Missing or malformed problems receive generic input guidance.
The tools give fixed guidance for authentication (401), permissions (403),
missing records (404), conflicts (409) and rate limits (429). Raw HTTP responses and
exception messages stay private. Token exchange failures,
timeouts and server errors leave the outcome unconfirmed. Check current data
before retrying a write. The tools do not retry automatically.

## Category writes

| Tool | Budget Buddy route | Arguments |
|---|---|---|
| `create_category` | `POST /v1/categories` | `name`, optional `monthlyBudget` |
| `update_category` | `PUT /v1/categories/{categoryId}` | `categoryId` (UUID), `name`, either `monthlyBudget` or `clearMonthlyBudget: true` |

Both tools return the saved category, including its ID. Budgets are nonnegative
integers in minor currency units. Zero is a budget. Omit the budget on creation
to create a category without one.

Updates replace the whole category. Read it with `get_category` first and
carry over unchanged values. To rename a category without a budget, pass
`clearMonthlyBudget: true`. The server rejects updates that supply both a
budget and a request to clear it, or neither.

Review writes in the client before approving them. Creation is not idempotent.
If the outcome is uncertain, check `list_categories` before retrying.

## Transaction writes

| Tool | Budget Buddy route | Arguments |
|---|---|---|
| `create_transaction` | `POST /v1/transactions` | `categoryId`, `amount`, `type`, `currency`, `date`, optional `description` |
| `update_transaction` | `PUT /v1/transactions/{transactionId}` | `transactionId`, all required creation fields, either `description` or `clearDescription: true` |

Both tools return the saved transaction with its ID. Use a category UUID,
a positive integer amount in minor units, `INCOME` or `EXPENSE`, an uppercase
ISO 4217 currency code and a `YYYY-MM-DD` date. For example, use `1299`
for EUR 12.99. A description must contain 1–255 characters.

Updates replace the whole transaction. Read it with `get_transaction` and
carry over unchanged fields, including the description. Set
`clearDescription: true` to remove a note or keep the transaction without one.
If creation has an uncertain outcome, check `list_transactions` before retrying
to avoid recording the same transaction twice.

## Deletions

| Tool | Budget Buddy route | Required argument |
|---|---|---|
| `delete_transaction` | `DELETE /v1/transactions/{transactionId}` | `transactionId` (UUID) |
| `delete_category` | `DELETE /v1/categories/{categoryId}` | `categoryId` (UUID) |

Both deletions are permanent. Verify the record with `get_transaction` or
`get_category` and confirm the exact target in the client before approving.
Each call sends one DELETE request. The tool returns `deletedId` only after
the API responds with HTTP 204. If the result is uncertain, check the record
before retrying. A repeated delete may return a missing-record error.

## Observability

The service imports `budget-buddy-observability.properties` from the shared
Spring service convention. Metrics, traces and logs have separate export
settings and default to off. Enable each only after the private collector is ready.

The Boot-managed API client propagates W3C trace context. The token exchange
client strips trace headers before contacting the identity provider.

### OTLP logs

Enable `MANAGEMENT_LOGGING_EXPORT_OTLP_ENABLED=true` and set
`MANAGEMENT_OPENTELEMETRY_LOGGING_EXPORT_OTLP_ENDPOINT` to the private
collector URL ending in `/v1/logs`. The MCP client logs HTTP 400, 404 and 409 at DEBUG.
Other HTTP errors, connection failures and failed token exchanges use WARN.
Unexpected runtime failures use ERROR. Logs include the HTTP status when
available and omit arguments, credentials, exception text and response bodies.
The shared appender sends application warnings and errors with active trace
and span IDs. Only sampled traces are available in Tempo.

### OTLP metrics

The shared Spring service plugin supplies the metrics exporter. Export is
disabled by default. Once the MCP container has a private route to Alloy,
set `MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED=true` and
`MANAGEMENT_OTLP_METRICS_EXPORT_URL` to the collector's full HTTP endpoint
ending in `/v1/metrics`. Use `MANAGEMENT_OTLP_METRICS_EXPORT_STEP=60s` for
one-minute exports. Verify the service name `budget-buddy-mcp-server` and
keep cloud credentials on the collector.

## Build and test

The `com.budget.buddy.spring-service` plugin supplies the Java toolchain, shared
Spring dependencies, contracts, test suites and quality checks. The plugin
and shared CI both default to Java 25.

Use credentials with read access to both `budget-buddy-gradle-conventions`
and `budget-buddy-contracts`. Set `GITHUB_ACTOR` and `GITHUB_TOKEN`
or configure `gpr.user` and `gpr.key` in
`~/.gradle/gradle.properties`. Keep credentials outside the repository.

Run `./gradlew clean build` for Spotless, tests, JaCoCo and packaging.
Run `./gradlew spotlessApply` to format Java sources. Refresh dependency locks
after dependency changes with `./gradlew dependencies --write-locks --no-configuration-cache`.

Use `src/test` for unit tests and `src/integrationTest` for Spring integration
tests. The handshake tests use MockMvc and signed JWTs verified by the Spring Boot
decoder with an in-memory test key.
They require neither a live identity provider nor a database.

The application root package is `com.budget.buddy.mcp`. Configuration, upstream
API clients and MCP tools live in `config`, `client` and `tools` subpackages.

## Run locally

Set `MCP_PUBLIC_ORIGIN=http://localhost:8081` for local development. For a public
deployment configure the external HTTPS origin, for example
`https://mcp.example.org`. Use HTTP only for local testing. Spring Boot checks
that the property is present and parses as a URI. Verify the scheme, host and
port in deployment configuration and omit credentials, paths, query strings
and fragments. The origin controls the advertised resource and is the default
allowed browser origin. The `security.cors` block in `application.yaml` applies
only to the MCP endpoint. It permits POST without browser credentials.

Spring Security derives the challenge URL from the request. At the reverse
proxy, allow only the public host and strip client-supplied forwarding headers.
If TLS terminates there, have the proxy set `X-Forwarded-Host` and `X-Forwarded-Proto`
and use `SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=FRAMEWORK` only when the server is
reachable exclusively through that trusted proxy.

Set the [delegated access settings](#delegated-api-access) below. Spring Boot
validates configuration at startup. Start the server
with `./gradlew bootRun --args='--server.port=8081'` alongside the API.
Check `http://localhost:8081/actuator/health` for readiness.

## Connect an OAuth client

1. Register the client with the configured issuer using its exact redirect URI
   and authorization code flow with PKCE (S256). Configure the provider to
   issue JWT access tokens for both the MCP and API audiences. Use the public MCP URL as
   the audience when supported. The issuer handles login and registration.
2. Configure a Streamable HTTP client with the registered client ID and
   `http://localhost:8081/mcp` (use the public HTTPS URL remotely).
3. Check discovery with the commands below. The anonymous POST should return
   401 with a Bearer challenge pointing to the second URL. The JSON should
   identify the MCP URL and issuer. Route both URLs through the proxy.

```sh
curl -i -X POST http://localhost:8081/mcp
curl -i http://localhost:8081/.well-known/oauth-protected-resource
```

Complete login in the client. It should retry initialization with the access
token in the Authorization header and show `budget-buddy-mcp-server`.

Only POST requests to the configured MCP endpoint are exempt from CSRF token
checks. This lets anonymous clients receive the OAuth challenge without a
session. Authentication requires an explicit bearer header. Revisit this
exemption before enabling cookies, sessions or other browser-managed credentials.

## Delegated API access

Each call uses Spring Security's
[token exchange client](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorization-grants.html)
to obtain a separate JWT for the same subject. The API receives only that JWT.
There is no shared user token cache or service-account fallback.

**Deploy API client validation before requesting the API audience.**
Set the API's `OIDC_ALLOWED_CLIENT_IDS` to the web and confidential exchange
client IDs. Verify the API returns 401 for a public caller's token even when
it has the API audience. Only then configure the public caller to request
both audiences using the issuer's supported scopes or resource settings.
Keep the two resource servers' configured audiences distinct.

Both approved clients have the user's normal API permissions, including
writes and account operations. MCP exposes only the routes listed above.
Treat exchanged tokens as sensitive credentials with full user access.

Use an issuer that supports OAuth 2.0
token exchange (RFC 8693), Private Key JWT and signed JWT access tokens.
Spring Boot discovers the token endpoint and signing keys from the issuer
metadata at startup. The incoming JWT must include both the MCP and API
audiences and match the configured caller client ID. Additional audiences are allowed.
The exchanged JWT must contain only the API audience, the same subject and
the exchange client ID. Never forward the original token.

| Setting | Purpose |
|---|---|
| `OIDC_ISSUER_URI` | HTTPS issuer URL used for discovery and token validation |
| `OIDC_AUDIENCES` | MCP audience required on the incoming token |
| `MCP_CALLER_CLIENT_ID` | Public OAuth client using PKCE |
| `MCP_EXCHANGE_CLIENT_ID` | Separate confidential client using Private Key JWT |
| `MCP_EXCHANGE_KEY_FILE` | Read-only path to a private RSA JWK with a `kid`, outside source control |
| `MCP_EXCHANGE_ASSERTION_AUDIENCE` | Optional client assertion audience. Spring defaults to the token endpoint. Set to the issuer URL if required. |
| `MCP_API_AUDIENCE` | API audience required on the incoming token and the sole audience on the exchanged token |
| `MCP_API_ORIGIN` | Trusted HTTPS origin of the API |

Register the matching public key with the exchange client. Mount a single
private JSON Web Key (RFC 7517). Convert any vendor-specific key export
offline before deployment. Keep the original key ID and never commit the key.

The tests use generated keys and simulate the issuer and API. They check
the request and token validation independently of live issuer policy.
The API applies its normal permissions to reads and writes.

## CI and releases

The GitHub Actions workflows use the same pinned Budget Buddy workflows as
the API. Gradle builds run on relevant pull requests and pushes to main.
Pull requests also run the shared policy and title checks. Use Conventional
Commits for PR titles. Container checks build for AMD64 and ARM64.

The application release profile determines the next release from commits on
main. A published GitHub release triggers the multi-platform GHCR workflow.
Keep the local Gradle version in X.Y.Z format for candidate images.
Production images use the release tag. The workflows do not deploy the server.

Dependabot checks Gradle and GitHub Actions weekly. Keep shared workflow
references grouped so that the policy check sees one revision across all files.
