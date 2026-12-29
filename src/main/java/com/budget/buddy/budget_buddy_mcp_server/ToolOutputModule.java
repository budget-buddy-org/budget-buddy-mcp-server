package com.budget.buddy.budget_buddy_mcp_server;

import com.budget.buddy.budget_buddy_contracts.generated.model.Category;
import com.budget.buddy.budget_buddy_contracts.generated.model.CategorySpendingRow;
import com.budget.buddy.budget_buddy_contracts.generated.model.Transaction;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.module.SimpleModule;

/**
 * Spring AI loads Jackson modules with ServiceLoader for its tool mapper. Its generated schemas
 * allow optional fields to be absent but reject explicit nulls.
 */
public final class ToolOutputModule extends SimpleModule {
  public ToolOutputModule() {
    setMixInAnnotation(Category.class, OmitNulls.class);
    setMixInAnnotation(CategorySpendingRow.class, OmitNulls.class);
    setMixInAnnotation(Transaction.class, OmitNulls.class);
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private interface OmitNulls {}
}
