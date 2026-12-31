package com.budget.buddy.mcp.tools;

import com.budget.buddy.contracts.generated.model.MonthlySummary;
import com.budget.buddy.contracts.generated.model.PaginatedTransactions;
import com.budget.buddy.contracts.generated.model.Transaction;
import com.budget.buddy.contracts.generated.model.TransactionType;
import com.budget.buddy.contracts.generated.model.TransactionWrite;
import com.budget.buddy.mcp.client.BudgetBuddyClient;
import io.modelcontextprotocol.common.McpTransportContext;
import java.time.LocalDate;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
record TransactionTools(BudgetBuddyClient client) {
  @McpTool(
      name = "delete_transaction",
      description =
          "Permanently delete one transaction by ID. Verify the target with get_transaction and confirm the deletion with the user first.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = true,
              idempotentHint = true,
              openWorldHint = false))
  public DeletionResult deleteTransaction(McpTransportContext context, UUID transactionId) {
    return client.execute(
        context,
        (api, auth) ->
            DeletionResult.confirmed(transactionId, api.deleteTransaction(auth, transactionId)));
  }

  @McpTool(
      name = "create_transaction",
      description =
          "Record one expense or income. Check list_transactions before retrying an uncertain creation.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = false,
              idempotentHint = false,
              openWorldHint = false))
  public Transaction createTransaction(
      McpTransportContext context,
      UUID categoryId,
      @McpToolParam(description = "Positive amount in minor units, e.g. 1299 for EUR 12.99")
          Long amount,
      TransactionType type,
      @McpToolParam(description = "Uppercase ISO 4217 currency code") String currency,
      @McpToolParam(description = "Transaction date (YYYY-MM-DD)") LocalDate date,
      @McpToolParam(required = false, description = "Note of 1–255 characters")
          @Nullable String description) {
    var body =
        new TransactionWrite(
            categoryId, amount, type, Currency.getInstance(currency), date, description);
    return client.execute(context, (api, auth) -> api.createTransaction(auth, body));
  }

  @McpTool(
      name = "update_transaction",
      description =
          "Replace one transaction. Read it first with get_transaction and carry over unchanged values. Supply description or set clearDescription to true.",
      generateOutputSchema = true,
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = true,
              idempotentHint = true,
              openWorldHint = false))
  public Transaction updateTransaction(
      McpTransportContext context,
      UUID transactionId,
      UUID categoryId,
      @McpToolParam(description = "Positive amount in minor units, e.g. 1299 for EUR 12.99")
          Long amount,
      TransactionType type,
      @McpToolParam(description = "Uppercase ISO 4217 currency code") String currency,
      @McpToolParam(description = "Transaction date (YYYY-MM-DD)") LocalDate date,
      @McpToolParam(required = false, description = "Note of 1–255 characters")
          @Nullable String description,
      @McpToolParam(required = false, description = "Set true only to save without a note")
          @Nullable Boolean clearDescription) {
    boolean hasDescription = description != null;
    if (hasDescription == Boolean.TRUE.equals(clearDescription)) {
      throw new IllegalArgumentException("Specify either description or clearDescription=true.");
    }
    var body =
        new TransactionWrite(
            categoryId, amount, type, Currency.getInstance(currency), date, description);
    return client.execute(context, (api, auth) -> api.updateTransaction(auth, transactionId, body));
  }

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
    var filters = new LinkedHashMap<String, @Nullable Object>();
    filters.put("amountMin", amountMin);
    filters.put("amountMax", amountMax);
    filters.put("categoryId", categoryId);
    filters.put("type", type);
    filters.put("query", query);
    return client.execute(
        context, (api, auth) -> api.listTransactions(auth, page, size, filters, start, end, sort));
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
    return client.execute(context, (api, auth) -> api.getTransaction(auth, transactionId));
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
    return client.execute(
        context, (api, auth) -> api.getTransactionsSummary(auth, month, currency));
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
    return new Trend(
        client.execute(
            context, (api, auth) -> api.getTransactionsSummaryTrend(auth, from, to, currency)));
  }
}
