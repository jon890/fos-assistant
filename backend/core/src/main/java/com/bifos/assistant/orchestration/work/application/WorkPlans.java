package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.port.PlanEditTargets;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskPlans;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView.State;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 계획 카드의 계획을 읽고 열린 계획인지 판정한다(docs/features/agent/plan-preview/design.md 의 「계획 저장」, 「열린 계획」, 「카드 응답」).
 *
 * <p>열린 계획은 줄이 {@code PLANNED} 이고, 기한 안이고, 쓸 수 있는 대화이고, 계획을 만든 답이 그 질문의 지금 버전인 계획이다. 고치기와 시작은 열린
 * 계획만 받는다. 기한은 {@link WorkPlan#expired} 하나로 판정해 카드, 고치기, 훑기가 같은 경계를 쓴다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WorkPlans implements PlanEditTargets, SubtaskPlans {

    static final String STARTED = "이미 시작한 계획이다. 진행 중인 일은 preview, known, summary 없이 work_id 로 고친다";
    static final String EXPIRED = "24시간이 지나 접힌 계획이다. work_id 없이 새 계획으로 보인다";
    static final String FOLDED = "접힌 계획이다. work_id 없이 새 계획으로 보인다";
    static final String NOT_OPEN = "다시 만든 답의 이전 버전이거나 쓸 수 없는 대화의 계획이다. work_id 없이 새 계획으로 보인다";

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final ConversationRepository conversations;
    private final ConversationEntry entry;
    private final ChatMessageRepository messages;
    private final JsonMapper mapper;
    private final Clock clock;


    /** 계획 JSON 글이다. 새 줄에 이름, 지시와 함께 저장할 때 쓴다. 있는 줄의 계획만 바꿀 때는 {@link #replace} 를 쓴다. */
    String write(WorkPlan plan) {
        return mapper.writeValueAsString(plan);
    }


    /** 그 줄들의 계획만 바꾼다. 이름과 지시는 그대로 둔다. */
    void replace(List<DelegatedSubtask> rows, WorkPlan plan) {
        String json = write(plan);
        rows.forEach(row -> texts.replacePlan(row, json));
    }


    /** 그 줄의 계획이다. 계획 없이 만든 일이거나 읽지 못하면 비어 있다. */
    @Override
    public Optional<WorkPlan> read(DelegatedSubtask row) {
        return texts.plan(row).flatMap(json -> {
            try {
                return Optional.of(mapper.readValue(json, WorkPlan.class));
            } catch (JacksonException ex) {
                log.warn("하위 작업 계획 JSON 을 읽지 못했다 subtaskId={}", row.id());
                return Optional.empty();
            }
        });
    }


    /** 시작한 계획에서 직접 고친 단계의 설명을 사용자 잠금 안에서 이름과 지시와 함께 저장한다. */
    public void replaceStepSummaries(Long workId, Map<Integer, String> summaries) {
        if (summaries.isEmpty()) {
            return;
        }
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        read(rows.getFirst()).ifPresent(plan -> replace(
            rows.stream().filter(row -> row.plannedAt() != null).toList(), plan.withStepSummaries(summaries)));
    }


    /**
     * 그 일의 계획을 고칠 수 없는 까닭이다. 고칠 수 있으면 비어 있다. 사용자 잠금 안에서 최신 줄로 부른다(rule-68).
     *
     * @param rows 같은 일의 줄. 순번 순이다
     */
    Optional<String> closedReason(CurrentUser user, List<DelegatedSubtask> rows, Instant now) {
        DelegatedSubtask first = rows.getFirst();
        if (first.status() == SubtaskStatus.UNSTARTED) {
            // 접힌 까닭(말로 그만두기, 기한, 만든 답 멈추기)은 줄에 남지 않아 단정하지 않는다
            return Optional.of(FOLDED);
        }
        if (first.status() != SubtaskStatus.PLANNED) {
            return Optional.of(STARTED);
        }
        if (WorkPlan.expired(first.plannedAt(), now)) {
            return Optional.of(EXPIRED);
        }
        return openPlace(user, first) ? Optional.empty() : Optional.of(NOT_OPEN);
    }


    /**
     * 시작했거나 접힌 계획도 받는다. 화면은 도는 계획에도 「고칠게요」 를 두고, 누른 뒤 상태가 바뀔 수도 있다. 고칠 수 있는지는 비서가 부르는 도구가
     * {@link #closedReason} 으로 다시 보고 다음에 할 일을 알려 준다.
     */
    @Override
    @Transactional(readOnly = true)
    public void requirePlan(CurrentUser user, Long conversationId, Long workId) {
        if (workId == null) {
            return;
        }
        boolean own = subtasks.findByWorkIdOrderBySeqAsc(workId).stream()
            .anyMatch(row -> row.plannedAt() != null && Objects.equals(row.userId(), user.id())
                && Objects.equals(row.conversationId(), conversationId));
        if (!own) {
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not have the plan");
        }
    }


    /** 쓸 수 있는 대화이고 계획을 만든 답을 다른 버전이 대신하지 않았다. 답이 아직 저장되지 않았으면 지금 버전이다. */
    boolean openPlace(CurrentUser user, DelegatedSubtask first) {
        boolean writable = conversations.findByIdAndUserIdAndDeletedAtIsNull(first.conversationId(), user.id())
            .filter(conversation -> entry.writable(user, conversation))
            .isPresent();
        if (!writable || first.originExecutionId() == null) {
            return writable;
        }
        return messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(
            first.conversationId(), List.of(first.originExecutionId()), MessageRole.ASSISTANT).stream()
            .map(ChatMessage::id)
            .noneMatch(answer -> messages.findFirstByConversationIdAndReplacesMessageId(first.conversationId(), answer).isPresent());
    }


    /** 요청자의 그 대화에서 계획으로 만든 일마다 카드 칸이다. 일 번호 순이다. */
    @Transactional(readOnly = true)
    public List<WorkPlanView> views(Long userId, Long conversationId) {
        Map<Long, List<DelegatedSubtask>> works = subtasks.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(userId, conversationId).stream()
            .filter(row -> row.plannedAt() != null)
            .collect(Collectors.groupingBy(DelegatedSubtask::workId, LinkedHashMap::new, Collectors.toList()));
        Instant now = clock.instant();
        List<WorkPlanView> views = new ArrayList<>();
        works.forEach((workId, rows) -> {
            DelegatedSubtask first = rows.getFirst();
            Optional<WorkPlan> plan = read(first);
            boolean started = first.status() != SubtaskStatus.PLANNED && first.status() != SubtaskStatus.UNSTARTED;
            List<WorkPlan.Step> summaries = plan.map(WorkPlan::steps).orElse(List.of());
            List<WorkPlanView.Step> steps = new ArrayList<>();
            for (DelegatedSubtask row : rows) {
                String summary = row.seq() < summaries.size() ? summaries.get(row.seq()).summary() : null;
                steps.add(new WorkPlanView.Step(row.id(), texts.name(row), summary));
            }
            String conditions = started ? plan.map(WorkPlan::conditions).filter(text -> !text.isBlank()).orElse(null) : null;
            views.add(new WorkPlanView(workId, new WorkPlanView.Plan(started ? State.STARTED : stateOf(first, now), first.plannedAt(),
                WorkPlan.expiresAt(first.plannedAt()), plan.map(WorkPlan::questions).orElse(List.of()),
                plan.map(WorkPlan::known).orElse(List.of()), steps), conditions));
        });
        return views;
    }


    private static State stateOf(DelegatedSubtask first, Instant now) {
        if (first.status() == SubtaskStatus.UNSTARTED) {
            return State.UNSTARTED;
        }
        return WorkPlan.expired(first.plannedAt(), now) ? State.EXPIRED : State.PLANNED;
    }
}
