package com.bifos.assistant.quality.taskoutcome.application;

import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.connector.offer.application.dto.PurchaseTask;
import com.bifos.assistant.quality.taskoutcome.application.dto.JudgedTask;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskCandidate;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskOutcomeScope;
import com.bifos.assistant.quality.taskoutcome.config.TaskOutcomeProperties;
import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.quality.taskoutcome.infra.repository.TaskOutcomeRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 판정할 구매 일을 고른다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
 *
 * <p>찾는 기간 안에 시작한 일 가운데, 첫 turn 의 루트가 사람이 있는 실행이고 평가 전용 사용자의 일이 아니며 아직 판정을 적지 않은 것이다.
 * 판정 작업과 품질 화면의 판정 대기 수가 함께 쓴다. 판정 대기 수는 이 목록 가운데 아직 끝나지 않았거나 끝난 지 하루가 안 된 일까지 센다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskOutcomeTasks {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PurchaseTaskFacts facts;
    private final TaskOutcomeRepository executions;
    private final TaskOutcomeProperties properties;


    /**
     * {@code now} 에서 찾는 기간 안에 시작한 일과 그 가운데 판정 대상이다.
     *
     * @param readUrls 카드 없는 일의 상품 주소를 열어 읽는가. 판정에만 쓰고 판정 대기 수는 읽지 않는다
     */
    public TaskOutcomeScope scope(Instant now, boolean readUrls) {
        List<PurchaseTask> tasks = facts.startedSince(now.minus(properties.lookback()), readUrls);
        Map<Long, Long> roots = rootsOf(tasks.stream().map(PurchaseTask::originExecutionId).toList());
        Set<Long> judged = roots.isEmpty() ? Set.of() : new HashSet<>(executions.findJudgedIds(new HashSet<>(roots.values())));
        Map<Long, AgentExecution> rootRows = roots.isEmpty() ? Map.of()
            : executions.findByIds(new HashSet<>(roots.values())).stream().collect(Collectors.toMap(AgentExecution::id, Function.identity()));
        Map<Long, Boolean> evaluation = new HashMap<>();
        // 같은 루트에서 시작한 일은 판정 칸이 하나라 마지막에 시작한 일 하나로 본다. 옵션을 고쳐 다시 준비한 것이 흔한 경우다.
        Map<Long, TaskCandidate> open = new LinkedHashMap<>();
        for (PurchaseTask task : tasks) {
            Long root = roots.get(task.originExecutionId());
            AgentExecution row = root == null ? null : rootRows.get(root);
            if (row == null || row.unattended() || judged.contains(root)
                || evaluation.computeIfAbsent(task.userId(), user -> executions.countEvaluationUser(user) > 0)) {
                continue;
            }
            open.remove(root);
            open.put(root, new TaskCandidate(task, root));
        }
        return new TaskOutcomeScope(tasks, roots, List.copyOf(open.values()));
    }


    /** 관리자 화면이 같은 판정 규칙 버전끼리만 센다는 표시로 내는 지금 버전이다. */
    public static final int RULE_VERSION = TaskOutcomeJudge.VERSION;


    /** {@code from} 뒤에 끝난 일의 판정 가운데 지금 규칙 버전의 것이다. 읽지 못한 줄은 건너뛴다. */
    public List<JudgedTask> judgedSince(Instant from) {
        List<JudgedTask> judged = new ArrayList<>();
        for (String stored : executions.findOutcomesEndedSince(from)) {
            try {
                JsonNode outcome = JSON.readTree(stored);
                if (outcome.path("v").asInt() == TaskOutcomeJudge.VERSION && outcome.path("connector").isString()) {
                    judged.add(new JudgedTask(outcome.path("connector").stringValue(), outcome.path("outcome").stringValue(),
                        outcome.path("tokens").asLong(), outcome.path("playbook").stringValue(), Instant.parse(outcome.path("endedAt").stringValue())));
                }
            } catch (RuntimeException ex) {
                log.warn("구매 일 판정 글을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            }
        }
        return List.copyOf(judged);
    }


    /** 플러그인마다 아직 판정하지 않은 판정 대상 일 수다. 상품 주소를 열지 않는 가벼운 길로 센다. */
    public Map<String, Long> pendingByConnector(Instant now) {
        return scope(now, false).open().stream()
            .collect(Collectors.groupingBy(candidate -> candidate.task().connectorId(), Collectors.counting()));
    }


    /**
     * 실행마다 그 실행이 속한 대화 turn 의 루트다. 하위 작업 실행은 그 일을 맡긴 실행의 루트로 올린다. 실행 줄이 없으면 빠진다.
     */
    public Map<Long, Long> rootsOf(Collection<Long> executionIds) {
        Set<Long> ids = executionIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> roots = new HashMap<>();
        Map<Long, Long> delegated = new HashMap<>();
        for (AgentExecution row : executions.findByIds(ids)) {
            if (row.subtaskId() != null) {
                Long origin = executions.findSubtaskOrigin(row.subtaskId());
                if (origin != null) {
                    delegated.put(row.id(), origin);
                }
            } else {
                roots.put(row.id(), row.rootExecutionId() == null ? row.id() : row.rootExecutionId());
            }
        }
        if (!delegated.isEmpty()) {
            Map<Long, Long> origins = new HashMap<>();
            for (AgentExecution row : executions.findByIds(new HashSet<>(delegated.values()))) {
                if (row.subtaskId() == null) {
                    origins.put(row.id(), row.rootExecutionId() == null ? row.id() : row.rootExecutionId());
                }
            }
            delegated.forEach((id, origin) -> {
                if (origins.containsKey(origin)) {
                    roots.put(id, origins.get(origin));
                }
            });
        }
        return roots;
    }
}
