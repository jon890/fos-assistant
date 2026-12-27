package com.bifos.assistant.chat.conversation.application.dto;

import com.bifos.assistant.usage.execution.domain.type.QuotaScope;

/**
 * 사람이 시킨 일을 받을 때 한 번 정한 AI 계정이다. 줄을 서는 동안 대화의 선택이 바뀌어도 그 일은 이 계정으로 끝난다(docs/features/admin/usage-daily-quota/design.md 의 "이어 하기" 표).
 *
 * @param category 자기 구독의 범주 id. 공용이면 null 이다
 */
public record AcceptedAccount(String category) {

    /** 저장한 한도 구분과 범주에서 읽는다. 품질 평가의 일과 정해 두지 않은 일은 null 이다. */
    public static AcceptedAccount of(QuotaScope scope, String category) {
        return scope == null || scope.isEvaluation() ? null : new AcceptedAccount(scope.isPersonal() ? category : null);
    }
}
