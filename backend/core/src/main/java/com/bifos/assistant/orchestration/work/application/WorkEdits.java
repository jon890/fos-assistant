package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.orchestration.subtask.application.SubtaskCreation;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.work.application.dto.SubtaskRedo;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkSaved;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.application.port.BlockedPurchases;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 열린 일에 하위 작업을 더하고 고치는 일을 사용자 잠금 안의 트랜잭션 하나로 저장한다. 잠금 밖에서 본 줄은 그사이 바뀔 수 있어 저장할 수 있는지를 최신 줄로
 * 다시 본다(rule-68). 요청의 모양과 주인은 {@link WorkDelegations} 가 먼저 본다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class WorkEdits {

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final SubtaskCreation creation;
    private final SubtaskTexts texts;
    private final WorkPlans workPlans;
    private final SubtaskWaits waits;
    private final BlockedPurchases blockedPurchases;


    /**
     * 열린 일에 하위 작업을 더하고, 사람이 고쳐 달라고 한 하위 작업을 새 지시로 같은 자리에서 다시 하게 한다(스펙 DECISION32). 사용자 잠금 안의 트랜잭션
     * 하나라 그 사이 일이 마무리되어 결과 답이 먼저 열리지 않는다. 다시 하는 줄과 그 뒤에 이어지는 줄은 끝났어도 처음 시작처럼 다시 줄 선다. 도는 실행을
     * 멈추고 남은 넘기기와 승인을 정리하는 일은 부르는 쪽이 잠금 밖에서 한다.
     *
     * @param editor 고친 실행의 출처. 참인 값을 더한 줄과 다시 하는 줄에 적는다
     * @return {@code stopped} 는 정리할 줄(다시 하는 줄과 함께 다시 하는 줄)과 그 가운데 도는 실행이다. 마무리했거나 그만둔 일이면
     * {@code WORK_FINISHED}, 정리할 줄에서 승인한 실행이 돌거나 보낸 결제의 결과를 확인하는 중이면 {@code APPROVED_RUNNING} 이고, 보낸 결제를 할 일로
     * 옮겼거나 구매를 더하거나 구매를 맡긴 줄이 다시 하는 줄에 들면 {@code PURCHASE_NOT_REPLACEABLE} 이다. 거절하면 아무것도 바꾸지 않는다
     */
    WorkSaved edit(Long userId, Long workId, RunOrigin editor, String createKey, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        if (!steps.isEmpty()) {
            WorkStepOrder.requireOrdered(steps);
        }
        try {
            return store.lockedWithPayments(userId, now -> {
                List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
                // 고침만 있는 요청은 새 줄이 없어 고친 줄에 남긴 키로 같은 요청을 알아본다
                if (subtasks.findByCreateKey(createKey + ":0").isPresent()
                    || rows.stream().anyMatch(row -> row.editKeys().contains(createKey + ":0"))) {
                    return new WorkSaved(workId, creation.savedIds(createKey, workId), WorkSaved.NONE, null);
                }
                if (rows.isEmpty() || rows.getFirst().workFinishedAt() != null || rows.getFirst().workStoppedAt() != null) {
                    return WorkSaved.refused(Refusal.WORK_FINISHED);
                }
                if (rows.getFirst().status() == SubtaskStatus.PLANNED) {
                    return WorkSaved.refused(Refusal.PLAN_NOT_STARTED);
                }
                Map<Long, DelegatedSubtask> byId = rows.stream().collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
                // 잠금 밖에서 본 줄은 그사이 다른 고침이 바꿨을 수 있다. 그만둔 줄과 순환을 최신 줄로 다시 본다(rule-68)
                if (referencesStopped(byId, steps, redoes) || SubtaskOrder.hasCycle(edgesAfter(rows, steps, redoes))) {
                    return WorkSaved.refused(Refusal.INVALID_STEPS);
                }
                if (rows.stream().filter(row -> row.status() != SubtaskStatus.STOPPED).count() + steps.size() > WorkDelegations.MAX_STEPS) {
                    return WorkSaved.refused(Refusal.TOO_MANY_STEPS);
                }
                Set<Long> touched = new LinkedHashSet<>();
                redoes.forEach(redo -> touched.add(redo.subtaskId()));
                redoes.forEach(redo -> touched.addAll(SubtaskOrder.withDependents(rows, redo.subtaskId())));
                touched.removeIf(id -> !byId.containsKey(id) || byId.get(id).status() == SubtaskStatus.STOPPED);
                SentPayment sent = store.sentPaymentLocked(touched.stream().map(byId::get).toList());
                if (sent == SentPayment.DEFERRED) {
                    // 기다려도 끝나지 않는다. 구매를 바꾸지 못한다는 답을 받으면 비서가 멈추기를 불러 할 일을 안내할 말을 받는다
                    throw new PurchaseKept();
                }
                if (!touched.isEmpty() && (sent == SentPayment.CHECKING || waits.lockForStop(userId, touched))) {
                    return WorkSaved.refused(Refusal.APPROVED_RUNNING);
                }
                if (steps.stream().anyMatch(step -> step.purchaseScope() != null) || redoes.stream().anyMatch(redo -> redo.purchaseScope() != null)
                    || touched.stream().anyMatch(id -> byId.get(id).purchaseScope() != null)) {
                    // 위의 lockForStop 이 기다리던 승인을 이미 거절했다. 트랜잭션을 되돌려 그 승인도 그대로 둔다
                    throw new PurchaseKept();
                }
                List<Long> running = touched.stream()
                    .map(byId::get)
                    .filter(row -> row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null)
                    .map(DelegatedSubtask::currentExecutionId)
                    .toList();
                DelegatedSubtask first = rows.getFirst();
                List<Long> added = steps.isEmpty() ? List.of()
                    : creation.insertRows(workId, rows.getLast().seq() + 1, userId, first.conversationId(), first.originExecutionId(),
                        first.questionMessageId(), createKey, steps, texts.title(first), now, null).stream().map(DelegatedSubtask::id).toList();
                touched.forEach(id -> subtasks.requeueAsNew(id, now));
                blockedPurchases.restarted(touched);
                Set<Long> edited = new LinkedHashSet<>(added);
                edited.addAll(touched);
                if (editor.fromUnattendedWork()) {
                    subtasks.markUnattendedEdit(edited);
                }
                if (editor.viewOnly()) {
                    subtasks.markViewOnlyEdit(edited);
                }
                for (SubtaskRedo redo : redoes) {
                    if (!Objects.equals(byId.get(redo.subtaskId()).agentId(), redo.agentId())) {
                        subtasks.changeAgent(redo.subtaskId(), redo.agentId(), RunSession.newSessionId());
                    }
                }
                Map<Integer, String> summaries = new HashMap<>();
                for (int index = 0; index < redoes.size(); index++) {
                    SubtaskRedo redo = redoes.get(index);
                    DelegatedSubtask row = subtasks.findById(redo.subtaskId()).orElseThrow();
                    List<Long> dependsOn = new ArrayList<>(redo.afterExisting());
                    redo.afterNew().forEach(at -> dependsOn.add(added.get(at)));
                    // 고친 줄의 순번은 이 요청이 더한 새 줄 뒤에 잇는다. 같은 요청이 다시 오면 처음과 같은 번호 목록을 돌려준다
                    row.rewrite(redo.name(), redo.task(), texts.title(row), texts.plan(row).orElse(null), dependsOn, createKey + ":" + (added.size() + index));
                    row.onTier(redo.modelTier());
                    texts.seal(row);
                    if (row.plannedAt() != null) {
                        summaries.put(row.seq(), redo.summary());
                    }
                }
                workPlans.replaceStepSummaries(workId, summaries);
                subtasks.flush();
                store.settleWorkLocked(workId, now);
                List<Long> saved = new ArrayList<>(added);
                redoes.forEach(redo -> saved.add(redo.subtaskId()));
                return new WorkSaved(workId, saved, new StoppedSubtasks(List.copyOf(touched), running, false), null);
            });
        } catch (PurchaseKept ex) {
            return WorkSaved.refused(Refusal.PURCHASE_NOT_REPLACEABLE);
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 하위 작업이 먼저 더해졌다 userId={}", userId);
            return subtasks.findByCreateKey(createKey + ":0")
                .map(row -> new WorkSaved(row.workId(), creation.savedIds(createKey, row.workId()), WorkSaved.NONE, null))
                .orElseThrow(() -> ex);
        }
    }


    /** 구매가 걸려 고침을 거절한다. 트랜잭션을 되돌리는 데만 쓴다. */
    private static final class PurchaseKept extends RuntimeException {

        PurchaseKept() {
            super("purchase subtasks are not edited in place", null, false, false);
        }
    }


    /** 이 요청이 고치거나 앞 작업으로 가리킨 기존 줄 가운데 없어졌거나 그만둔 줄이 있는가. */
    private static boolean referencesStopped(Map<Long, DelegatedSubtask> byId, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        List<Long> ids = new ArrayList<>();
        steps.forEach(step -> ids.addAll(step.afterExisting()));
        redoes.forEach(redo -> {
            ids.add(redo.subtaskId());
            ids.addAll(redo.afterExisting());
        });
        return ids.stream().anyMatch(id -> !byId.containsKey(id) || byId.get(id).status() == SubtaskStatus.STOPPED);
    }


    /** 이 요청을 저장한 뒤의 앞뒤 관계다. 그만둔 줄은 빼고, 고친 줄은 새 관계로, 새 줄은 {@code new:<순번>} 으로 둔다. */
    private static Map<String, List<String>> edgesAfter(List<DelegatedSubtask> rows, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        Map<String, List<String>> edges = new HashMap<>();
        Set<Long> redone = new HashSet<>();
        redoes.forEach(redo -> redone.add(redo.subtaskId()));
        rows.stream()
            .filter(row -> row.status() != SubtaskStatus.STOPPED && !redone.contains(row.id()))
            .forEach(row -> edges.put("#" + row.id(), row.dependsOn().stream().map(id -> "#" + id).toList()));
        for (int index = 0; index < steps.size(); index++) {
            edges.put("new:" + index, targets(steps.get(index).after(), steps.get(index).afterExisting()));
        }
        redoes.forEach(redo -> edges.put("#" + redo.subtaskId(), targets(redo.afterNew(), redo.afterExisting())));
        return edges;
    }


    private static List<String> targets(List<Integer> afterNew, List<Long> afterExisting) {
        List<String> to = new ArrayList<>();
        afterNew.forEach(index -> to.add("new:" + index));
        afterExisting.forEach(id -> to.add("#" + id));
        return to;
    }
}
