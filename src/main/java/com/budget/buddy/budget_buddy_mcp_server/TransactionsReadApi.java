package com.budget.buddy.budget_buddy_mcp_server;

import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_LIST_TRANSACTIONS;

import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedTransactions;
import com.budget.buddy.budget_buddy_contracts.generated.model.TransactionType;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

interface TransactionsReadApi {
  @GetExchange(PATH_LIST_TRANSACTIONS)
  PaginatedTransactions listTransactions(
      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
      @RequestParam(value = "page", required = false) @Nullable Integer page,
      @RequestParam(value = "size", required = false) @Nullable Integer size,
      @RequestParam(value = "amountMin", required = false) @Nullable Long amountMin,
      @RequestParam(value = "amountMax", required = false) @Nullable Long amountMax,
      @RequestParam(value = "categoryId", required = false) @Nullable UUID categoryId,
      @RequestParam(value = "start", required = false) @DateTimeFormat(iso = ISO.DATE)
          @Nullable LocalDate start,
      @RequestParam(value = "end", required = false) @DateTimeFormat(iso = ISO.DATE)
          @Nullable LocalDate end,
      @RequestParam(value = "type", required = false) @Nullable TransactionType type,
      @RequestParam(value = "query", required = false) @Nullable String query,
      @RequestParam(value = "sort", required = false) @Nullable String sort);
}
