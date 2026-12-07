package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.UUID;

/**
 * 에이전트가 사람 화면에서 멈춘 승인한 작업을 같은 승인으로 이어 가는 길이다(docs/features/browser/browser-cowork/spec.md 의 REQ8, REQ9).
 * 구현은 커넥터가 갖고 mcp 는 커넥터를 import 하지 않는다.
 */
public interface ApprovalResumes {

    /**
     * 그 대화의 살아 있는 사람 기다림 승인을 같은 승인으로 한 번 더 실행하고, 모델에게 줄 글을 돌려준다. 다른 대화의 승인은 고르지 않는다.
     *
     * @param conversationId 호출한 실행의 대화. 대화 밖 실행이면 null
     * @param subtaskId 호출한 실행의 하위 작업. 있으면 그 하위 작업 실행의 승인만, 없으면 하위 작업 밖의 승인만 고른다
     * @param stuck 비서가 주문서에 닿지 못한 단계. 있으면 플러그인을 부르지 않고 사람에게 넘긴다. 없으면 null
     * @param end 그 승인을 이어 가지 않고 끝낸다
     */
    String resume(CurrentUser user, Long conversationId, Long subtaskId, String stuck, boolean end);


    /** 하위 작업 밖의 실행이 이어 간다. */
    default String resume(CurrentUser user, Long conversationId, String stuck, boolean end) {
        return resume(user, conversationId, null, stuck, end);
    }


    /** 호출한 실행의 대화와 하위 작업에서 고른다. {@code offer} 를 모르는 구현은 그 인자를 쓰지 않는다. */
    default String resume(CurrentUser user, AgentExecution origin, String stuck, boolean end, UUID offer) {
        return resume(user, origin.conversationId(), origin.subtaskId(), stuck, end);
    }


    /** 결제 승인 카드의 기본 선택만 제안한다. */
    default String suggestPurchase(CurrentUser user, AgentExecution origin, UUID offer, String pointsMode, UUID card) {
        return "이 카드의 기본 결제 조건을 바꿀 수 없어요.";
    }


    /** 선택 인자 없이 이어 간다. */
    default String resume(CurrentUser user, Long conversationId) {
        return resume(user, conversationId, null, null, false);
    }
}
