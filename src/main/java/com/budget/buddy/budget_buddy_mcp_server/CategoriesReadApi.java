package com.budget.buddy.budget_buddy_mcp_server;

import static com.budget.buddy.budget_buddy_contracts.generated.api.CategoriesApi.PATH_LIST_CATEGORIES;

import com.budget.buddy.budget_buddy_contracts.generated.model.PaginatedCategories;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

interface CategoriesReadApi {
  @GetExchange(PATH_LIST_CATEGORIES)
  PaginatedCategories listCategories(
      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
      @RequestParam(value = "page", required = false) @Nullable Integer page,
      @RequestParam(value = "size", required = false) @Nullable Integer size);
}
