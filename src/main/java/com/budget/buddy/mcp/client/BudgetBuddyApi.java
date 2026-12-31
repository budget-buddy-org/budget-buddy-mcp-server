package com.budget.buddy.mcp.client;

import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_CREATE_CATEGORY;
import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_DELETE_CATEGORY;
import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_GET_CATEGORIES_SUMMARY;
import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_GET_CATEGORY;
import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_LIST_CATEGORIES;
import static com.budget.buddy.contracts.generated.api.CategoriesApi.PATH_UPDATE_CATEGORY;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_CREATE_TRANSACTION;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_DELETE_TRANSACTION;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTION;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTIONS_SUMMARY;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_GET_TRANSACTIONS_SUMMARY_TREND;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_LIST_TRANSACTIONS;
import static com.budget.buddy.contracts.generated.api.TransactionsApi.PATH_UPDATE_TRANSACTION;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

import com.budget.buddy.contracts.generated.model.Category;
import com.budget.buddy.contracts.generated.model.CategorySpendingSummary;
import com.budget.buddy.contracts.generated.model.CategoryWrite;
import com.budget.buddy.contracts.generated.model.MonthlySummary;
import com.budget.buddy.contracts.generated.model.PaginatedCategories;
import com.budget.buddy.contracts.generated.model.PaginatedTransactions;
import com.budget.buddy.contracts.generated.model.Transaction;
import com.budget.buddy.contracts.generated.model.TransactionWrite;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.annotation.PutExchange;

public interface BudgetBuddyApi {
  @GetExchange(PATH_LIST_CATEGORIES)
  PaginatedCategories listCategories(
      @RequestHeader(AUTHORIZATION) String authorization,
      @RequestParam @Nullable Integer page,
      @RequestParam @Nullable Integer size);

  @GetExchange(PATH_GET_CATEGORY)
  Category getCategory(
      @RequestHeader(AUTHORIZATION) String authorization, @PathVariable UUID categoryId);

  @GetExchange(PATH_GET_CATEGORIES_SUMMARY)
  CategorySpendingSummary getCategoriesSummary(
      @RequestHeader(AUTHORIZATION) String authorization,
      @RequestParam String month,
      @RequestParam String currency);

  @DeleteExchange(PATH_DELETE_CATEGORY)
  ResponseEntity<Void> deleteCategory(
      @RequestHeader(AUTHORIZATION) String authorization, @PathVariable UUID categoryId);

  @PostExchange(PATH_CREATE_CATEGORY)
  Category createCategory(
      @RequestHeader(AUTHORIZATION) String authorization, @RequestBody CategoryWrite body);

  @PutExchange(PATH_UPDATE_CATEGORY)
  Category updateCategory(
      @RequestHeader(AUTHORIZATION) String authorization,
      @PathVariable UUID categoryId,
      @RequestBody CategoryWrite body);

  @DeleteExchange(PATH_DELETE_TRANSACTION)
  ResponseEntity<Void> deleteTransaction(
      @RequestHeader(AUTHORIZATION) String authorization, @PathVariable UUID transactionId);

  @PostExchange(PATH_CREATE_TRANSACTION)
  Transaction createTransaction(
      @RequestHeader(AUTHORIZATION) String authorization, @RequestBody TransactionWrite body);

  @PutExchange(PATH_UPDATE_TRANSACTION)
  Transaction updateTransaction(
      @RequestHeader(AUTHORIZATION) String authorization,
      @PathVariable UUID transactionId,
      @RequestBody TransactionWrite body);

  @GetExchange(PATH_LIST_TRANSACTIONS)
  PaginatedTransactions listTransactions(
      @RequestHeader(AUTHORIZATION) String authorization,
      @RequestParam @Nullable Integer page,
      @RequestParam @Nullable Integer size,
      @RequestParam Map<String, @Nullable Object> filters,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate start,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate end,
      @RequestParam @Nullable String sort);

  @GetExchange(PATH_GET_TRANSACTION)
  Transaction getTransaction(
      @RequestHeader(AUTHORIZATION) String authorization, @PathVariable UUID transactionId);

  @GetExchange(PATH_GET_TRANSACTIONS_SUMMARY)
  MonthlySummary getTransactionsSummary(
      @RequestHeader(AUTHORIZATION) String authorization,
      @RequestParam String month,
      @RequestParam String currency);

  @GetExchange(PATH_GET_TRANSACTIONS_SUMMARY_TREND)
  List<MonthlySummary> getTransactionsSummaryTrend(
      @RequestHeader(AUTHORIZATION) String authorization,
      @RequestParam String from,
      @RequestParam String to,
      @RequestParam String currency);
}
