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
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 일의 하위 작업 줄을 모델이 읽을 상태와 다음 행동의 안내로 바꾼다. */
@Component
@RequiredArgsConstructor
public class WorkStates {
    /** 하위 작업 실행이 붙기를 다시 보는 간격이다. */
    private static final Duration ATTACH_POLL = Duration.ofMillis(100);
    private static final String BROWSER_TURN = "브라우저 차례를 기다려요. 사용자가 할 일은 없어요";
    private static final String CLOSED_PAYMENT_NEXT = "사용자가 결제를 마쳤거나 그만뒀다고 알리고 닫은 구매는 실패로 끝났어도 다시 하거나 맡기지 않고, 결과에 적은 사실만 전한다. 함께 부탁했고 아직 사지 않은 다른 상품은 그 상품만 맡길 수 있다.";
    private static final String TIMED_OUT_NOTE = "이 카드의 선택 기한이 지났다. 새 사용자 구매 요청은 새 일로 바로 맡긴다. 사용자가 옛 카드를 다시 찾겠다고 고르면 그때만 이어 간다.";

    private final WorkViews views;
    private final SubtaskWaits waits;
    private final LiveProperties<DelegationProperties> properties;
    private final Clock clock;
    private final InstructionSets instructions;


    /** 맡긴 실행이 실패했을 때의 다음 방법이다. 다시 맡기기는 한 번이다(multi-task-card 설계 「실패한 하위 작업 다시 하기」). */
    static String failedNextNote(InstructionSet set) {
        return set.part(InstructionCatalog.DELEGATE_RESULT, "failed");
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
            return Optional.of(set.part(InstructionCatalog.DELEGATE_RESULT, "asked"));
        }
        return Optional.of(waited.needsPerson() ? set.part(InstructionCatalog.DELEGATE_RESULT, "needs-user") : runningNote(set));
    }


    /** 사용자가 결제를 닫은 구매에는 다시 맡기라는 안내를 주지 않는다. 구매 단추 앞에서 멈춘 까닭으로도 다시 맡기지 않게 먼저 알린다. */
    private static String failedNext(InstructionSet set, List<WorkLine> failed, String notPressed) {
        if (failed.stream().allMatch(WorkLine::paymentClosed)) {
            return CLOSED_PAYMENT_NEXT;
        }
        String next = set.part(InstructionCatalog.DELEGATE_RESULT, "failed-after-stopped",
            Map.of("stopped", WorkResultSource.stoppedNote(set), "purchase", notPressed, "next", failedNextNote(set)));
        if (failed.stream().anyMatch(WorkLine::purchaseBlocked)) {
            next = WorkResultSource.BLOCKED_PURCHASE_NOTE.strip() + " 다른 까닭으로 실패했으면 " + next;
        }
        return failed.stream().anyMatch(WorkLine::paymentClosed) ? CLOSED_PAYMENT_NEXT + " 나머지 실패는 " + next : next;
    }
}
