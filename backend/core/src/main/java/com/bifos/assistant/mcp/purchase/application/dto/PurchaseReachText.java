package com.bifos.assistant.mcp.purchase.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 결제가 확인되지 않은 사이트를 알리는 {@code purchase_reach} 칸이다. 문장은 비서가 쓴다. */
public record PurchaseReachText(List<Site> sites, String instruction) {

    /** @param reached 이 사용자가 가장 멀리 간 단계의 이름. 기록이 없으면 null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Site(String site, @Nullable String reached) {
    }
}
