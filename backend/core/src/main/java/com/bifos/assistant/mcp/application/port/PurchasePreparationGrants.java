package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.domain.BrowserKey;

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


    /** 마지막 선택 방식의 일이 서버 기록으로 어디까지 왔는지다. 좌석을 잡았는지처럼 화면에서 아는 사실은 담지 않고 비서가 판단한다. 조작 권한을 주지 않는다. */
    enum ChoiceProgress {
        /** 구매 범위를 맡지 않은 실행이다 */
        NOT_PURCHASE,
        /** 조회만 맡았다 */
        LOOKUP,
        /** 주문서까지만 맡았고 사람이 고를 카드가 없다 */
        PREPARE_NO_CHOICE,
        /** 주문서까지만 맡았고 사람이 골랐다 */
        PREPARE,
        /** 구매를 맡았고 사람이 고를 카드가 없다 */
        NO_CHOICE,
        /** 카드가 사람의 선택이나 확인, 다시 찾기를 기다린다 */
        WAITING,
        /** 사람이 고르고 구매를 승인했다 */
        APPROVED,
        /** 사람이 오른 금액으로 결제하지 않기로 했다. 새 카드를 받지 않는다 */
        PRICE_DECLINED,
        /** 사람이 카드를 취소했다. 새 카드를 받지 않는다 */
        CANCELLED,
        /** 카드가 시간이 지났거나 다른 카드로 바뀌어 끝났다. 새 카드를 받지 않는다 */
        CLOSED,
        /** 결제를 보냈던 일에서 마지막 카드가 다시 고르기로 끝났다. 결제 묶음도 다시 고르는 중일 때만 새 카드를 띄운다 */
        RESELECT,
        /** 이 일에서 결제를 이미 보냈다 */
        SUBMITTED
    }


    /** 마지막 선택 방식이 아니면 비어 있다. */
    Optional<ChoiceProgress> progress(AgentExecution caller);


    /** 그 하위 작업의 구매 카드에서 사람이 오른 금액을 거절한 때다. 거절하지 않았으면 비어 있다. */
    Optional<Instant> priceDeclinedAt(Long subtaskId);


    Optional<Bound> bind(AgentExecution caller, String tab, Instant since, String document, boolean initial);


    void moving(AgentExecution caller, Bound bound);


    void moved(AgentExecution caller, Bound bound, String next);


    Optional<Grant> find(BrowserKey browserKey, Long conversationId, Long rootId, String tabId, String url);
}
