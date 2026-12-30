package com.budget.buddy.mcp.tools;

import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTION;
import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTIONS_SUMMARY;
import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTIONS_SUMMARY_TREND;
import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_LIST_TRANSACTIONS;

import com.budget.buddy.budget_buddy_contracts.generated.model.MonthlySummary;
import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedTransactions;
import com.budget.buddy.budget_buddy_contracts.generated.model.Transaction;
import com.budget.buddy.budget_buddy_contracts.generated.model.TransactionType;
import com.budget.buddy.mcp.client.BudgetBuddyClient;
import io.modelcontextprotocol.common.McpTransportContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
record TransactionTools(BudgetBuddyClient client) {
  @McpTool(
      name = "list_transactions",
      description =
          "Search your transactions by date, category, type, text or amount. Amounts are in minor units of each transaction's currency. Dates and amounts are inclusive.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public PaginatedTransactions listTransactions(
      McpTransportContext context,
      @McpToolParam(required = false, description = "Zero-based page, default 0")
          @Nullable Integer page,
      @McpToolParam(required = false, description = "Page size, 1–200, default 20")
          @Nullable Integer size,
      @McpToolParam(required = false, description = "Text in the description or category name")
          @Nullable String query,
      @Nullable Long amountMin,
      @Nullable Long amountMax,
      @Nullable UUID categoryId,
      @Nullable LocalDate start,
      @Nullable LocalDate end,
      @Nullable TransactionType type,
      @McpToolParam(required = false, description = "Date order, asc or desc (default desc)")
          @Nullable String sort) {
    return client.get(
        context,
        PaginatedTransactions.class,
        uri -> {
          uri.path(PATH_LIST_TRANSACTIONS)
              .queryParamIfPresent("page", Optional.ofNullable(page))
              .queryParamIfPresent("size", Optional.ofNullable(size))
              .queryParamIfPresent("amountMin", Optional.ofNullable(amountMin))
              .queryParamIfPresent("amountMax", Optional.ofNullable(amountMax))
              .queryParamIfPresent("categoryId", Optional.ofNullable(categoryId))
              .queryParamIfPresent("start", Optional.ofNullable(start))
              .queryParamIfPresent("end", Optional.ofNullable(end))
              .queryParamIfPresent("type", Optional.ofNullable(type));
          if (query != null) {
            uri.queryParam("query", "{query}");
          }
          if (sort != null) {
            uri.queryParam("sort", "{sort}");
          }
          return uri.build(
              Map.of("query", Objects.toString(query, ""), "sort", Objects.toString(sort, "")));
        });
  }

  @McpTool(
      name = "get_transaction",
      description = "Get one of your transactions by ID. The amount is in minor units.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public Transaction getTransaction(McpTransportContext context, UUID transactionId) {
    return client.get(
        context, Transaction.class, uri -> uri.path(PATH_GET_TRANSACTION).build(transactionId));
  }

  @McpTool(
      name = "get_transactions_summary",
      description =
          "Get monthly income, expense, balance and transaction counts for one currency. Amounts are in minor units. Other currencies are counted separately.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public MonthlySummary getTransactionsSummary(
      McpTransportContext context,
      @McpToolParam(description = "Calendar month (YYYY-MM)") String month,
      @McpToolParam(description = "Uppercase ISO 4217 currency code") String currency) {
    return client.get(
        context,
        MonthlySummary.class,
        uri ->
            uri.path(PATH_GET_TRANSACTIONS_SUMMARY)
                .queryParam("month", "{month}")
                .queryParam("currency", "{currency}")
                .build(month, currency));
  }

  record Trend(List<MonthlySummary> months) {}

  @McpTool(
      name = "get_transactions_summary_trend",
      description =
          "Get up to 24 consecutive monthly summaries for one currency, oldest first, including empty months. Amounts are in minor units.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = true,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public Trend getTransactionsSummaryTrend(
      McpTransportContext context,
      @McpToolParam(description = "First month (YYYY-MM), inclusive") String from,
      @McpToolParam(description = "Last month (YYYY-MM), inclusive") String to,
      @McpToolParam(description = "Uppercase ISO 4217 currency code") String currency) {
    var months =
        client.get(
            context,
            MonthlySummary[].class,
            uri ->
                uri.path(PATH_GET_TRANSACTIONS_SUMMARY_TREND)
                    .queryParam("from", "{from}")
                    .queryParam("to", "{to}")
                    .queryParam("currency", "{currency}")
                    .build(from, to, currency));
    return new Trend(List.of(months));
  }
}
