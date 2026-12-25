package com.bifos.assistant.mcp.application;

import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.plan.application.McpPlanTools;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 맡기기 도구 넷({@code agent_delegate}, {@code agent_delegate_steps}, {@code agent_status}, {@code agent_stop})의 정의와 일 길이다
 * (docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * <p>사람의 turn 과 결과 답 자동 turn 의 루트가 맡기면 일을 만들고 일 단위로 기다린다. 그 밖(하위 작업 안의 손자, 먼저 살펴보기, 사람이 없는 실행)은
 * {@link McpToolService} 의 지금 위임 그대로다(설계 DECISION14). 일 번호와 하위 작업 번호로 읽고 그만두기는 일을 만드는 실행만 한다. 하위 작업 안의
 * 에이전트가 같은 대화의 다른 일을 읽거나 그만두지 못하게 한다.
 */
@Service
@RequiredArgsConstructor
public class McpWorkTools {

    public static final String DELEGATE = "agent_delegate";
    public static final String DELEGATE_STEPS = "agent_delegate_steps";
    public static final String STATUS = "agent_status";
    public static final String STOP = "agent_stop";
    /** 단계 하나의 {@code purchase_sites} 에 받는 사이트 수다. */
    public static final int PURCHASE_SITES_MAX = 5;
    /** {@code agent_status} 가 끝난 줄의 결과를 보이는 앞부분 길이다. 전체 결과는 결과 답이 받는다. */
    static final int STATUS_RESULT_CHARS = 500;
    /** 하위 작업 실행이 붙기를 다시 보는 간격이다. */
    private static final Duration ATTACH_POLL = Duration.ofMillis(100);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NOT_FOUND = "일이나 하위 작업을 찾을 수 없습니다.";
    private static final String NEEDS_USER_NOTE = "하위 작업이 waiting_for 에 적힌 것을 기다린다. "
        + "무엇을 기다리고 사용자가 일 카드에서 무엇을 하면 이어지는지 알린다. 끝나면 결과가 이 대화에 따로 온다.";
    private static final String BROWSER_TURN = "브라우저 차례를 기다려요. 사용자가 할 일은 없어요";
    private static final String NO_RESULT_NOTE = "끝난 하위 작업이 없어 결과가 따로 오지 않는다. 무엇을 못 했는지 이 답에서 알린다.";
    private static final String CLOSED_PAYMENT_NEXT = "사용자가 결제를 마쳤거나 그만뒀다고 알리고 닫은 구매는 실패로 끝났어도 다시 하거나 맡기지 않고, 결과에 적은 사실만 전한다. 함께 부탁했고 아직 사지 않은 다른 상품은 그 상품만 맡길 수 있다.";
    private static final String LATER_NOTE = "결과는 이 대화의 다음 차례에 따로 온다. 결과를 짐작해 쓰지 않는다.";
    /** 맡은 에이전트가 질문 카드를 올렸을 때의 안내다(docs/features/agent/delegated-ask/spec.md 의 DECISION16). */
    static final String ASKED_NOTE = "맡은 에이전트가 일 카드에 질문을 올렸다. 질문을 되풀이하지 말고, 일 카드에서 고르거나 이 대화에 답하면 이어 간다고 알린다. "
        + "나머지 하위 작업은 계속 돌고 결과는 이 대화에 따로 온다.";
    /** 질문의 상태마다 {@code agent_status} 가 결과 글 대신 보이는 상태 글이다. */
    private static final String ASK_WAITING_LABEL = "질문 대기";
    private static final Map<AskState, String> ASK_LABELS = Map.of(
        AskState.OPEN, ASK_WAITING_LABEL, AskState.ANSWERED, "답을 받아 이어 가는 중", AskState.CLOSED, "끝남");
    private static final String ASK_OPEN_IN_SUBTASK = "질문 대기. 사람이 카드에서 답하면 그 실행이 이어 가고, 끝난 결과는 이 session 에 다음 입력으로 온다. "
        + "지금 단계에서 멈추고 짧게 끝낸다.";
    private static final String ASK_OPEN_IN_ANSWER = "질문 대기. 질문을 되풀이하지 말고 일 카드에서 고르거나 이 대화에 답하면 이어 간다고 알린다.";
    private static final String SCHEDULED_ASK_NOTE = "일 카드에서 답해 주시면 맡긴 일이 이어 가고 결과는 따로 온다는 한 줄을 남긴다. 질문을 되풀이하지 말고 나머지로 답을 마친다.";
    private static final String ASK_ANSWERED = "답이 접수됐다. 같은 일의 실행 재개나 결과에서 답의 반영을 확인했을 때만 원래 일에 반영됐다고 알린다. 결과는 끝나면 따로 온다. 결과를 짐작해 쓰지 않는다.";
    private static final String ASK_CLOSED = "답하지 않은 채 그 일이 끝났다. 물은 실행의 정리 글은 결과가 아니다.";
    private static final String DELEGATE_RUNNING_NOTE = "아직 끝나지 않았다. 결과는 끝나면 이 대화의 다음 차례에 자동으로 전달된다. "
        + "이번 답은 누구에게 무엇을 맡겼는지 한 줄로 끝내고 결과를 짐작해 쓰지 않는다.";

    private final McpToolService tools;
    private final WorkDelegations works;
    private final WorkViews views;
    private final DelegationWaiter waiter;
    private final SubtaskScheduler scheduler;
    private final SentTextAttachments sentTexts;
    private final LiveProperties<DelegationProperties> properties;
    private final Clock clock;
    private final DelegatedAsks asks;
    private final WorkMembership membership;
    private final SubtaskWaits waits;
    private final PurchaseReachNotices reachNotices;


    /** 하나를 맡긴다. 일을 만드는 실행이면 하위 작업 하나인 일이고, 아니면 지금 위임이다. */
    public Map<String, Object> delegate(
        McpCaller caller, String agentCode, String task, boolean withUserMessage, boolean wait, String title) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return tools.delegate(caller, agentCode, task, withUserMessage, wait, title);
        }
        Map<String, String> handovers = Map.of();
        if (withUserMessage) {
            SentTextHandover sent = handOver(caller, agentCode);
            if (!sent.accepted()) {
                return handoverFailure(sent);
            }
            handovers = Map.of(agentCode, sent.prefix());
        }
        WorkCreated created = works.createSingle(caller.user(), origin, keyOf(caller), agentCode, task, title, handovers);
        if (!created.accepted()) {
            return refusal(created);
        }
        Long subtaskId = created.subtaskIds().getFirst();
        WorkWait waited = wait ? waiter.awaitWork(origin, created.workId()) : null;
        List<WorkLine> lines = waited != null && waited.waited() ? waited.lines() : attached(caller, created.workId());
        WorkLine line = lines.stream().filter(it -> it.subtaskId().equals(subtaskId)).findFirst().orElse(lines.getFirst());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("work_id", created.workId());
        body.put("subtask_id", subtaskId);
        if (line.executionId() != null) {
            body.put("execution_id", line.executionId());
        }
        body.put("status", line.status().name());
        if (line.result() != null) {
            body.put(line.status() == SubtaskStatus.FAILED ? "error" : "output", line.result());
        }
        putWaiting(body, lines);
        resultNote(created.workId(), waited, lines).ifPresent(note -> body.put("note", note));
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    /** 일 하나를 하위 작업으로 나눠 맡기거나, {@code workId} 의 일에 더하거나 고친다. 일을 만드는 실행만 받는다. */
    public Map<String, Object> delegateSteps(McpCaller caller, List<WorkStep> steps, Long workId, String title, boolean withUserMessage) {
        Map<String, String> handovers = new HashMap<>();
        if (withUserMessage && works.kindOf(caller.originExecution()) == WorkOrigin.WORK) {
            for (WorkStep step : steps) {
                if (handovers.containsKey(step.agentCode())) {
                    continue;
                }
                SentTextHandover handover = handOver(caller, step.agentCode());
                if (!handover.accepted()) {
                    return handoverFailure(handover);
                }
                handovers.put(step.agentCode(), handover.prefix());
            }
        }
        String workTitle = title == null || title.isBlank() ? null : WorkStep.nameOf(title, WorkDelegations.NAME_MAX_CHARS);
        List<String> sites = works.kindOf(caller.originExecution()) == WorkOrigin.WORK
            ? steps.stream().filter(step -> step.purchaseScope() == PurchaseScope.BUY).flatMap(step -> step.purchaseSites().stream()).toList() : List.of();
        // 기다리는 동안 하위 작업이 같은 사이트의 후보를 올릴 수 있어, 하위 작업을 만들기 전에 알릴 사이트를 정한다
        var notice = reachNotices.claim(caller.originExecution(), sites);
        WorkCreated created = reachNotices.keepIfAccepted(notice,
            () -> works.create(caller.user(), caller.originExecution(), keyOf(caller), steps, workId, workTitle, handovers));
        if (!created.accepted()) {
            return refusal(created);
        }
        return reachNotices.keepUnlessFailed(notice, () -> {
            WorkWait waited = waiter.awaitWork(caller.originExecution(), created.workId());
            Map<String, Object> body = workBody(created.workId(), waited.lines());
            notice.putInto(body);
            resultNote(created.workId(), waited, waited.lines()).ifPresent(note -> body.put("note", note));
            return McpToolService.success(JSON.writeValueAsString(body));
        });
    }


    /** 질문을 올린 실행의 상태 조회는 중간 결과 글 대신 질문 상태와 안내를 준다. */
    public Map<String, Object> status(McpCaller caller, Long executionId, Duration wait) {
        Map<String, Object> result = tools.agentStatus(caller, executionId, wait);
        if (Boolean.TRUE.equals(result.get("isError"))) {
            return result;
        }
        var ask = asks.stateOf(executionId).or(() -> asks.askingUnder(executionId, caller.originExecution().treeRootId())
            ? Optional.of(AskState.OPEN) : Optional.empty());
        return ask.map(state -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("execution_id", executionId);
            body.put("status", statusOf(result));
            body.put("ask", ASK_LABELS.get(state));
            body.put("note", askNote(caller, executionId, state));
            return McpToolService.success(JSON.writeValueAsString(body));
        }).orElse(result);
    }


    private String askNote(McpCaller caller, Long executionId, AskState state) {
        return switch (state) {
            case OPEN -> membership.inWork(caller.executionId()) ? ASK_OPEN_IN_SUBTASK
                : membership.inPromotedWork(executionId) ? SCHEDULED_ASK_NOTE : ASK_OPEN_IN_ANSWER;
            case ANSWERED -> ASK_ANSWERED;
            case CLOSED -> ASK_CLOSED;
        };
    }


    /** 지금 조회의 JSON 글에서 상태 칸을 읽는다. 읽지 못하면 null 이다. */
    @SuppressWarnings("unchecked")
    private static String statusOf(Map<String, Object> result) {
        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        return JSON.readTree(String.valueOf(content.getFirst().get("text"))).path("status").asString(null);
    }


    /** 그 일의 줄마다 번호, 이름, 상태와 끝난 줄의 결과 앞부분이다. {@code workId} 가 null 이면 이 대화에서 마무리하지 않은 일 목록이다. */
    public Map<String, Object> workStatus(McpCaller caller, Long workId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return notAllowed();
        }
        if (workId == null) {
            List<Map<String, Object>> open = views.open(caller.user().id(), origin.conversationId()).stream()
                .map(lines -> workBody(lines.getFirst().workId(), lines))
                .toList();
            return McpToolService.success(JSON.writeValueAsString(Map.of("works", open)));
        }
        return views.work(caller.user().id(), origin.conversationId(), workId, STATUS_RESULT_CHARS)
            .map(lines -> McpToolService.success(JSON.writeValueAsString(workBody(workId, lines))))
            .orElseGet(McpWorkTools::notFound);
    }


    /** {@code execution_id} 로 실행 하나를 멈추는 지금 그만두기다. */
    public Map<String, Object> stop(McpCaller caller, Long executionId) {
        return tools.agentStop(caller, executionId);
    }


    /** 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만둔다. 같은 일의 다른 줄은 계속 돈다. */
    public Map<String, Object> stopSubtask(McpCaller caller, Long subtaskId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return notAllowed();
        }
        return scheduler.stopInConversation(caller.user().id(), origin.conversationId(), subtaskId)
            .map(result -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("subtask_id", subtaskId);
                body.put("result", result.name());
                return McpToolService.success(JSON.writeValueAsString(body));
            })
            .orElseGet(McpWorkTools::notFound);
    }


    /** 하위 작업의 실행이 붙기를 제출 대기 시간까지 기다린 뒤의 줄이다. 줄을 서 있으면 기다리지 않는다. */
    private List<WorkLine> attached(McpCaller caller, Long workId) {
        Instant deadline = clock.instant().plus(properties.current().submitTimeout());
        while (true) {
            List<WorkLine> lines = views.work(caller.user().id(), caller.originExecution().conversationId(), workId, 0).orElseThrow();
            boolean starting = lines.stream().anyMatch(line -> line.status() == SubtaskStatus.RUNNING && line.executionId() == null);
            if (!starting || !clock.instant().isBefore(deadline)) {
                return lines;
            }
            try {
                Thread.sleep(ATTACH_POLL);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return lines;
            }
        }
    }


    /** 기다린 결과의 안내다. 결과를 바로 받았으면 남은 결제를 이어 맡기는 글도 붙인다. */
    private Optional<String> resultNote(Long workId, WorkWait waited, List<WorkLine> lines) {
        List<String> notes = new ArrayList<>(noteOf(waited, lines).stream().toList());
        if (waited != null && waited.delivered()) {
            views.remainingPaymentNote(workId).ifPresent(notes::add);
        }
        return notes.isEmpty() ? Optional.empty() : Optional.of(String.join(" ", notes));
    }


    /** 기다린 결과에 맞는 안내다. 기다리지 않았으면 없다. */
    private static Optional<String> noteOf(WorkWait waited, List<WorkLine> lines) {
        if (waited == null || !waited.waited()) {
            return Optional.empty();
        }
        boolean succeeded = lines.stream().anyMatch(line -> line.status() == SubtaskStatus.SUCCEEDED);
        if (waited.ended()) {
            List<WorkLine> failed = lines.stream().filter(line -> line.status() == SubtaskStatus.FAILED).toList();
            if (!failed.isEmpty()) {
                return Optional.of(waited.delivered() ? failedNext(failed) : LATER_NOTE);
            }
            if (!succeeded) {
                return Optional.of(NO_RESULT_NOTE);
            }
            // 담당이 보고 없이 글로만 멈추면 끝남으로 온다
            return Optional.of(waited.delivered() ? WorkResultSource.STOPPED_NOTE.strip() : LATER_NOTE);
        }
        if (lines.stream().anyMatch(line -> line.asking() != null)) {
            return Optional.of(ASKED_NOTE);
        }
        return Optional.of(waited.needsPerson() ? NEEDS_USER_NOTE : DELEGATE_RUNNING_NOTE);
    }


    /** 사용자가 결제를 닫은 구매에는 다시 맡기라는 안내를 주지 않는다. */
    private static String failedNext(List<WorkLine> failed) {
        if (failed.stream().allMatch(WorkLine::paymentClosed)) {
            return CLOSED_PAYMENT_NEXT;
        }
        String next = WorkResultSource.STOPPED_NOTE + "그 밖에는 " + McpToolService.FAILED_NEXT;
        return failed.stream().anyMatch(WorkLine::paymentClosed) ? CLOSED_PAYMENT_NEXT + " 나머지 실패는 " + next : next;
    }


    /** 지금 결과를 전하지 않는 실행은 상태와 다음 행동을 돌려준다. */
    static Map<String, Object> pendingExecution(DelegationResult delegated, DelegationWait waited, boolean unattended) {
        Map<String, Object> started = new LinkedHashMap<>();
        started.put("execution_id", delegated.executionId());
        ExecutionStatus status = waited.waited() && waited.execution() != null ? waited.execution().status() : delegated.status();
        started.put("status", status.name());
        if (waited.asking()) {
            started.put("ask", ASK_WAITING_LABEL);
            started.put("note", unattended ? SCHEDULED_ASK_NOTE : ASK_OPEN_IN_ANSWER);
        } else if (waited.waited() && status == ExecutionStatus.RUNNING) {
            started.put("note", DELEGATE_RUNNING_NOTE);
        }
        return McpToolService.success(JSON.writeValueAsString(started));
    }


    private Map<String, Object> workBody(Long workId, List<WorkLine> lines) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("work_id", workId);
        List<Map<String, Object>> subtasks = new ArrayList<>();
        for (WorkLine line : lines) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("subtask_id", line.subtaskId());
            item.put("name", line.name());
            if (line.agentCode() != null) {
                item.put("agent_code", line.agentCode());
            }
            var waiting = line.status() == SubtaskStatus.PAUSED ? waits.of(line.subtaskId(), clock.instant()) : null;
            boolean timedOut = waiting != null && waiting.timedOut() && !waiting.human() && !waiting.executing() && line.asking() == null;
            item.put("status", timedOut ? "TIMED_OUT" : line.status().name());
            if (timedOut) {
                item.put("note", "이 카드의 선택 기한이 지났다. 새 사용자 구매 요청은 새 일로 바로 맡긴다. 사용자가 옛 카드를 다시 찾겠다고 고르면 그때만 이어 간다.");
            }
            if (!line.after().isEmpty()) {
                item.put("after", line.after());
            }
            if (line.result() != null) {
                item.put(line.status() == SubtaskStatus.FAILED ? "error" : "output", line.result());
            }
            if (line.asking() != null) {
                item.put("ask", ASK_LABELS.get(AskState.OPEN));
                item.put("questions", line.asking());
            }
            if (!timedOut) {
                putWaiting(item, List.of(line));
            }
            subtasks.add(item);
        }
        body.put("subtasks", subtasks);
        return body;
    }


    /** 멈춘 줄이 무엇을 기다리는지 넣는다. 카드에 쓴 글은 맡은 에이전트가 바깥 화면을 보고 쓴 글이라 감싼다. */
    private void putWaiting(Map<String, Object> body, List<WorkLine> lines) {
        List<String> waiting = lines.stream().flatMap(line -> switch (line.status()) {
            case PAUSED -> waits.waitingOn(line.subtaskId()).stream();
            case BROWSER_WAIT -> Stream.of(BROWSER_TURN);
            default -> Stream.empty();
        }).distinct().toList();
        if (!waiting.isEmpty()) {
            body.put("waiting_for", ExternalData.wrap(String.join(" / ", waiting)));
        }
    }


    private SentTextHandover handOver(McpCaller caller, String agentCode) {
        AgentExecution origin = caller.originExecution();
        return sentTexts.handOver(
            caller.user().id(), origin.conversationId(), origin.treeRootId(), agentCode, McpToolService.SERVER_FAILURE_NEXT);
    }


    private static Map<String, Object> handoverFailure(SentTextHandover sent) {
        return McpToolService.jsonFailure(failureBody(sent.code(), sent.message()), ToolFailureText.alternative(sent.message(), sent.next()));
    }


    /** 같은 호출을 알아보는 키다. 지금 위임 키와 같은 값에서 만든다(ADR-032 「{@code delegation_key}」). 계획 만들기도 같은 키를 쓴다. */
    public static String keyOf(McpCaller caller) {
        return "tool:" + DelegationKey.of(caller.originExecution().profileName(), caller.context().rootSessionId(),
            caller.context().sessionId(), caller.context().toolCallId()).value();
    }


    private static Map<String, Object> refusal(WorkCreated created) {
        String next = switch (created.refusal()) {
            case AGENT_UNAVAILABLE, AGENT_DISABLED -> "맡기지 않고 직접 처리하거나 다른 에이전트에 맡긴다";
            case NOT_FOUND -> "agent_status 를 인자 없이 불러 번호를 다시 읽는다";
            case APPROVED_RUNNING -> "승인한 작업이 끝난 뒤 다시 부른다";
            case REDELEGATION_LIMIT -> "더 맡기지 않고 직접 할 수 있는 만큼 한 뒤 못 한 것과 까닭을 사용자에게 말한다";
            default -> "고쳐서 다시 부른다";
        };
        return McpToolService.jsonFailure(failureBody(created.refusal().name(), created.detail()), ToolFailureText.alternative(created.detail(), next));
    }


    private static Map<String, Object> notAllowed() {
        String message = "work_id 와 subtask_id 는 대화 답에서 맡긴 일에만 쓴다.";
        return McpToolService.jsonFailure(failureBody("NOT_ALLOWED", message), ToolFailureText.alternative(message, "execution_id 로 묻거나 멈춘다"));
    }


    private static Map<String, Object> notFound() {
        return McpToolService.jsonFailure(failureBody("NOT_FOUND", NOT_FOUND), ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
    }


    private static Map<String, Object> failureBody(String code, String message) {
        Map<String, Object> failure = new LinkedHashMap<>();
        failure.put("code", code);
        failure.put("message", message);
        return failure;
    }


    /**
     * 네 도구의 정의다. 설명은 스펙 DECISION4, DECISION6 의 나누는 기준과 {@code after}, {@code replaces} 쓰는 법을 담는다. 이 빈이
     * {@link McpToolService} 를 쓰므로 목록({@link McpToolCatalog})은 빈 없이 부른다. 계획 설정을 켜면 계획 인자와 그 뜻이 더해진다.
     */
    public static List<McpToolDeclaration> declarations(DelegationProperties delegation) {
        return McpPlanTools.withPlanPreview(List.of(
            new McpToolDeclaration(
                DELEGATE, "Delegate one task per unrelated result to another agent.",
                delegateDescription(delegation),
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties", Map.of(
                        "agent_code", Map.of("type", "string"),
                        "task", Map.of("type", "string", "minLength", 1, "maxLength", McpToolService.TASK_MAX_CHARS),
                        "with_user_message", Map.of("type", "boolean"),
                        "wait", Map.of("type", "boolean", "default", true),
                        "title", Map.of("type", "string", "maxLength", ExecutionProgress.TITLE_LIMIT)),
                    "required", List.of("agent_code", "task"))),
            new McpToolDeclaration(
                DELEGATE_STEPS, "Delegate one user task split into steps to other agents at once.",
                stepsDescription(delegation),
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties", Map.of(
                        "steps", Map.of("type", "array", "minItems", 1, "maxItems", WorkDelegations.MAX_STEPS, "items", stepSchema()),
                        "work_id", Map.of("type", "integer"),
                        "title", Map.of("type", "string", "maxLength", WorkDelegations.NAME_MAX_CHARS),
                        "with_user_message", Map.of("type", "boolean")),
                    "required", List.of("steps"))),
            new McpToolDeclaration(
                STATUS, "Check the status of delegated work and its agent executions.",
                "다른 에이전트에게 맡긴 일과 실행의 지금 상태를 읽는다. 인자 없이 부르면 이 대화에서 아직 끝나지 않은 일과 그 하위 작업의 번호(work_id, subtask_id)를, "
                    + "work_id 를 주면 그 일의 하위 작업마다 상태와 끝난 결과의 앞부분을, execution_id 를 주면 그 실행의 상태와 결과를 준다. "
                    + "결과는 끝나면 자동으로 전달되므로 기다리려고 반복해서 부르지 않는다. 사용자가 진행 상황을 묻거나 맡긴 일을 고치려 할 때 한 번 부른다. "
                    + "TIMED_OUT 은 기한이 지난 카드다. 새 구매 요청은 이전 기한이 지난 카드를 재개할지 묻지 않고 새 일로 맡긴다. 맡은 에이전트가 질문 카드를 올렸으면 ask 에 질문 상태가, note 에 할 일이 있다. 그때는 결과 글 대신 note 를 따른다. 이 대화에서 맡긴 일을 고치거나 멈추거나 기다릴 번호가 필요할 때 쓴다. 사용자의 작업 보드 요약과 끝난 일의 단계와 결과는 work_tree_read 가 준다. "
                    + "먼저 살펴보기에서는 execution_id 와 wait_seconds 로 끝나기를 기다린다(최대 " + delegation.statusWaitMax().toSeconds() + "초).",
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties", Map.of(
                        "execution_id", Map.of("type", "integer"),
                        "work_id", Map.of("type", "integer"),
                        "wait_seconds", Map.of("type", "integer", "minimum", 0))),
                McpToolRule.RETRYABLE),
            new McpToolDeclaration(
                STOP, "Stop delegated agent work, a subtask, or a single execution.",
                "agent_delegate 나 agent_delegate_steps 로 다른 에이전트에게 맡긴 것을 멈춘다. subtask_id 를 주면 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만두고 같은 일의 나머지는 계속 돈다. "
                    + "execution_id 를 주면 그 실행 하나를 멈추고 그 뒤의 상태를 돌려준다. 그 실행이 다시 맡긴 실행은 멈추지 않는다. 이미 끝난 실행은 끝난 상태를 그대로 돌려준다. "
                    + "중지를 요청했는데 아직 RUNNING 이면 stop_requested 가 true 이고, 결과는 agent_status 로 다시 읽는다. stop_requested 가 없는 RUNNING 은 멈추지 못한 것이다.",
                Map.of(
                    "type", "object",
                    "additionalProperties", false,
                    "properties", Map.of(
                        "execution_id", Map.of("type", "integer"),
                        "subtask_id", Map.of("type", "integer"))),
                McpToolRule.RETRYABLE)),
            delegation);
    }


    /** 맡은 일이 로그인 화면을 만났을 때의 길이다. 먼저 로그인 상태를 볼지는 비서가 정한다(multi-task-card 스펙 DECISION26, DECISION34 의 2026-12-18 개정). */
    static final String LOGIN_IN_WORK = "맡은 일이 로그인 화면을 만나면 맡은 에이전트가 일 카드에서 사용자에게 로그인을 받고 이어 간다. ";

    static final String PURCHASE_BEFORE_READ = "신규 구매를 맡길 때는 외부 화면이나 내역을 읽기 전에 구매 범위를 등록한다. 로그인 여부를 확인하는 경우에도 이 순서를 따른다. "
        + "후보 조회나 주문서 준비, 구매 요청은 단계가 하나여도 agent_delegate_steps 의 purchase_scope 를 사용해 먼저 맡긴다. "
        + "구매 한 건은 후보 비교부터 결제 확인까지 하나의 BUY 단계로 맡긴다. 한 질문에서 구매 범위를 배정받는 단계는 하나뿐이다. "
        + "관리비와 전기요금처럼 고를 것 없이 내기만 하는 요금이 여러 건이면 한 단계에 묶지 않고 결제마다 단계를 하나씩 두고, 단계의 task 에 그 요금 하나만 적는다. "
        + "계획으로 맡기는 경우에는 계획에 purchase_scope 를 먼저 적는다. 조건이 갖춰지면 서버가 바로 시작하고, 담당 에이전트가 맡은 뒤 로그인을 확인한다. "
        + "금액과 조건은 사용자가 마지막 선택 카드에서 승인한다. ";


    /** {@code agent_delegate_steps} 의 단계 하나의 모양이다. */
    private static Map<String, Object> stepSchema() {
        Map<String, Object> fields = new LinkedHashMap<>(Map.of(
            "key", Map.of("type", "string"),
            "name", Map.of("type", "string", "maxLength", WorkDelegations.NAME_MAX_CHARS),
            "agent_code", Map.of("type", "string"),
            "task", Map.of("type", "string", "minLength", 1, "maxLength", WorkDelegations.TASK_MAX_CHARS),
            "after", Map.of("type", "array", "items", Map.of("anyOf", List.of(Map.of("type", "string"), Map.of("type", "integer")))),
            "replaces", Map.of("type", "integer")));
        if (AgentExecution.LAST_CHOICE_INTAKE) {
            fields.put("purchase_scope", Map.of("type", "string", "enum", List.of("LOOKUP", "PREPARE", "BUY"),
                "description", "사용자 말로 정한 구매 범위다. 찾기와 비교만이면 LOOKUP, 주문서까지만이면 PREPARE, 사 달라고 했으면 BUY 다. "
                    + "외부 화면을 읽기 전에 이 단계로 맡겨 범위를 먼저 정한다. 범위를 넓히려면 사용자에게 다시 묻는다."));
            fields.put("purchase_sites", Map.of("type", "array", "maxItems", PURCHASE_SITES_MAX, "items", Map.of("type", "string"),
                "description", "사용자가 살 곳으로 말한 사이트의 도메인이다(예: example.com). purchase_scope 가 BUY 면 꼭 넣는다. 이름만 말했으면 그 사이트의 도메인을 적는다. "
                    + "task 에 사이트를 적었어도 여기에 다시 적는다. 사용자가 사이트를 말하지 않았으면 빈 배열로 둔다. 비서가 찾아볼 곳으로 떠올린 사이트는 적지 않는다."));
        }
        return Map.of("type", "object", "properties", fields, "required", List.of("key", "name", "agent_code", "task"));
    }


    /** 기다림 상한이 0 이면 바로 돌려받는다는 설명, 아니면 그 초까지 기다려 결과를 함께 돌려준다는 설명이다(ADR-20261121 / delegate-wait). */
    private static String delegateDescription(DelegationProperties delegation) {
        String target = "agent_code 에는 agent_list 나 지시문의 「맡길 수 있는 에이전트」 구역에서 받은 code 를, task 에는 그 에이전트에게 줄 지시를 넣는다. "
            + "나눌 부분이 없는 일 하나를 맡길 때 쓴다. 따로 할 부분들의 결과를 합쳐야 끝나는 일은 맡길 에이전트가 하나여도 agent_delegate_steps 로 "
            + "한 번에 나눠 맡기고, 따로 보면 되는 독립된 일은 일마다 따로 맡긴다. "
            + "구매를 맡길 때 결제 금액처럼 승인 전에 확인할 수 없는 값은 준비를 시작하는 조건으로 붙이지 않는다. "
            + "사용자가 정한 예산은 카드와 주문서를 확인할 때 알려 준다. "
            + (AgentExecution.LAST_CHOICE_INTAKE ? PURCHASE_BEFORE_READ : "최종 가격 판단과 결제는 사용자가 한다. ")
            + LOGIN_IN_WORK + McpAskTool.REMEMBERED_FOR_DELEGATE
            + "task 에 확인받는 방법(승인 카드, 넘기기 카드)을 정해 적지 않는다. 언제 무엇으로 확인받을지는 맡은 에이전트의 스킬과 도구가 정한다. "
            + "맡은 에이전트가 일 카드에 질문을 올리면 note 를 따르고 그 질문을 되풀이하지 않는다. 사용자가 이 대화에서 답하면 agent_ask_answer 로 넘긴다. "
            + "그 밖에 맡긴 일의 결과 글이 사용자에게 물을 것으로 끝나면 이미 정한 답이 없을 때 그 질문을 선택 카드로 묻고, 답을 받으면 그 답과 멈춘 까닭을 붙여 같은 에이전트에게 이어서 맡긴다. "
            + "끝난 일의 하위 작업을 다시 맡겨 달라고 하면(예: 실행하지 못한 승인이 있던 하위 작업) 같은 에이전트에게 그 하위 작업 하나를 새 일로 맡긴다. 그 일이 아직 열려 있으면 이 도구가 아니라 agent_delegate_steps 의 replaces 로 다시 한다. 바로 답해야 하는 동안 맡긴 일을 계속 진행하게 하려면 wait 를 false 로 준다. 번호만 바로 돌아온다. "
            + "title 에는 맡긴 일 카드에 보일 짧은 작업 이름(예: 구매를 맡길 때 「두유 주문」, "
            + ExecutionProgress.TITLE_LIMIT + "자까지)을 줄 수 있다. "
            + "사용자가 붙여 넣은 글을 근거나 원문으로 넘길 때는 task 에 옮겨 적거나 요약하지 말고 with_user_message 를 true 로 켠다. "
            + "그러면 이번 사용자 메시지가 원문 그대로 파일로 저장되고 그 경로가 맡은 에이전트에게 간다. 요청자의 비공개 에이전트에게만 쓸 수 있다. ";
        long waitSeconds = delegation.delegateWaitMax().toSeconds();
        if (waitSeconds <= 0) {
            return "다른 에이전트에게 일을 맡기고 번호를 바로 돌려받는다. 끝날 때까지 기다리지 않는다. " + target
                + "맡긴 뒤 남은 일을 계속하고, 할 일이 끝나면 맡긴 일을 알리고 답을 마친다. 맡긴 일이 끝나면 그 결과가 이 대화의 다음 차례에 자동으로 전달된다.";
        }
        return "다른 에이전트에게 일을 맡긴다. 대화에서는 최대 " + waitSeconds + "초까지 결과를 기다려 output 으로 함께 돌려주므로, 결과가 오면 그것으로 답한다. "
            + "note 가 있으면 따른다. " + target
            + "맡긴 일이 그때까지 끝나지 않으면 그 결과는 이 대화의 다음 차례에 자동으로 전달된다.";
    }


    private static String stepsDescription(DelegationProperties delegation) {
        long waitSeconds = delegation.delegateWaitMax().toSeconds();
        return "사용자의 일 하나를 하위 작업으로 나눠 다른 에이전트들에게 한 번에 맡긴다. 결과가 하나로 모여야 끝나는 일만 이 도구 한 번으로 맡긴다"
            + "(예: 두 쇼핑몰의 결제 내역을 모아 한 표로 정리하는 일은 쇼핑몰마다의 조회 둘과 표로 정리하기, 세 단계인 일 하나다). "
            + "단계를 모두 같은 에이전트에게 맡겨도 이 도구로 나눈다. 사용자가 따로 할 부분을 둘 이상 말하고 그 결과를 합치라고 하면 부분마다 단계를 두고, "
            + "합치는 단계의 after 에 그 key 들을 넣는다. 따로 보면 되는 독립된 일(예: 한 쇼핑몰의 결제 내역과 다른 쇼핑몰의 주문 내역을 각각 봐 달라는 일)은 "
            + "일마다 따로 맡기고, 나눌 부분이 없는 일 하나는 agent_delegate 를 쓴다. "
            + "steps 는 1~" + WorkDelegations.MAX_STEPS + "개다. 단계마다 key(이 요청 안의 이름), name(카드에 보일 짧은 이름), agent_code, task 를 넣는다. "
            + "앞 단계의 결과가 필요한 단계는 after 에 그 key 를 넣는다. 앞 단계가 끝나면 그 결과를 받아 저절로 시작하고, 앞 단계가 실패하면 하지 않는다. "
            + "after 가 없는 단계는 함께 돈다. " + WorkDelegations.MAX_STEPS + "개를 넘게 나누지 말고 단계를 더 크게 묶는다. "
            + "진행 중인 일에 단계를 더하거나 고칠 때는 agent_status 를 인자 없이 불러 work_id 와 subtask_id 를 얻고 work_id 를 준다. "
            + "사용자가 한 단계를 다른 조건으로 다시 해 달라고 하면 그 단계의 replaces 에 subtask_id 를 넣고 새 task 로 부른다. 끝난 단계도 같은 자리에서 다시 하고, "
            + "그 뒤에 이어지던 단계도 새 결과로 다시 한다. 이미 끝난 일은 work_id 없이 새 일로 맡긴다. after 에는 같은 일의 subtask_id 도 넣을 수 있다. 실행하지 못한 승인이 있는 하위 작업을 다시 해 달라고 하면, 그 일이 아직 열려 있을 때만 replaces 로 다시 한다. 일이 끝났으면 같은 에이전트에게 그 하위 작업 하나를 agent_delegate 로 새 일로 맡긴다. "
            + "with_user_message 는 agent_delegate 와 같다. 새 일을 맡길 때는 카드 맨 위에 보일 일 이름을 title 에 준다(예: 이번 주 장보기 준비). "
            + (AgentExecution.LAST_CHOICE_INTAKE ? PURCHASE_BEFORE_READ : "") + LOGIN_IN_WORK + McpAskTool.REMEMBERED_FOR_DELEGATE
            + (waitSeconds <= 0
                ? "끝날 때까지 기다리지 않고 번호를 바로 돌려받는다. 결과는 일 전체가 끝나면 이 대화의 다음 차례에 하나로 전달된다."
                : "대화에서는 최대 " + waitSeconds + "초까지 일 전체의 결과를 기다려 subtasks 의 output 으로 함께 돌려준다. "
                    + "note 가 있으면 따른다. 그때까지 끝나지 않으면 결과는 일 전체가 끝난 뒤 이 대화의 다음 차례에 하나로 전달된다.");
    }
}
