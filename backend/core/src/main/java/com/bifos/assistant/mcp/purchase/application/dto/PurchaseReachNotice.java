package com.bifos.assistant.mcp.purchase.application.dto;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 결제가 확인되지 않아 이번에 알리기로 정한 사이트들이다(docs/features/connectors/purchase-site-reach/design.md 「안내할 사실」).
 *
 * @param executionId 출처 줄을 남긴 실행. 알릴 것이 없으면 null
 * @param sites 출처 줄을 남긴 등록 도메인
 * @param body 도구 결과에 넣을 값. 알릴 것이 없으면 null
 */
public record PurchaseReachNotice(Long executionId, List<String> sites, @Nullable PurchaseReachText body) {


    public static final PurchaseReachNotice NONE = new PurchaseReachNotice(null, List.of(), null);

    /** 도구 결과에 항목을 넣는다. 알릴 것이 없으면 그대로 둔다. */
    public void putInto(Map<String, Object> result) {
        if (body != null) {
            result.put("purchase_reach", body);
        }
    }
}
