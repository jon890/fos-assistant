package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import java.util.Optional;

/** 주문서 준비 중인 탭과 주문서에서 범용 조작을 제한한다. 결제 권한을 부여하지 않는다. */
public interface PurchasePreparationGrants {
    boolean allows(Long userId, Long executionId, Long conversationId);


    boolean active(Long userId);


    Optional<Grant> find(Long userId, Long conversationId, Long rootId, String tabId, String url);
}
