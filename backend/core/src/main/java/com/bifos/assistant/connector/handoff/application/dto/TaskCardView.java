package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 대화의 맡긴 일 카드 하나다. 저장하지 않고 실행 줄과 판정 줄에서 만든다(docs/features/chat/mobile-default-chat/design.md 의 「맡긴 일 카드의
 * 상태 모델」).
 *
 * @param taskId 카드의 기준 실행 번호. 맡긴 자식 실행이거나, 비서가 플러그인을 바로 불러 멈춘 turn 의 루트 실행이다
 * @param answerExecutionId 카드를 그 아래에 그릴 답의 실행 번호. 이어 가도 바뀌지 않는다
 * @param agent 맡은 에이전트의 이름표. 루트 실행이 기준이면 그 대화의 에이전트다
 * @param handoffIds 카드 안에 보일 열린 넘기기의 공개 번호
 * @param approvalIds 카드 안에 보일 승인 줄의 공개 번호. 기다리거나 도는 줄이고, 그만둔 카드면 거절된 줄도 든다
 * @param resultMessageId 끝난 카드의 「결과 보기」 가 갈 메시지. 결과 도착 알림 줄로 왔을 때만 찬다
 * @param resultExecutionId 끝난 카드의 「결과 보기」 가 갈 답의 실행 번호. {@code resultMessageId} 가 없을 때 찬다
 * @param progress 진행 중이거나 확인 필요인 카드의 한 줄. 끝난 카드이거나 안내도 도구도 없으면 null
 * @param workId 일 카드의 일 번호. 일 카드는 {@code taskId} 가 비고 이 번호를 쓴다. 맡긴 일 카드는 null
 * @param anchorMessageId {@code answerExecutionId} 가 없는 일 카드(사람이 {@code /} 스킬로 맡긴 일)를 그 아래에 그릴 질문 메시지. 그 밖은 null
 * @param summarizing 일의 하위 작업이 모두 끝나 결과 답을 기다리거나 쓰는 중이다. 화면은 "결과를 정리하고 있어요" 를 보인다
 * @param resultDelivery 일 카드의 결과 답 묶음. 다시 전달 단추가 쓴다. 아직 없거나 맡긴 일 카드면 null
 * @param subtasks 일 카드의 하위 작업 줄. 맡긴 일 카드는 비어 있다
 * @param delegationIds 이 카드가 보는 맡긴 실행 번호. 바로 맡긴 실행과, 넘기기를 닫고 이어 간 turn 이 다시 맡긴 실행이다. 화면이 그 실행의 도구
 * 사건({@code delegation_activity})으로 맡은 에이전트 캐릭터의 모습을 고른다(docs/features/chat/agent-avatar/design.md 의 DECISION11). 일 카드는 비어 있다
 * @param title 맡긴 일 카드의 작업 이름. 맡길 때 모델이 준 이름(예: 「두유 주문」)이다. 없으면 null 이고 화면은 맡은 에이전트 이름을 보인다
 * (docs/features/connectors/purchase-flow/design.md 의 「PR5 진행 표시」). 일 카드는 null 이다
 * @param asks 일 카드의 질문. 줄마다의 것을 모은 것이다. 맡긴 일 카드는 비어 있다
 * @param workTitle 큰 작업 카드의 일 이름. {@code agent_delegate_steps} 의 {@code title} 이고 하위 작업이 둘 이상인 일 카드만 찬다
 * (docs/features/agent/multi-task-card/design.md 의 「카드 응답에 더하는 칸」). 맡긴 일 카드는 null 이다
 * @param partial 끝난 일 카드에서, 끝남인 줄의 보고에 반영하지 않은 칸이 남았다. 화면은 일부 끝남으로 보인다
 * @param plan 시작하지 않은 계획 카드(상태 {@code PLAN})의 계획. 그 밖은 null 이다(docs/features/agent/plan-preview/design.md 의 「카드 응답」)
 * @param conditions 계획으로 시작한 일 카드의 「조건:」 줄. 계획 없이 만든 일이나 조건이 없는 일은 null 이다
 * @param movedAt 화면이 카드를 맨 아래로 옮길 기준 시각. 그 일에 딸린 사람 차례(넘기기, 승인, 질문, 상품 고르기와 구매 승인 카드)가 생긴 가장 늦은 시각이다. 사람
 * 차례가 없었던 카드와 계획 카드는 null 이다(docs/features/agent/work-in-view/design.md 의 "인터페이스와 데이터")
 * @param movedAfterMessageId {@code movedAt} 에 대화의 마지막이던 메시지 번호. 화면이 카드를 이 메시지 아래로 옮긴다. {@code movedAt} 이 없으면 null 이다
 * @param orderExecutionId {@code anchorMessageId} 가 있는 일 카드를 맡긴 시각까지 그 대화에서 시작한 마지막 실행 번호. 화면이 다른 답의 카드와 순서를 견준다. 그런 실행이
 * 없거나 다른 카드면 null 이다
 */
public record TaskCardView(
    Long taskId,
    Long answerExecutionId,
    TaskCardState state,
    AgentLabel agent,
    Instant startedAt,
    List<UUID> handoffIds,
    List<UUID> approvalIds,
    Long resultMessageId,
    Long resultExecutionId,
    TaskCardProgress progress,
    Long workId,
    Long anchorMessageId,
    boolean summarizing,
    DeliveryRef resultDelivery,
    List<SubtaskLineView> subtasks,
    List<Long> delegationIds,
    String title,
    List<WorkAskView> asks,
    String workTitle,
    boolean partial,
    WorkPlanView.Plan plan,
    String conditions,
    Instant movedAt,
    Long movedAfterMessageId,
    Long orderExecutionId) {

    public TaskCardView {
        subtasks = subtasks == null ? List.of() : List.copyOf(subtasks);
        delegationIds = delegationIds == null ? List.of() : List.copyOf(delegationIds);
        asks = asks == null ? List.of() : List.copyOf(asks);
    }


    /** 맡긴 일 카드다. 일 카드의 칸은 비어 있다. */
    public TaskCardView(
        Long taskId,
        Long answerExecutionId,
        TaskCardState state,
        AgentLabel agent,
        Instant startedAt,
        List<UUID> handoffIds,
        List<UUID> approvalIds,
        Long resultMessageId,
        Long resultExecutionId,
        TaskCardProgress progress) {
        this(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId, resultExecutionId, progress,
            null, null, false, null, List.of(), List.of(), null, List.of(), null, false, null, null, null, null, null);
    }


    /** 결과 답의 실행 번호만 바꾼 카드다. */
    public TaskCardView withResultExecutionId(Long executionId) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            executionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, title, asks, workTitle, partial, plan,
            conditions, movedAt, movedAfterMessageId, orderExecutionId);
    }


    /** 맨 아래로 옮길 기준 시각만 바꾼 카드다. */
    public TaskCardView withMovedAt(Instant at) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, title, asks, workTitle, partial, plan,
            conditions, at, movedAfterMessageId, orderExecutionId);
    }


    /** 옮겨 그릴 메시지 번호만 바꾼 카드다. */
    public TaskCardView withMovedAfter(Long messageId) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, title, asks, workTitle, partial, plan,
            conditions, movedAt, messageId, orderExecutionId);
    }


    /** 순서를 견줄 실행 번호만 바꾼 카드다. */
    public TaskCardView withOrder(Long executionId) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, title, asks, workTitle, partial, plan,
            conditions, movedAt, movedAfterMessageId, executionId);
    }


    /** 한 줄만 바꾼 카드다. */
    public TaskCardView withProgress(TaskCardProgress line) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, line, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, title, asks, workTitle, partial, plan, conditions, movedAt, movedAfterMessageId, orderExecutionId);
    }


    /** 작업 이름만 바꾼 카드다. */
    public TaskCardView withTitle(String name) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, delegationIds, name, asks, workTitle, partial, plan, conditions, movedAt, movedAfterMessageId, orderExecutionId);
    }


    /** 보는 맡긴 실행 번호만 바꾼 카드다. */
    public TaskCardView withDelegations(List<Long> ids) {
        return new TaskCardView(taskId, answerExecutionId, state, agent, startedAt, handoffIds, approvalIds, resultMessageId,
            resultExecutionId, progress, workId, anchorMessageId, summarizing, resultDelivery, subtasks, ids, title, asks, workTitle, partial, plan, conditions, movedAt, movedAfterMessageId, orderExecutionId);
    }
}
