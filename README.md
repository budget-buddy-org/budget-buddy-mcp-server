# Budget Buddy MCP Server

Standalone Java 25 service using Spring Boot 4.2 and Spring AI 2.1 over stateless
Streamable HTTP. The server supports MCP initialization at `POST /mcp`.
The optional `mcp-read` profile configures delegated API access.
This server does not register financial tools yet.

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

Set `OIDC_ISSUER_URI` to the issuer URL and `OIDC_AUDIENCES` to the expected
MCP audience or a comma-separated list. At least one nonblank audience is required.
Use a distinct audience from the REST API. Start the server
with `./gradlew bootRun --args='--server.port=8081'` alongside the API.
Check `http://localhost:8081/actuator/health` for readiness.

## Connect an OAuth client

1. Register the client with the configured issuer using its exact redirect URI
   and authorization code flow with PKCE (S256). Configure the provider to
   issue JWT access tokens for the MCP audience. Use the public MCP URL as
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

## Enable delegated reads

Delegation is disabled by default. Each API read uses Spring Security's
[token exchange client](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorization-grants.html)
to obtain a separate JWT for the same subject. The API receives only that JWT.
There is no shared user token cache or service-account fallback.

Both clients belong to the existing **Budget Buddy MCP** project. With the
`mcp-read` profile active, the server checks the signed `client_id` on
every MCP request. Only the configured ChatGPT client can call MCP. Only
the exchange client can use the MCP project audience at the API.

1. Keep the ChatGPT application's PKCE login and callback. Use its client ID for
   `MCP_CALLER_CLIENT_ID`. Include the MCP project audience scope
   `urn:zitadel:iam:org:project:id:<mcp-project-id>:aud` in the base scopes.
2. Use a separate **MCP Server** application with **Token Exchange** and
   **Private Key JWT**. Set `MCP_EXCHANGE_CLIENT_ID` and mount its application
   key JSON read-only at `MCP_EXCHANGE_KEY_FILE`. Keep the key outside source control.
3. Enable `mcp-read` on the API first. Configure both client IDs and
   `MCP_OIDC_AUDIENCE` there. Keep the regular API audiences unchanged.
4. On MCP, set `OIDC_AUDIENCES` to the single MCP project ID, `OIDC_ISSUER_URI`
   to the HTTPS ZITADEL issuer and `MCP_API_ORIGIN` to the trusted HTTPS API
   origin. Enable `mcp-read` alongside existing profiles.

Spring Security signs each exchange request using
[`private_key_jwt`](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/client-authentication.html).
The assertion audience is the [ZITADEL issuer](https://zitadel.com/docs/apis/openidoauth/authn-methods).
The service reads the key at startup. To rotate it, mount the new file, restart
MCP and verify a successful exchange before revoking the old key.

To disable access, disable the exchange client and remove the profile from MCP
first, then from the API. Retain the MCP audience scope for normal login.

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
