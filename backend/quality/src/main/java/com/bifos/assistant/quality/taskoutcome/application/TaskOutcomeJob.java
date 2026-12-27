package com.bifos.assistant.quality.taskoutcome.application;

import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.connector.offer.application.dto.PluginCall;
import com.bifos.assistant.connector.offer.application.dto.PurchaseTask;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookExecutionRead;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskCandidate;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskOutcomeScope;
import com.bifos.assistant.quality.taskoutcome.config.TaskOutcomeProperties;
import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.quality.taskoutcome.domain.TaskSignals;
import com.bifos.assistant.quality.taskoutcome.domain.type.TaskOutcomeKind;
import com.bifos.assistant.quality.taskoutcome.infra.repository.TaskOutcomeRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 끝난 지 하루가 지난 구매 일을 한 번씩 판정해 그 일의 첫 turn 루트 실행 줄에 적는다(docs/features/memory/task-knowledge/design.md 의
 * 「구매 일 판정(PR1)」). 판정 칸이 비어 있을 때만 쓰므로 두 번 돌아도 한 번만 쓰인다.
 *
 * <p>일의 turn 은 첫 turn 부터 일의 끝 사이에서 첫 turn 이거나, 트리가 그 플러그인 도구를 불렀거나, 사람의 질문 없이 열린 turn 이다.
 * 질문이 있는데 그 플러그인을 부르지 않은 turn 은 다른 주제로 보고 토큰에서 뺀다.
 *
 * <p>일정이 같은 객체의 메서드를 부르므로 {@code @Transactional} 대신 쓰는 쿼리의 트랜잭션을 여기서 연다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskOutcomeJob {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> TRACKING = Set.of("fbclid", "gclid");

    private final TaskOutcomeTasks tasks;
    private final ServicePlaybooks playbooks;
    private final PlaybookExecutionReads playbookReads;
    private final ExecutionContextSourceRepository contextSources;
    private final PurchaseTaskFacts facts;
    private final TaskOutcomeRepository executions;
    private final TaskOutcomeProperties properties;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /** 매시간 돈다. 시각은 Control Plane 의 시간대를 따르고, 검사에서는 {@code -} 로 끈다. */
    @Scheduled(cron = "${assistant.quality.task-outcome.cron}")
    public void runScheduled() {
        judgeSettled(clock.instant());
    }


    /**
     * {@code now} 에서 끝난 지 {@code settle} 이 지난 일을 판정해 적는다. 일 하나가 실패해도 다음 일로 간다.
     *
     * @return 이번에 적은 일 수
     */
    public int judgeSettled(Instant now) {
        TaskOutcomeScope scope = tasks.scope(now, true);
        int written = 0;
        for (TaskCandidate candidate : scope.open()) {
            try {
                if (judge(candidate, scope, now)) {
                    written++;
                }
            } catch (RuntimeException ex) {
                log.warn("구매 일을 판정하지 못했다 root={} kind={}", candidate.rootId(), ex.getClass().getSimpleName());
            }
        }
        if (written > 0) {
            log.info("구매 일 판정 written={} open={}", written, scope.open().size());
        }
        return written;
    }


    private boolean judge(TaskCandidate candidate, TaskOutcomeScope scope, Instant now) {
        PurchaseTask started = candidate.task();
        List<PurchaseTask> all = scope.tasks();
        if (started.conversationId() == null) {
            return false;
        }
        List<AgentExecution> turns = executions.findTurns(started.conversationId());
        List<PluginCall> calls = facts.callsIn(started.conversationId(), started.connectorId());
        Map<Long, Long> callRoots = tasks.rootsOf(calls.stream().map(PluginCall::originExecutionId).toList());
        Set<Long> pluginTurns = new HashSet<>(callRoots.values());
        List<PurchaseTask> later = all.stream()
            .filter(other -> Objects.equals(other.conversationId(), started.conversationId()) && other.startedAt().isAfter(started.startedAt())
                && !candidate.rootId().equals(scope.roots().get(other.originExecutionId())))
            .toList();
        Instant nextStart = later.stream().map(PurchaseTask::startedAt).min(Comparator.naturalOrder()).orElse(null);
        // 다음 일은 그 turn 이 시작한 뒤에 시작한 것으로 적힌다. 시각만 보면 다음 일을 시작한 turn 이 이 일에 섞인다
        Set<Long> laterTurns = later.stream().map(other -> scope.roots().get(other.originExecutionId())).filter(Objects::nonNull).collect(Collectors.toSet());
        PurchaseTask task = withHandedSheet(started, candidate.rootId(), turns.stream().filter(turn -> !laterTurns.contains(turn.id())).toList(), pluginTurns,
            nextStart);
        Optional<Instant> event = endEvent(task, nextStart);
        List<AgentExecution> taskTurns = taskTurns(task, candidate.rootId(), turns, pluginTurns, event);
        Instant end = event.orElseGet(() -> lastEnd(taskTurns, task.startedAt()).plus(properties.settle()));
        if (end.plus(properties.settle()).isAfter(now)) {
            return false;
        }
        boolean retried = turns.stream().anyMatch(turn -> turn.questionMessageId() != null && pluginTurns.contains(turn.id())
            && turn.startedAt().isAfter(end) && !turn.startedAt().isAfter(end.plus(properties.retryWindow())));
        TaskOutcomeKind kind = TaskOutcomeJudge.judge(signals(task, retried, reordered(task, all, end)));
        Set<Long> ids = executionIds(taskTurns, candidate.rootId());
        long tokens = executions.sumTokens(ids) + executions.sumChildTokens(ids);
        Set<String> tools = calls.stream().filter(call -> ids.contains(call.originExecutionId())).map(PluginCall::hermesTool)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        boolean blocked = task.status() == PurchaseTaskStatus.FAILED || !tools.isEmpty() && executions.countFailedTools(ids, tools) > 0;
        ObjectNode outcome = JSON.createObjectNode()
            .put("v", TaskOutcomeJudge.VERSION)
            .put("connector", task.connectorId())
            .put("outcome", kind.name())
            .put("tokens", tokens)
            .put("executionCount", ids.size())
            .put("toolBlocked", blocked)
            .put("workaroundDone", blocked && TaskOutcomeJudge.reachedPayment(task.status(), task.handoffNeed()))
            .put("playbook", playbookVersion(task.connectorId(), ids).orElse(null))
            .put("endedAt", end.toString());
        Integer updated = new TransactionTemplate(transactionManager).execute(status -> executions.writeOutcome(candidate.rootId(), JSON.writeValueAsString(outcome), end));
        return updated != null && updated > 0;
    }


    /**
     * 비서가 화면 조작으로 주문서를 사람에게 넘겼으면 그 넘기기로 끝과 결과를 정할 일이다. 전용 도구가 막혀 화면에서 이어 갔거나 승인 줄이 아직 없는 일이 여기 든다. 승인 줄이 이미 결제에
     * 닿았으면 그 줄을 그대로 본다. 승인이 실패한 뒤의 turn 에서 넘긴 주문서도 찾도록, 찾을 때는 다음 일의 시작만 끝으로 본다.
     */
    private PurchaseTask withHandedSheet(PurchaseTask task, Long rootId, List<AgentExecution> turns, Set<Long> pluginTurns, Instant nextStart) {
        if (TaskOutcomeJudge.reachedPayment(task.status(), task.handoffNeed())) {
            return task;
        }
        return facts.withHandedSheet(task, executionIds(taskTurns(task, rootId, turns, pluginTurns, Optional.ofNullable(nextStart)), rootId));
    }


    private static Optional<Instant> endEvent(PurchaseTask task, Instant nextStart) {
        return TaskOutcomeJudge.endEvent(signals(task, false, false), task.handoffClosedAt(), task.settledAt(), nextStart);
    }


    /** 첫 turn 부터 일의 끝 사이에서 그 일에 든 turn 이다. */
    private static List<AgentExecution> taskTurns(PurchaseTask task, Long rootId, List<AgentExecution> turns, Set<Long> pluginTurns, Optional<Instant> event) {
        Instant firstStart = turns.stream().filter(turn -> turn.id().equals(rootId)).map(AgentExecution::startedAt).findFirst().orElse(task.startedAt());
        return turns.stream()
            .filter(turn -> !turn.startedAt().isBefore(firstStart) && event.map(turn.startedAt()::isBefore).orElse(true))
            .filter(turn -> turn.id().equals(rootId) || pluginTurns.contains(turn.id()) || turn.questionMessageId() == null && !turn.unattended())
            .toList();
    }


    /** 그 turn 들의 실행 트리와 맡긴 하위 작업의 실행이다. */
    private Set<Long> executionIds(List<AgentExecution> taskTurns, Long rootId) {
        Set<Long> roots = taskTurns.stream().map(AgentExecution::id).collect(Collectors.toSet());
        roots.add(rootId);
        Set<Long> ids = new HashSet<>(executions.findTreeIds(roots));
        ids.addAll(roots);
        ids.addAll(executions.findSubtaskExecutionIds(Set.copyOf(ids)));
        return ids;
    }


    private Optional<String> playbookVersion(String connector, Set<Long> executionIds) {
        List<String> sites = playbooks.sitesForConnector(connector);
        if (sites.isEmpty()) {
            return Optional.empty();
        }
        List<PlaybookExecutionRead> reads = playbookReads.resolve(contextSources.taskKnowledgeRefs(executionIds)).stream()
            .filter(read -> sites.contains(read.site())).toList();
        return reads.stream().filter(read -> !read.index()).findFirst().or(() -> reads.stream().findFirst()).map(PlaybookExecutionRead::version);
    }


    /**
     * 같은 사용자가 끝 뒤 기간 안에 다른 대화에서 같은 플러그인으로 같은 상품의 주문서 준비를 다시 불렀는가(승인 줄이 있는 일). 그런 일이 없으면 거짓이다.
     * 같은 상품이 하나라도 있으면 참이고, 이 일이나 뒤 일의 상품 주소를 읽지 못해 확인할 수 없으면 null 이다.
     */
    private Boolean reordered(PurchaseTask task, List<PurchaseTask> all, Instant end) {
        Instant until = end.plus(properties.reorderWindow());
        List<PurchaseTask> later = all.stream()
            .filter(other -> other.actionId() != null
                && Objects.equals(other.userId(), task.userId()) && Objects.equals(other.connectorId(), task.connectorId())
                && !Objects.equals(other.conversationId(), task.conversationId())
                && other.startedAt().isAfter(end) && !other.startedAt().isAfter(until))
            .toList();
        if (later.isEmpty()) {
            return false;
        }
        if (task.productUrl() == null) {
            return null;
        }
        String product = sameProduct(task.productUrl());
        if (later.stream().anyMatch(other -> other.productUrl() != null && product.equals(sameProduct(other.productUrl())))) {
            return true;
        }
        // 뒤 일의 주소를 읽지 못했으면 같은 상품일 수 있어 정하지 않는다.
        return later.stream().anyMatch(other -> other.productUrl() == null) ? null : false;
    }


    /**
     * 상품 주소에서 조각과 추적 인자({@code utm_*}, {@code fbclid}, {@code gclid}), 끝의 빗금을 떼고 남은 인자를 이름순으로 맞춘다. 상품 번호가 든 인자는
     * 남겨 다른 상품이 같은 주소가 되지 않게 한다.
     */
    static String sameProduct(String url) {
        String[] parts = url.split("#", 2)[0].split("\\?", 2);
        String path = parts[0].endsWith("/") ? parts[0].substring(0, parts[0].length() - 1) : parts[0];
        if (parts.length == 1) {
            return path;
        }
        String query = Arrays.stream(parts[1].split("&"))
            .filter(pair -> !pair.isEmpty())
            .filter(pair -> {
                String name = pair.split("=", 2)[0];
                return !name.startsWith("utm_") && !TRACKING.contains(name);
            })
            .sorted()
            .collect(Collectors.joining("&"));
        return query.isEmpty() ? path : path + "?" + query;
    }


    private static TaskSignals signals(PurchaseTask task, boolean retried, Boolean reordered) {
        return new TaskSignals(task.status(), task.errorCode(), task.handoffNeed(), task.handoffNote(), task.handoffOutcome(), retried,
            reordered);
    }


    private static Instant lastEnd(List<AgentExecution> turns, Instant fallback) {
        return turns.stream().map(turn -> turn.finishedAt() == null ? turn.startedAt() : turn.finishedAt())
            .max(Comparator.naturalOrder()).orElse(fallback);
    }
}
