package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkSubtask;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkSubtaskStatus;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 일의 하위 작업 줄을 모델이 읽을 상태와 다음 행동의 안내로 바꾼다. */
@Component
@RequiredArgsConstructor
public class WorkStates {
    /** 맡긴 실행이 실패했을 때의 다음 방법이다. 다시 맡기기는 한 번이다(multi-task-card 설계 「실패한 하위 작업 다시 하기」). */
    static final String FAILED_NEXT = "까닭을 보고 방법을 고쳐 한 번만 다시 맡기거나 직접 한다. 또 실패하면 못 한 것과 까닭을 사용자에게 말한다. "
        + "브라우저로 열었을 때 사이트가 막아 멈춘 일은 그 사이트를 다시 열거나 다시 맡기지 않는다";
    static final String RUNNING_NOTE = "아직 끝나지 않았다. 결과는 끝나면 이 대화의 다음 차례에 자동으로 전달된다. "
        + "이번 답은 누구에게 무엇을 맡겼는지 한 줄로 끝내고 결과를 짐작해 쓰지 않는다.";
    /** 하위 작업 실행이 붙기를 다시 보는 간격이다. */
    private static final Duration ATTACH_POLL = Duration.ofMillis(100);
    private static final String NEEDS_USER_NOTE = "하위 작업이 waiting_for 에 적힌 것을 기다린다. "
        + "무엇을 기다리고 사용자가 일 카드에서 무엇을 하면 이어지는지 알린다. 끝나면 결과가 이 대화에 따로 온다.";
    private static final String BROWSER_TURN = "브라우저 차례를 기다려요. 사용자가 할 일은 없어요";
    private static final String NO_RESULT_NOTE = "끝난 하위 작업이 없어 결과가 따로 오지 않는다. 무엇을 못 했는지 이 답에서 알린다.";
    private static final String CLOSED_PAYMENT_NEXT = "사용자가 결제를 마쳤거나 그만뒀다고 알리고 닫은 구매는 실패로 끝났어도 다시 하거나 맡기지 않고, 결과에 적은 사실만 전한다. 함께 부탁했고 아직 사지 않은 다른 상품은 그 상품만 맡길 수 있다.";
    /** 결과를 같은 질문 안에서 바로 받았을 때만 붙인다. 구매 등록은 조회와 주문서 준비로 맡긴 것도 쓰므로, 범위를 적어 맡긴 단계가 없을 때만 이어서 맡긴다. */
    private static final String BUY_IN_THIS_QUESTION = " 사용자가 이미 사 달라고 했고 이번 질문에서 purchase_scope 를 적어 맡긴 단계가 하나도 없으면 agent_delegate_steps 의 단계에 purchase_scope 를 적어 구매로 맡긴다. "
        + "조회나 주문서 준비라도 그런 단계가 이미 있으면 새로 맡기지 않고 구매를 다시 부탁해 달라고 한다.";
    /** 구매 범위를 적어 맡겼지만 등록하지 못한 일이다. 비서가 살 수 있는 것처럼 답하지 않게 한다. */
    private static final String PURCHASE_MISSING_NOTE = "구매를 등록하지 못해 이 일은 부탁한 구매 권한 없이 만들어졌다. 한 질문에서는 구매를 한 번만 등록한다. "
        + "사용자가 사 달라고 했으면 이 일로는 비서가 결제하지 못한다고 알리고 구매를 다시 부탁해 달라고 한다. 이번 질문에서 다시 맡기지 않는다.";
    private static final String LATER_NOTE = "결과는 이 대화의 다음 차례에 따로 온다. 결과를 짐작해 쓰지 않는다.";
    /** 맡은 에이전트가 질문 카드를 올렸을 때의 안내다(docs/features/agent/delegated-ask/spec.md 의 DECISION16). */
    private static final String ASKED_NOTE = "맡은 에이전트가 일 카드에 질문을 올렸다. 질문을 되풀이하지 말고, 일 카드에서 고르거나 이 대화에 답하면 이어 간다고 알린다. "
        + "나머지 하위 작업은 계속 돌고 결과는 이 대화에 따로 온다.";
    private static final String TIMED_OUT_NOTE = "이 카드의 선택 기한이 지났다. 새 사용자 구매 요청은 새 일로 바로 맡긴다. 사용자가 옛 카드를 다시 찾겠다고 고르면 그때만 이어 간다.";

    private final WorkViews views;
    private final SubtaskWaits waits;
    private final LiveProperties<DelegationProperties> properties;
    private final Clock clock;


    /** 질문의 상태마다 결과 글 대신 보이는 글이다. */
    static String askLabel(AskState state) {
        return switch (state) {
            case OPEN -> "질문 대기";
            case ANSWERED -> "답을 받아 이어 가는 중";
            case CLOSED -> "끝남";
        };
    }


    public List<WorkSubtask> subtasks(List<WorkLine> lines) {
        return lines.stream().map(this::subtask).toList();
    }


    private WorkSubtask subtask(WorkLine line) {
        var waiting = line.status() == SubtaskStatus.PAUSED ? waits.of(line.subtaskId(), clock.instant()) : null;
        boolean timedOut = waiting != null && waiting.timedOut() && !waiting.human() && !waiting.executing() && line.asking() == null;
        boolean failed = line.status() == SubtaskStatus.FAILED;
        return WorkSubtask.builder().subtaskId(line.subtaskId()).name(line.name()).agentCode(line.agentCode())
            .status(timedOut ? WorkSubtaskStatus.TIMED_OUT : WorkSubtaskStatus.of(line.status())).note(timedOut ? TIMED_OUT_NOTE : null)
            .after(line.after().isEmpty() ? null : line.after()).error(failed ? line.result() : null).output(failed ? null : line.result())
            .ask(line.asking() == null ? null : askLabel(AskState.OPEN)).questions(line.asking())
            .waitingFor(timedOut ? null : waitingFor(List.of(line)).orElse(null)).build();
    }


    /** 멈춘 줄이 무엇을 기다리는지다. 카드에 쓴 글은 맡은 에이전트가 바깥 화면을 보고 쓴 글이라 감싼다. */
    public Optional<String> waitingFor(List<WorkLine> lines) {
        List<String> waiting = lines.stream().flatMap(line -> switch (line.status()) {
            case PAUSED -> waits.waitingOn(line.subtaskId()).stream();
            case BROWSER_WAIT -> Stream.of(BROWSER_TURN);
            default -> Stream.empty();
        }).distinct().toList();
        return waiting.isEmpty() ? Optional.empty() : Optional.of(ExternalData.wrap(String.join(" / ", waiting)));
    }


    /** 하위 작업의 실행이 붙기를 제출 대기 시간까지 기다린 뒤의 줄이다. 줄을 서 있으면 기다리지 않는다. */
    public List<WorkLine> attached(McpCaller caller, Long workId) {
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


    /** 구매 범위를 적어 맡긴 일이 그 범위로 등록되지 않았으면 그 사실이다. 전환 전 방식의 질문은 구매를 등록하지 않으므로 알리지 않는다. */
    public Optional<String> purchaseNote(AgentExecution origin, Long workId, Stream<PurchaseScope> asked) {
        return asked.filter(Objects::nonNull).max(Comparator.naturalOrder())
            .filter(scope -> origin.lastChoice() && views.purchaseMissing(workId, scope)).map(scope -> PURCHASE_MISSING_NOTE);
    }


    /**
     * 기다린 결과의 안내다. 결과를 바로 받았으면 남은 결제를 이어 맡기는 글도 붙인다.
     *
     * @param waited 기다리지 않았으면 null
     */
    public Optional<String> note(Long workId, @Nullable WorkWait waited, List<WorkLine> lines) {
        List<String> notes = new ArrayList<>(noteOf(waited, lines).stream().toList());
        if (waited != null && waited.delivered()) {
            views.remainingPaymentNote(workId).ifPresent(notes::add);
        }
        return notes.isEmpty() ? Optional.empty() : Optional.of(String.join(" ", notes));
    }


    private static Optional<String> noteOf(@Nullable WorkWait waited, List<WorkLine> lines) {
        if (waited == null || !waited.waited()) {
            return Optional.empty();
        }
        boolean succeeded = lines.stream().anyMatch(line -> line.status() == SubtaskStatus.SUCCEEDED);
        if (waited.ended()) {
            String notPressed = WorkResultSource.notPressedNote(lines.stream().anyMatch(WorkLine::purchase));
            List<WorkLine> failed = lines.stream().filter(line -> line.status() == SubtaskStatus.FAILED).toList();
            if (!failed.isEmpty()) {
                return Optional.of(waited.delivered() ? failedNext(failed, notPressed) : LATER_NOTE);
            }
            if (!succeeded) {
                return Optional.of(NO_RESULT_NOTE);
            }
            // 담당이 보고 없이 글로만 멈추면 끝남으로 온다
            return Optional.of(waited.delivered() ? (WorkResultSource.STOPPED_NOTE + notPressed).strip() : LATER_NOTE);
        }
        if (lines.stream().anyMatch(line -> line.asking() != null)) {
            return Optional.of(ASKED_NOTE);
        }
        return Optional.of(waited.needsPerson() ? NEEDS_USER_NOTE : RUNNING_NOTE);
    }


    /** 사용자가 결제를 닫은 구매에는 다시 맡기라는 안내를 주지 않는다. 구매 단추 앞에서 멈춘 까닭으로도 다시 맡기지 않게 먼저 알린다. */
    private static String failedNext(List<WorkLine> failed, String notPressed) {
        if (failed.stream().allMatch(WorkLine::paymentClosed)) {
            return CLOSED_PAYMENT_NEXT;
        }
        String next = WorkResultSource.STOPPED_NOTE + notPressed + "그 밖에는 " + FAILED_NEXT;
        if (failed.stream().anyMatch(WorkLine::purchaseBlocked)) {
            next = WorkResultSource.BLOCKED_PURCHASE.strip() + BUY_IN_THIS_QUESTION + " 다른 까닭으로 실패했으면 " + next;
        }
        return failed.stream().anyMatch(WorkLine::paymentClosed) ? CLOSED_PAYMENT_NEXT + " 나머지 실패는 " + next : next;
    }
}
