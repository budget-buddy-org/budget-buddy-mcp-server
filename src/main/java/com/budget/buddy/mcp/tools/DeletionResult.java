package com.budget.buddy.mcp.tools;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

record DeletionResult(UUID deletedId) {
  static DeletionResult confirmed(UUID id, ResponseEntity<Void> response) {
    if (!HttpStatus.NO_CONTENT.equals(response.getStatusCode())) {
      throw new IllegalStateException("Unexpected deletion response.");
    }
    return new DeletionResult(id);
  }
}
