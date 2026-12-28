package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.Uncleaned;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 배포 뒤 확인이 평가 전용 사용자에게 만든 것을 지운다(docs/features/admin/agent-quality/design.md 의 「기능별 문항과 판정」).
 *
 * <p>통과한 기능의 대화와 만든 것은 바로, 실패한 기능의 것은 보관 기간 뒤 {@link EvalCleaner} 의 하루 정리가 지운다. 실행 기록 줄은 지우지 않는다(rule-47).
 * 지우다 실패해도 확인 결과는 바꾸지 않고 경고 로그만 남긴다. 하루 정리가 다시 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeployCheckCleaner {

    /** 확인이 기본 대화방에 발화를 맡긴 예약 작업이다. 값은 작업의 공개 번호다. 비울 때 이 발화가 만든 것만 고른다. */
    static final String FIRED_TASK = "deploy-check-task";

    private final ChatService chat;
    private final ArtifactVaultService vault;
    private final ArtifactVaultFinder vaultFinder;
    private final MemoryService memories;
    private final MemoryCaptureService captures;
    private final MemoryForgetting forgetting;
    private final EvaluationUserService evaluationUsers;
    private final TaskService tasks;
    private final EvaluationSessions sessions;
    private final ExecutionToolOutcomes executions;


    /**
     * 그 평가 대화와, 그 대화에서 파일 공간에 넣은 보관본을 지운다. 첨부와 결과물은 대화 정리가 함께 지운다.
     *
     * @return 지웠거나 이미 없으면 참. 실패하면 경고 로그만 남기고 거짓이다
     */
    public boolean dropConversation(CurrentUser evaluation, Long conversationId) {
        try {
            for (Long id : vaultFinder.putIdsOf(evaluation.id(), conversationId)) {
                vault.delete(evaluation.id(), id);
            }
            chat.delete(evaluation, conversationId);
            return true;
        } catch (ApiException ex) {
            // 앞서 지운 대화를 다시 비울 때 온다. 거짓으로 두면 그 평가는 비우기 끝남에 닿지 못한다
            if (ex.code() == ErrorCode.CONVERSATION_NOT_FOUND) {
                return true;
            }
            log.warn("배포 뒤 확인의 평가 대화를 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        } catch (RuntimeException ex) {
            log.warn("배포 뒤 확인의 평가 대화를 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /**
     * 그 대화에서 기억 도구로 남긴 것을 되돌린다. 준비 때 넣은 기억을 문항이 고쳤어도 되돌아온다.
     *
     * <ul>
     * <li>고치기만 한 기억은 그 대화가 고친 기록을 한 번에 되돌려 가장 먼저 고치기 전의 판으로 돌린다. 하나씩 되돌리면 판이 맞지 않아 막힌다.
     * <li>남긴 제안은 지운다.
     * <li>새로 만든 기억은 지운다. 다른 대화의 제안을 받아들여 만든 것이면 지우지 않고 제안으로 돌린다. 같은 대화가 그 뒤에 고쳤으면 판이 맞지 않아 지운다.
     * </ul>
     *
     * <p>시각이 아니라 대화로 찾는다. 함께 도는 다른 확인이나 평가가 만든 기억을 지우지 않는다.
     *
     * <p>아직 비우지 않은 배포 뒤 확인의 발화가 그 대화에 남긴 것은 두고, 그 확인이 스스로 되돌린다.
     *
     * @return 모두 되돌렸으면 참. 하나라도 실패하면 경고 로그를 남기고 거짓이다
     */
    boolean forgetCaptured(CurrentUser evaluation, Long conversationId) {
        Set<Long> fired;
        try {
            fired = firedExecutions(evaluation, sessions.find(conversationId).stream()
                .flatMap(session -> session.uncleaned().stream())
                .flatMap(line -> firedTasks(line).stream())
                .toList());
        } catch (RuntimeException ex) {
            log.warn("평가 대화를 함께 쓰는 확인을 읽지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
        return forgetCaptured(evaluation, conversationId, execution -> !fired.contains(execution));
    }


    /** @param made 되돌릴 기록을 남긴 실행인가 */
    private boolean forgetCaptured(CurrentUser evaluation, Long conversationId, Predicate<Long> made) {
        List<CapturedMemory> captured;
        try {
            captured = captures.capturesOf(evaluation, conversationId, true);
        } catch (RuntimeException ex) {
            log.warn("평가 대화의 기억 기록을 읽지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
        Map<Long, List<CapturedMemory>> byMemory = new LinkedHashMap<>();
        for (CapturedMemory row : captured.stream().filter(row -> made.test(row.capture().executionId())).toList()) {
            byMemory.computeIfAbsent(row.capture().memoryId(), id -> new ArrayList<>()).add(row);
        }
        boolean all = true;
        for (Map.Entry<Long, List<CapturedMemory>> entry : byMemory.entrySet()) {
            try {
                forget(evaluation, entry.getKey(), entry.getValue());
            } catch (RuntimeException ex) {
                all = false;
                log.warn("평가 대화가 남긴 기억을 되돌리지 못했다 memoryId={}", entry.getKey(), ex);
            }
        }
        return all;
    }


    private void forget(CurrentUser evaluation, Long memoryId, List<CapturedMemory> all) {
        List<CapturedMemory> rows = all.stream().filter(row -> !MemoryCaptureKind.forgetting(row.capture().kind())).toList();
        if (rows.size() < all.size()) {
            // 평가 대화가 지운 기억은 지우기를 바로 확정한다. 통째로 지운 줄은 여기서 없어지고, 일부 지운 줄은 남은 기록대로 되돌린다
            forgetting.settle(memoryId);
            if (rows.isEmpty() || all.stream().anyMatch(row -> row.memory() == null || row.memory().status() == MemoryStatus.FORGOTTEN)) {
                return;
            }
        }
        List<Long> updates = rows.stream()
            .filter(row -> MemoryCaptureKind.revised(row.capture().kind()))
            .map(row -> row.capture().id())
            .toList();
        Optional<CapturedMemory> made = rows.stream()
            .filter(row -> !MemoryCaptureKind.revised(row.capture().kind()))
            .findFirst();
        if (made.isEmpty()) {
            captures.undoUpdates(evaluation, memoryId, updates);
            return;
        }
        MemoryCapture first = made.get().capture();
        boolean acceptedProposal = first.kind() == MemoryCaptureKind.CREATED && first.previousStatus() == MemoryStatus.PROPOSED;
        if (acceptedProposal && updates.isEmpty()) {
            captures.undo(evaluation, first.id());
            return;
        }
        memories.delete(evaluation, memoryId);
    }


    /**
     * 앞 서버의 확인과 평가, 시나리오가 평가 사용자에게 남긴 예약 작업을 모두 보관 처리한다. 두면 모델 고정 없이 발화하고, 되풀이하는 작업은 평가 DB 에 닿을 때까지 계속
     * 돈다. 그래서 평가 DB 를 기다리지 않고 서버가 뜰 때 바로 한다. 그때는 도는 실행이 없어 모두 남은 것이다. 아침 브리핑은 이 목록에 없다.
     */
    public void archiveLeftTasks() {
        for (CurrentUser evaluation : evaluationUsers.all()) {
            try {
                tasks.list(evaluation).forEach(detail -> archiveLeft(evaluation, detail.task().publicId()));
            } catch (RuntimeException ex) {
                log.warn("앞 서버의 평가가 남긴 예약 작업을 읽지 못했다 userId={}", evaluation.id(), ex);
            }
        }
    }


    private void archiveLeft(CurrentUser evaluation, UUID taskId) {
        try {
            tasks.archive(evaluation, taskId);
        } catch (RuntimeException ex) {
            log.warn("앞 서버의 평가가 남긴 예약 작업을 보관 처리하지 못했다 taskId={}", taskId, ex);
        }
    }


    /**
     * 확인이 기본 대화방에 맡긴 예약 작업({@code tasks})을 보관 처리하고 그 발화가 남긴 기억을 되돌린다. 기본 대화방은 시나리오와 함께 쓰므로 다른 실행이 만든 것은
     * 건드리지 않는다. 발화의 지시문이 고정돼 있어({@link DeployCheckItems#TASK_INSTRUCTION}) 기억 말고 비울 것은 만들지 않는다.
     */
    boolean cleanFired(CurrentUser evaluation, Long roomId, List<UUID> tasks) {
        boolean all = true;
        for (UUID taskId : tasks) {
            all &= archiveFired(evaluation, taskId);
        }
        Set<Long> fired = firedExecutions(evaluation, tasks);
        return forgetCaptured(evaluation, roomId, fired::contains) && all;
    }


    private boolean archiveFired(CurrentUser evaluation, UUID taskId) {
        try {
            tasks.archive(evaluation, taskId);
            return true;
        } catch (ApiException ex) {
            // 발화를 기다린 뒤나 기동 처리가 이미 보관 처리했다
            if (ex.code() == ErrorCode.TASK_NOT_FOUND) {
                return true;
            }
            log.warn("배포 뒤 확인의 예약 작업을 보관 처리하지 못했다 taskId={}", taskId, ex);
            return false;
        } catch (RuntimeException ex) {
            log.warn("배포 뒤 확인의 예약 작업을 보관 처리하지 못했다 taskId={}", taskId, ex);
            return false;
        }
    }


    /** 그 예약 작업들의 발화가 만든 실행(루트와 자손)의 번호다. */
    private Set<Long> firedExecutions(CurrentUser evaluation, List<UUID> taskIds) {
        return taskIds.stream()
            .flatMap(taskId -> tasks.executionIds(evaluation, taskId).stream())
            .flatMap(root -> executions.treeIds(root).stream())
            .collect(Collectors.toSet());
    }


    /** 배포 뒤 확인이 기본 대화방에 맡긴 예약 작업의 번호다. */
    static List<UUID> firedTasks(Uncleaned line) {
        return line.made().stream().filter(thing -> FIRED_TASK.equals(thing.kind())).map(thing -> UUID.fromString(thing.id())).toList();
    }
}
