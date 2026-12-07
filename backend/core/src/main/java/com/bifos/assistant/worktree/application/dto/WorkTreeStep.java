package com.bifos.assistant.worktree.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.worktree.domain.type.WorkTreeStepKind;
import java.util.UUID;

/**
 * 작업의 단계 한 줄이다. 모든 글은 이미 카드나 답에 있던 글이다(docs/features/agent/work-tree/design.md 의 「단계 목록」).
 *
 * @param title 승인 줄은 승인 카드 제목(승인 묶음의 한 건이면 대상 이름), 넘기기 줄은 플러그인 이름, 하위 작업은 이름, 질문은 이름표. 없으면 null
 * @param text 하위 작업의 마지막 보고 한 줄이나 질문 글. 없으면 null
 * @param state 승인 줄은 승인 상태({@code ActionStatus}), 하위 작업은 줄 상태({@code SubtaskLineState}), 넘기기는 {@code OPEN} 이나 {@code CLOSED}.
 * 질문은 null
 * @param need 넘기기 단계({@code HandoffNeed} 의 소문자 이름). 넘기기 줄이 아니면 null
 * @param agent 하위 작업을 맡은 에이전트. 하위 작업이 아니면 null
 * @param actionId 승인과 넘기기 줄의 공개 번호. 하위 작업이면 그 줄의 확인하지 않은 실행하지 못한 승인. 없으면 null
 * @param refusal 실행하지 못한 승인의 까닭 코드. 없으면 null
 * @param retry 실행하지 못한 승인을 다시 시도할 수 있다. 확인하지 않았고, 정책이 막은 것이 아니고, 그 하위 작업이나 카드가 돌고 있지 않을 때다
 * @param question 하위 작업이 올린 첫 질문의 글. 없으면 null
 * @param answered 그 질문에 답했다
 */
public record WorkTreeStep(
    WorkTreeStepKind kind,
    String title,
    String text,
    String state,
    String need,
    AgentLabel agent,
    UUID actionId,
    String refusal,
    boolean retry,
    String question,
    boolean answered) {
}
