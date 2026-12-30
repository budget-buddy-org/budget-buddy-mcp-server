plugins {
  id("com.budget.buddy.spring-service") version "1.3.0"
}

description = "MCP server for Budget Buddy"

dependencyManagement {
  imports {
    mavenBom("org.springframework.ai:spring-ai-bom:2.1.1")
  }
}

dependencies {
  implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
  implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
  implementation("org.springframework.boot:spring-boot-starter-restclient")
  implementation("com.budget.buddy:budget-buddy-contracts:10.0.0!!")
}
