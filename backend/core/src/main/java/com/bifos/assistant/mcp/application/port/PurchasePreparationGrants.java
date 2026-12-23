package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import java.util.Optional;
import java.time.Instant;
import java.util.UUID;
import com.bifos.assistant.usage.execution.domain.AgentExecution;

/** 주문서 준비 중인 탭과 주문서에서 범용 조작을 제한한다. 결제 권한을 부여하지 않는다. */
public interface PurchasePreparationGrants {
    boolean allows(Long userId, Long executionId, Long conversationId);


    /** 실행이 사람이 시작한 계획의 현재 하위 작업인지 확인한다. */
    boolean startedPlan(Long executionId);


    /** 구매로 등록한 일 안의 실행인지 확인한다. 뿌리 실행을 찾지 못하면 그렇다고 본다. */
    boolean registered(AgentExecution caller);


    /**
     * 구매로 등록한 일의 결과를 받아 답하는 실행이거나, 서버가 다시 떠 그 일이 쓰던 탭을 잊었을 수 있는 실행인지 확인한다.
     *
     * @param browserSince 지금 브라우저 화면이 켜진 시각. 모르면 {@code null}
     */
    boolean afterPurchase(AgentExecution caller, Instant browserSince);


    boolean active(Long userId);


    record Bound(UUID offerId, long revision, String tab, Instant since, String document) {
    }


    boolean usesChoice(AgentExecution caller);


    Optional<Bound> bind(AgentExecution caller, String tab, Instant since, String document, boolean initial);


    /** 사람이 마지막 선택으로 구매를 승인해 맡긴 주문서가 지금 이 탭인가. 확인 창에 막혀 문서를 읽지 못할 때 쓴다. 맡김을 바꾸지 않는다. */
    boolean assigned(AgentExecution caller, String tab, Instant since);


    void moving(AgentExecution caller, Bound bound);


    void moved(AgentExecution caller, Bound bound, String next);


    Optional<Grant> find(Long userId, Long conversationId, Long rootId, String tabId, String url);
}
