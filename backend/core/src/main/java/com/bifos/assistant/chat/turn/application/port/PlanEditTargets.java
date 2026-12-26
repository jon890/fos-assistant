package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;

/**
 * 사용자가 「고칠게요」 를 누른 계획이 그 대화의 것인지 본다(docs/features/agent/plan-preview/design.md 의 「계획 고치기」).
 *
 * <p>{@code chat} 은 계획을 저장하는 곳을 모른다. {@code orchestration.work} 이 구현한다.
 */
public interface PlanEditTargets {

    /**
     * @param workId 계획의 일 번호. null 이면 보지 않는다
     * @throws ApiException 없는 번호, 다른 대화나 남의 계획, 계획 없이 맡긴 일이면 모두 {@code CONVERSATION_NOT_FOUND}
     */
    void requirePlan(CurrentUser user, Long conversationId, Long workId);
}
