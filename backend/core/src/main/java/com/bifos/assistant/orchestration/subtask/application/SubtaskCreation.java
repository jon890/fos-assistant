package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 일의 하위 작업 줄을 새로 저장하고, 같은 요청이 다시 와도 한 번만 저장한다. 저장한 뒤의 상태는 {@link SubtaskAttempts} 와 {@link Subtasks} 가 옮긴다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubtaskCreation {

    private final DelegatedSubtaskRepository subtasks;
    private final PurchaseRequests purchases;
    private final SubtaskTexts texts;
    private final AgentExecutionRepository executions;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 일 하나를 저장한다. 차례 정하기는 {@link SubtaskScheduler#create} 가 한다.
     *
     * @param accepted 사람이 시킨 일을 받을 때 정한 계정. 비서가 답 안에서 맡긴 일은 null 이다
     */
    public Long save(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, String workTitle, AcceptedAccount accepted) {
        WorkStepOrder.requireOrdered(steps);
        try {
            return transactions.execute(status -> insert(
                userId, conversationId, originExecutionId, questionMessageId, createKey, steps, workTitle, now(), accepted));
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 일이 먼저 저장됐다 userId={}", userId);
            return subtasks.findByCreateKey(keyOf(createKey, 0)).map(DelegatedSubtask::workId).orElseThrow(() -> ex);
        }
    }


    /** 그 요청이 저장하거나 고친 하위 작업 번호다. 새 줄은 만든 키, 고친 줄은 고친 키의 순번 순이다. */
    public List<Long> savedIds(String createKey, Long workId) {
        Map<Integer, Long> byPosition = new TreeMap<>();
        String prefix = createKey + ":";
        for (DelegatedSubtask row : subtasks.findByWorkIdOrderBySeqAsc(workId)) {
            List<String> keys = new ArrayList<>(row.editKeys());
            keys.add(row.createKey());
            for (String key : keys) {
                if (key != null && key.startsWith(prefix) && key.substring(prefix.length()).chars().allMatch(Character::isDigit)) {
                    byPosition.put(Integer.parseInt(key.substring(prefix.length())), row.id());
                }
            }
        }
        return List.copyOf(byPosition.values());
    }


    private Long insert(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, String workTitle, Instant now, AcceptedAccount accepted) {
        var existing = subtasks.findByCreateKey(keyOf(createKey, 0));
        if (existing.isPresent()) {
            return existing.get().workId();
        }
        return insertRows(null, 0, userId, conversationId, originExecutionId, questionMessageId, createKey, steps, workTitle, now, null, accepted)
            .getFirst().id();
    }


    /** 줄을 저장한다. {@code workId} 가 비면 첫 줄 번호가 일 번호다. 순번은 {@code firstSeq} 부터다. {@code planJson} 이 있으면 계획 줄(PLANNED)로 둔다. */
    public List<DelegatedSubtask> insertRows(
        Long workId, int firstSeq, Long userId, Long conversationId, Long originExecutionId, Long questionMessageId,
        String createKey, List<NewSubtask> steps, String workTitle, Instant now, String planJson) {
        return insertRows(workId, firstSeq, userId, conversationId, originExecutionId, questionMessageId, createKey, steps, workTitle, now, planJson, null);
    }


    /** 더하는 줄은 그 일의 첫 줄에 적힌 계정을 그대로 적는다. 결과를 전하는 답이 어느 줄을 봐도 같은 계정이다. */
    private List<DelegatedSubtask> insertRows(
        Long workId, int firstSeq, Long userId, Long conversationId, Long originExecutionId, Long questionMessageId,
        String createKey, List<NewSubtask> steps, String workTitle, Instant now, String planJson, AcceptedAccount accepted) {
        Long purchaseQuestion = workId == null && steps.stream().anyMatch(step -> step.purchaseScope() != null)
            ? purchases.register(userId, conversationId, originExecutionId).orElse(null) : null;
        QuotaScope scope = accepted == null ? null : ResolvedModelTier.scopeOf(accepted.category());
        String category = accepted == null ? null : accepted.category();
        if (workId != null) {
            DelegatedSubtask first = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
            scope = first.quotaScope();
            category = first.modelCategory();
        } else if (originExecutionId != null
            && executions.findById(originExecutionId).map(AgentExecution::quotaScope).orElse(null) == QuotaScope.EVALUATION) {
            scope = QuotaScope.EVALUATION;
            category = null;
        }
        List<DelegatedSubtask> saved = new ArrayList<>();
        for (int index = 0; index < steps.size(); index++) {
            NewSubtask step = steps.get(index);
            List<Long> dependsOn = new ArrayList<>(step.afterExisting());
            step.after().forEach(after -> dependsOn.add(saved.get(after).id()));
            Long rowWorkId = workId != null ? workId : saved.isEmpty() ? null : saved.getFirst().id();
            DelegatedSubtask fresh = DelegatedSubtask.waiting(
                rowWorkId, firstSeq + index, keyOf(createKey, index), userId, conversationId, originExecutionId, questionMessageId,
                step.agentId(), step.name(), step.task(), dependsOn, RunSession.newSessionId(), workTitle, now)
                .onAccount(scope, category).onTier(step.modelTier()).withGuidance(step.guidance());
            if (purchaseQuestion != null && step.purchaseScope() != null) {
                fresh.registerPurchase(purchaseQuestion, step.purchaseScope());
                purchaseQuestion = null;
            }
            DelegatedSubtask row = subtasks.saveAndFlush(planJson == null ? fresh : fresh.planned(planJson, now));
            if (rowWorkId == null) {
                row.joinWork(row.id());
            }
            texts.seal(row);
            saved.add(row);
        }
        subtasks.flush();
        return saved;
    }


    private static String keyOf(String createKey, int seq) {
        return createKey + ":" + seq;
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
