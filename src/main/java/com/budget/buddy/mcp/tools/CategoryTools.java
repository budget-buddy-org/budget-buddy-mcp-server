package com.budget.buddy.mcp.tools;

import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_CREATE_CATEGORY;
import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_GET_CATEGORIES_SUMMARY;
import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_GET_CATEGORY;
import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_LIST_CATEGORIES;
import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_UPDATE_CATEGORY;

import com.budget.buddy.budget_buddy_contracts.generated.model.Category;
import com.budget.buddy.budget_buddy_contracts.generated.model.CategorySpendingSummary;
import com.budget.buddy.budget_buddy_contracts.generated.model.CategoryWrite;
import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedCategories;
import com.budget.buddy.mcp.client.BudgetBuddyClient;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
record CategoryTools(BudgetBuddyClient client) {
  @McpTool(
      name = "list_categories",
      description =
          "List your categories by name, including IDs and monthly budgets in minor units.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public PaginatedCategories listCategories(
      McpTransportContext context,
      @McpToolParam(required = false, description = "Zero-based page, default 0")
          @Nullable Integer page,
      @McpToolParam(required = false, description = "Page size, 1–200, default 20")
          @Nullable Integer size) {
    return client.get(
        context,
        PaginatedCategories.class,
        uri ->
            uri.path(PATH_LIST_CATEGORIES)
                .queryParamIfPresent("page", Optional.ofNullable(page))
                .queryParamIfPresent("size", Optional.ofNullable(size))
                .build());
  }

  @McpTool(
      name = "get_category",
      description =
          "Get one of your categories by ID, including its monthly budget in minor units.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public Category getCategory(McpTransportContext context, UUID categoryId) {
    return client.get(
        context, Category.class, uri -> uri.path(PATH_GET_CATEGORY).build(categoryId));
  }

  @McpTool(
      name = "create_category",
      description = "Create one category with an optional monthly budget in minor units.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = false,
              idempotentHint = false,
              openWorldHint = false))
  public Category createCategory(
      McpTransportContext context,
      String name,
      @McpToolParam(
              required = false,
              description = "Nonnegative budget in minor units. Omit for no budget.")
          @Nullable Long monthlyBudget) {
    return client.post(
        context, Category.class, PATH_CREATE_CATEGORY, new CategoryWrite(name, monthlyBudget));
  }

  @McpTool(
      name = "update_category",
      description =
          "Replace a category's name and monthly budget. Read the category first and carry over unchanged values. Supply a budget or set clearMonthlyBudget to true.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = true,
              idempotentHint = true,
              openWorldHint = false))
  public Category updateCategory(
      McpTransportContext context,
      UUID categoryId,
      String name,
      @McpToolParam(
              required = false,
              description = "Nonnegative budget in minor units. Zero sets a zero budget.")
          @Nullable Long monthlyBudget,
      @McpToolParam(
              required = false,
              description = "Set true only to leave the category without a budget.")
          @Nullable Boolean clearMonthlyBudget) {
    boolean hasBudget = monthlyBudget != null;
    boolean clearBudget = Boolean.TRUE.equals(clearMonthlyBudget);
    if (hasBudget == clearBudget) {
      throw new IllegalArgumentException(
          "Specify either monthlyBudget or clearMonthlyBudget=true.");
    }
    return client.put(
        context,
        Category.class,
        PATH_UPDATE_CATEGORY,
        categoryId,
        new CategoryWrite(name, monthlyBudget));
  }

  @McpTool(
      name = "get_categories_summary",
      description =
          "Get monthly expenses and budgets by category, including categories with zero spending. Amounts are in minor units. Other currencies are counted separately.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public CategorySpendingSummary getCategoriesSummary(
      McpTransportContext context,
      @McpToolParam(description = "Calendar month (YYYY-MM)") String month,
      @McpToolParam(description = "Uppercase ISO 4217 currency code") String currency) {
    return client.get(
        context,
        CategorySpendingSummary.class,
        uri ->
            uri.path(PATH_GET_CATEGORIES_SUMMARY)
                .queryParam("month", "{month}")
                .queryParam("currency", "{currency}")
                .build(month, currency));
  }
}
