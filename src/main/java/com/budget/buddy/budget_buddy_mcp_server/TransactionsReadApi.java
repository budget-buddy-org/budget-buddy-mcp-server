package com.budget.buddy.budget_buddy_mcp_server;

import static com.budget.buddy.budget_buddy_contracts.generated.api.TransactionsApi.PATH_LIST_TRANSACTIONS;

import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedTransactions;
import org.springframework.http.HttpHeaders;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

interface TransactionsReadApi {
  @GetExchange(PATH_LIST_TRANSACTIONS)
  PaginatedTransactions listTransactions(
      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
      @RequestParam MultiValueMap<String, String> parameters);
}
