package com.bifos.assistant.mcp.tool.delegate.application.support;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkSubtask;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkSubtaskStatus;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
    /** 실패한 맡김의 다음 방법에서 {@code no-retry} 자리에 넣는 문장이다. 결과를 모르는 결제가 섞여 있어 코드가 갖는다. */
    private static final String NO_RETRY_NOTE = "브라우저로 열었을 때 사이트가 막아 멈춘 일은 그 사이트를 다시 열거나 다시 맡기지 않고, 결과를 모르는 결제나 신청도 다시 하거나 맡기지 않는다";
    /** 하위 작업 실행이 붙기를 다시 보는 간격이다. */
    private static final Duration ATTACH_POLL = Duration.ofMillis(100);
    private static final String BROWSER_TURN = "브라우저 차례를 기다려요. 지금 브라우저를 쓰는 일은 agent_status 의 browser_holder 에 있어요";
    private static final String CLOSED_PAYMENT_NEXT = "사용자가 결제를 마쳤거나 그만뒀다고 알리고 닫은 구매는 실패로 끝났어도 다시 하거나 맡기지 않고, 결과에 적은 사실만 전한다. 함께 부탁했고 아직 사지 않은 다른 상품은 그 상품만 맡길 수 있다.";
    /** 결과를 같은 질문 안에서 바로 받았을 때만 붙인다. 구매 등록은 조회와 주문서 준비로 맡긴 것도 쓰므로, 범위를 적어 맡긴 단계가 없을 때만 이어서 맡긴다. */
    private static final String BUY_IN_THIS_QUESTION = " 사용자가 이미 사 달라고 했고 이번 질문에서 purchase_scope 를 적어 맡긴 단계가 하나도 없으면 agent_delegate_steps 의 단계에 purchase_scope 를 적어 구매로 맡긴다. "
        + "조회나 주문서 준비라도 그런 단계가 이미 있거나 맡긴 일의 결과를 전하는 답이거나 다시 시도한 답이면 새로 맡기지 않고 구매를 다시 부탁해 달라고 한다.";
    /** 구매 범위를 적어 맡겼지만 등록하지 못한 일이다. 비서가 살 수 있는 것처럼 답하지 않게 한다. */
    private static final String PURCHASE_MISSING_NOTE = "구매를 등록하지 못해 이 일은 부탁한 구매 권한 없이 만들어졌다. 한 질문에서는 구매를 한 번만 등록하고, 맡긴 일의 결과를 전하는 답이나 다시 시도한 답에서는 등록하지 않는다. "
        + "일은 그대로 돌고, 결제 화면을 사용자에게 넘기면 사용자가 거기서 결제한다. 도는 동안에는 다시 부탁해 달라고 하지 않는다. 사용자가 사 달라고 했는데 결제도 넘기기도 없이 끝났을 때만 구매를 다시 부탁해 달라고 한다. 이번 질문에서 다시 맡기지 않는다.";
    /** 구매 단계를 여럿 맡겼지만 하나만 등록한 일이다. 등록한 단계의 이름을 넣는다. */
    private static final String PURCHASE_PARTLY_MISSING_NOTE = "이 일의 구매 권한은 「%s」 단계에만 등록했다. 한 질문에서는 구매를 한 번만 등록한다. "
        + "나머지 구매 단계로는 비서가 결제하지 못하지만 그 단계도 그대로 돌고, 결제 화면을 사용자에게 넘기면 사용자가 거기서 결제한다. 도는 동안에는 다시 부탁해 달라고 하지 않는다. 결제도 넘기기도 없이 끝난 단계만 따로 다시 부탁해 달라고 한다. 이번 질문에서 다시 맡기지 않는다.";
    private static final String TIMED_OUT_NOTE = "카드의 기한이 지나 멈췄다. 사용자의 다음 행동: 일 카드의 「다시 찾기」를 누르면 이어 가고, 이 대화에 새로 부탁해도 된다. "
        + "이 일을 답할 때는 멈춘 까닭과 이 다음 행동을 함께 적는다. 새 사용자 구매 요청은 새 일로 바로 맡긴다. 사용자가 옛 카드를 다시 찾겠다고 고르면 그때만 이어 간다.";
    /** 카드의 기한이 지났고 결제했는지도 모르는 줄의 안내다. 새로 부탁하면 두 번 결제할 수 있어 {@link #TIMED_OUT_NOTE} 대신 준다. */
    private static final String TIMED_OUT_UNKNOWN_PAYMENT_NOTE = "카드의 기한이 지나 멈췄다. %s 사용자의 다음 행동: 주문 내역에서 이번 결제가 있는지 확인하기. "
        + "이 일을 답할 때는 멈춘 까닭, 결제 결과를 모른다는 것, 이 다음 행동을 함께 적는다. 결과를 알기 전에는 이 구매를 새로 부탁하라고 하지 않고 새 일로 맡기지도 않는다. "
        + "사용자가 내역을 확인한 뒤 이어 가겠다고 하면 일 카드의 「다시 찾기」를 누르게 한다.";
    /** 결제를 할 일로 내려 멈춘 줄의 안내다. 남은 카드나 질문을 마쳐도 저절로 이어 가지 않는다. */
    private static final String DEFERRED_PAYMENT_NOTE = "맡긴 일이 멈췄다. %s 결제됐다거나 안 됐다고 말하지 않는다. 사용자의 다음 행동: 할 일에서 \"지금 하기\" 를 누르면 이어 간다. "
        + "waiting_for 나 questions 가 있으면 일 카드에서 그것부터 마친 뒤 누른다. 이 일을 답할 때는 멈춘 까닭과 이 다음 행동을 함께 적는다. 이 구매를 새로 부탁하라고 하지 않고 새 일로 맡기지도 않는다.";
    /** 사용자가 닫은 결제를 맡은 줄의 안내다. 이 사실이 없으면 비서가 방금 닫은 구매를 따로 진행 중인 구매로 읽는다. 할 일을 닫은 도구의 답과 같은 뜻으로 둔다. */
    private static final String CLOSED_PAYMENT_NOTE = "사용자가 닫은 결제는 이 일의 것이고 더 진행하지 않는다. 이 일이 진행 중으로 보이는 것만으로 구매가 남았다고 하지 않는다. "
        + "함께 부탁한 다른 상품이 있으면 이 일이 이어 갈 수 있다. %s";

    private final WorkViews views;
    private final SubtaskWaits waits;
    private final LiveProperties<DelegationProperties> properties;
    private final Clock clock;
    private final InstructionSets instructions;


    /** 못 한 일의 답에 넣을 셋을 앞에 붙인 실패한 맡김의 다음 방법이다. 앞에 {@link WorkResultSource#stoppedNote} 가 없는 자리에 준다. */
    static String failedNextNote(InstructionSet set) {
        return WorkResultSource.notDoneNote(set) + " " + retryNextNote(set);
    }


    /** 맡긴 실행이 실패했을 때의 다음 방법이다. 다시 맡기기는 한 번이다(multi-task-card 설계 「실패한 하위 작업 다시 하기」). */
    private static String retryNextNote(InstructionSet set) {
        return set.part(InstructionCatalog.DELEGATE_RESULT, "failed", Map.of("no-retry", NO_RETRY_NOTE));
    }


    /** 질문 카드만 보고는 맡긴 일이 어디서 멈췄는지 알 수 없다. 비서의 글이 멈춘 까닭을 한 문장으로 갖게 한다. */
    static String askedNextNote(InstructionSet set) {
        return set.part(InstructionCatalog.DELEGATE_RESULT, "asked-next");
    }


    /** 아직 돌고 있는 맡김의 안내다. */
    static String runningNote(InstructionSet set) {
        return set.part(InstructionCatalog.DELEGATE_RESULT, "running");
    }


    /** 질문의 상태마다 결과 글 대신 보이는 글이다. */
    static String askLabel(AskState state) {
        return switch (state) {
            case OPEN -> "질문 대기";
            case ANSWERED -> "답을 받아 이어 가는 중";
            case CLOSED -> "끝남";
        };
    }


    public List<WorkSubtask> subtasks(List<WorkLine> lines) {
        InstructionSet set = instructions.current();
        return lines.stream().map(line -> subtask(set, line)).toList();
    }


    private WorkSubtask subtask(InstructionSet set, WorkLine line) {
        var waiting = line.status() == SubtaskStatus.PAUSED ? waits.of(line.subtaskId(), clock.instant()) : null;
        boolean timedOut = waiting != null && waiting.timedOut() && !waiting.human() && !waiting.executing() && line.asking() == null;
        boolean failed = line.status() == SubtaskStatus.FAILED;
        return WorkSubtask.builder().subtaskId(line.subtaskId()).name(line.name()).agentCode(line.agentCode())
            .status(timedOut ? WorkSubtaskStatus.TIMED_OUT : WorkSubtaskStatus.of(line.status())).note(nextOf(set, line, waiting, timedOut))
            .after(line.after().isEmpty() ? null : line.after()).error(failed ? line.result() : null).output(failed ? null : line.result())
            .ask(line.asking() == null ? null : askLabel(AskState.OPEN)).questions(line.asking())
            .waitingFor(timedOut ? null : waitingFor(List.of(line)).orElse(null)).build();
    }


    /** 멈춘 까닭과 사용자의 다음 행동이다. 사용자가 할 것이 없는 줄이면 null 이다. */
    private String nextOf(InstructionSet set, WorkLine line, @Nullable SubtaskWaitState waiting, boolean timedOut) {
        Optional<String> deferred = waiting == null ? Optional.empty() : views.paymentDeferred(line.subtaskId());
        if (deferred.isPresent()) {
            return DEFERRED_PAYMENT_NOTE.formatted(deferred.get());
        }
        if (timedOut) {
            return views.unknownPayment(line.subtaskId()).map(TIMED_OUT_UNKNOWN_PAYMENT_NOTE::formatted).orElse(TIMED_OUT_NOTE);
        }
        if (line.asking() != null) {
            return askedNext(set, List.of(line));
        }
        if (waiting != null && waiting.human()) {
            return set.part(InstructionCatalog.DELEGATE_RESULT, "person");
        }
        return line.status().terminal() ? null : views.closedPayment(line.subtaskId()).map(CLOSED_PAYMENT_NOTE::formatted).orElse(null);
    }


    /** 질문한 줄의 다음 행동이다. 그 줄이 로그인이나 승인도 함께 기다리면 둘 다 마쳐야 한다고 알린다. */
    private String askedNext(InstructionSet set, List<WorkLine> lines) {
        boolean waiting = lines.stream().filter(line -> line.asking() != null).anyMatch(line -> !waits.waitingOn(line.subtaskId()).isEmpty());
        return waiting ? set.part(InstructionCatalog.DELEGATE_RESULT, "asked-and-waiting-next") : askedNextNote(set);
    }


    /** 멈춘 줄이 무엇을 기다리는지다. 질문한 줄은 실행이 정리되는 동안에도 준다. 카드에 쓴 글은 맡은 에이전트가 바깥 화면을 보고 쓴 글이라 감싼다. */
    public Optional<String> waitingFor(List<WorkLine> lines) {
        List<String> waiting = lines.stream().flatMap(line -> switch (line.status()) {
            case PAUSED -> waits.waitingOn(line.subtaskId()).stream();
            case RUNNING -> line.asking() == null ? Stream.empty() : waits.waitingOn(line.subtaskId()).stream();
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
        List<PurchaseScope> scopes = asked.filter(Objects::nonNull).toList();
        if (scopes.isEmpty() || !origin.lastChoice()) {
            return Optional.empty();
        }
        if (views.purchaseMissing(workId, Collections.max(scopes))) {
            return Optional.of(PURCHASE_MISSING_NOTE);
        }
        List<String> registered = views.purchaseSteps(workId);
        return scopes.stream().filter(PurchaseScope::orders).count() > registered.size()
            ? Optional.of(PURCHASE_PARTLY_MISSING_NOTE.formatted(String.join(", ", registered))) : Optional.empty();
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


    private Optional<String> noteOf(@Nullable WorkWait waited, List<WorkLine> lines) {
        if (waited == null || !waited.waited()) {
            return Optional.empty();
        }
        boolean succeeded = lines.stream().anyMatch(line -> line.status() == SubtaskStatus.SUCCEEDED);
        InstructionSet set = instructions.current();
        if (waited.ended()) {
            String notPressed = WorkResultSource.notPressedNote(lines.stream().anyMatch(WorkLine::purchase));
            List<WorkLine> failed = lines.stream().filter(line -> line.status() == SubtaskStatus.FAILED).toList();
            if (!failed.isEmpty()) {
                return Optional.of(waited.delivered() ? failedNext(set, failed, notPressed) : set.part(InstructionCatalog.DELEGATE_RESULT, "later"));
            }
            if (!succeeded) {
                return Optional.of(set.part(InstructionCatalog.DELEGATE_RESULT, "no-result"));
            }
            // 담당이 보고 없이 글로만 멈추면 끝남으로 온다
            return Optional.of(waited.delivered() ? (WorkResultSource.stoppedNote(set) + " " + notPressed).strip()
                : set.part(InstructionCatalog.DELEGATE_RESULT, "later"));
        }
        if (lines.stream().anyMatch(line -> line.asking() != null)) {
            return Optional.of(set.part(InstructionCatalog.DELEGATE_RESULT, "asked", Map.of("next", askedNext(set, lines))));
        }
        return Optional.of(waited.needsPerson() ? set.part(InstructionCatalog.DELEGATE_RESULT, "needs-user") : runningNote(set));
    }


    /** 사용자가 결제를 닫은 구매에는 다시 맡기라는 안내를 주지 않는다. 구매 단추 앞에서 멈춘 까닭으로도 다시 맡기지 않게 먼저 알린다. */
    private static String failedNext(InstructionSet set, List<WorkLine> failed, String notPressed) {
        if (failed.stream().allMatch(WorkLine::paymentClosed)) {
            return CLOSED_PAYMENT_NEXT;
        }
        String next = set.part(InstructionCatalog.DELEGATE_RESULT, "failed-after-stopped",
            Map.of("stopped", WorkResultSource.stoppedNote(set), "purchase", notPressed, "next", retryNextNote(set)));
        if (failed.stream().anyMatch(WorkLine::purchaseBlocked)) {
            next = WorkResultSource.BLOCKED_PURCHASE.strip() + BUY_IN_THIS_QUESTION + " 다른 까닭으로 실패했으면 " + next;
        }
        return failed.stream().anyMatch(WorkLine::paymentClosed) ? CLOSED_PAYMENT_NEXT + " 나머지 실패는 " + next : next;
    }
}
