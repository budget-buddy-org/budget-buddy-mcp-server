# Budget Buddy MCP Server

Standalone Java 25 service using Spring Boot 4.2 and Spring AI 2.1 over stateless
Streamable HTTP. The server supports MCP initialization at `POST /mcp`.
No financial tools or downstream API calls are registered yet.

## Build and test

For the Budget Buddy contracts package, set `GITHUB_ACTOR` and `GITHUB_TOKEN`
with package read access, or configure `gpr.user` and `gpr.key` in
`~/.gradle/gradle.properties`. Keep credentials outside the repository.

Run `./gradlew clean build` for Spotless, tests, JaCoCo and packaging.
Run `./gradlew spotlessApply` to format Java sources.

Gradle verifies downloaded artifacts against `gradle/verification-metadata.xml`.
For an intentional dependency change, refresh the locks and checksums together.

```sh
./gradlew --no-configuration-cache --write-locks --write-verification-metadata sha256 dependencies build
git diff -- gradle.lockfile gradle/verification-metadata.xml
```

Check new hashes against the publisher's artifacts before committing them.
Investigate a changed hash for an unchanged version before accepting it.
Run `./gradlew clean build` again with normal verification enabled.

Use `src/test` for unit tests and `src/integrationTest` for Spring integration
tests. The handshake tests use MockMvc and a simulated JWT principal.
They require neither a live identity provider nor a database.

## Run locally

Set `OIDC_ISSUER_URI` to the issuer URL and `OIDC_AUDIENCES` to the expected
MCP audience. Use a distinct audience from the REST API. Start the server
with `./gradlew bootRun --args='--server.port=8081'` alongside the API.
Check `http://localhost:8081/actuator/health` for readiness.

Before connecting external clients, verify OAuth discovery and client registration
with the selected provider. Add delegated API access and tool-specific scope
checks before exposing financial data. The contracts JAR supplies MVC interfaces
and models. An outbound API client still needs to be implemented.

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
