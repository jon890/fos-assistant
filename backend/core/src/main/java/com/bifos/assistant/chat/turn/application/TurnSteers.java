package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.domain.TurnRunRef;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.turn.application.dto.CardFact;
import com.bifos.assistant.chat.turn.application.dto.SteerSettlement;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.TurnSteerLedger;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * turn 하나에서 끼운 사용자 글(steer)의 수명을 갖는다(ADR-20261116 / run-steer). 끼울 수 있는지, 끼우기와 turn 끝 정리를 차례로 돌리는 잠금, run 마다의
 * 결과, 끝난 방식에 따른 정리 판단과 실패한 정리의 재시도가 모두 여기 있다.
 *
 * <p>부르는 쪽은 사건만 알린다. turn 을 돌리는 쪽은 {@link #turnStarted}, {@link #awaitEarlyJudgments}, {@link #runEnded},
 * {@link #nextRunStarting}, {@link #turnEnded} 를, 글을 끼우는 쪽은 {@link #steer} 를, 실행 줄만 남은 turn 을 닫는 쪽은 {@link #settleRecovered} 를 부른다. 잠금과 정리 순서는 밖으로 나가지 않는다.
 * 말풍선 행과 대기 줄의 저장은 {@link TurnSteerLedger} 가 한다. turn 마다의 상태는 {@link TurnHandle} 의 steer 칸에 두고 여기서만 고친다.
 *
 * <p>정리 규칙은 이렇다. 끼우기는 turn 의 첫 run 만 받는다. 같은 turn 에서 run 을 하나 더 열면 그 전에 받기를 닫고, turn 끝의 정리는 첫 run 의 결과만 본다.
 * 말풍선은 실행 번호로만 묶여 두 run 의 글을 나눠 정리하지 못하기 때문이다. 받기를 닫은 뒤의 끼우기는 거절과 같이 대기열로 간다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnSteers {

    private final TurnCancellation turns;
    private final AgentRuntimes runtimes;
    private final TurnSteerLedger rows;

    /**
     * 정리하다 실패한 실행과 그 끝난 방식이다. 대화 번호마다 둔다. {@link #retryFailed} 가 그 실행만 같은 방식으로 다시 정리한다.
     *
     * <p>「전달됨」 말풍선만 보고 다시 정리하면 완료로 정리해 「전달됨」 으로 남긴 말풍선까지 되돌려, 이미 따른 지시가 다시 실행될 수 있다.
     * 메모리에만 둔다. 서버가 다시 뜨면 잊고, 그 말풍선은 「전달됨」 으로 남는다.
     */
    private final Map<Long, Map<Long, SteerSettlement>> unsettled = new ConcurrentHashMap<>();

    /** 끼우기 결과를 저장하지 못해 「끼우는 중」 글이 남았을 수 있는 대화다. {@link #retryFailed} 가 받았는지 모르는 글로 정리한다. */
    private final Set<Long> staleSteering = ConcurrentHashMap.newKeySet();


    /** turn 이 실행 줄을 만들었다. 이 실행 번호로 끼운 글을 묶고 turn 끝에 정리한다. */
    public void turnStarted(TurnHandle handle, Long executionId) {
        handle.steerRuns.clear();
        handle.runningTools.clear();
        handle.steerRoot = executionId;
        handle.rootReady.complete(executionId);
    }


    /**
     * 실행 번호가 생기기 전에 온 글의 판단을 기다린다. 중지 요청이 오면 바로 돌아온다. 화면이 실행 번호를 받아야 중지 단추를 누를 수 있으므로 시작 사건을 낸 뒤,
     * 제출 전 취소를 확인하기 전에 부른다.
     */
    public void awaitEarlyJudgments(TurnHandle handle) {
        // 번호를 읽고 판단을 등록하는 쪽과 같은 잠금에서 기다릴 글을 확정한다. 저장과 판단은 잠금 밖에서 한다.
        CompletableFuture<Void> judgments;
        synchronized (handle.steerLock) {
            if (handle.earlyJudgments.isEmpty()) {
                return;
            }
            judgments = CompletableFuture.allOf(handle.earlyJudgments.toArray(CompletableFuture[]::new));
        }
        CompletableFuture.anyOf(handle.stopRequested, judgments).join();
    }


    /**
     * 도는 run 의 사건을 보고 지금 실행 중인 도구를 적는다. 짝을 알 수 없는 끝 사건, 답 글, run 의 끝이 오면 모두 비운다. 놓친 끝 사건 때문에 도구가 도는 것으로
     * 남지 않게 한다. 사건을 읽는 스레드를 막지 않게 {@code steerLock} 을 잡지 않는다.
     */
    public void observed(TurnHandle handle, RunEvent event) {
        RunEventKind kind = event.kind();
        if (kind == RunEventKind.TOOL_STARTED && event.toolCallId() != null) {
            handle.runningTools.add(event.toolCallId());
        } else if (kind == RunEventKind.TOOL_COMPLETED) {
            if (event.toolCallId() == null || !handle.runningTools.remove(event.toolCallId())) {
                handle.runningTools.clear();
            }
        } else if (kind == RunEventKind.MESSAGE_DELTA || kind.terminal()) {
            handle.runningTools.clear();
        }
    }


    /** 사건 스트림이 닫혔거나 끊겼다. 이 뒤로는 도구가 도는지 알 수 없다. */
    public void observationEnded(TurnHandle handle) {
        handle.runningTools.clear();
    }


    /** 이 turn 의 run 하나가 결과를 냈다. */
    public void runEnded(TurnHandle handle, RunResult result) {
        handle.steerRuns.add(result);
    }


    /** 같은 turn 에서 run 을 하나 더 연다(빈 답 다시 묻기). 받기를 닫는다. 도는 끼우기가 끝난 뒤에 돌아온다. */
    public void nextRunStarting(TurnHandle handle) {
        synchronized (handle.steerLock) {
            handle.steerClosed = true;
        }
    }


    /**
     * turn 이 끝났다. 「전달됨」 말풍선을 끝난 방식대로 정리한다. 대화 잠금을 풀기 전에 부른다. 실행 줄을 만들기 전에 끝난 turn 은 끼운 글이 없어 아무것도 하지
     * 않는다. 같은 turn 으로 대기 글을 다시 읽어 시도할 수 있으므로, 실행 번호를 기다리는 글은 여기서 풀지 않고 {@link TurnCancellation#close} 가 푼다.
     * 정리의 실패가 turn 의 원래 예외를 가리지 않게 예외를 올리지 않는다.
     */
    public void turnEnded(TurnHandle handle, Long conversationId) {
        Long root = handle.steerRoot;
        if (root == null) {
            return;
        }
        List<CardFact> undelivered = List.of();
        synchronized (handle.steerLock) {
            // 알리는 중인 카드 사실이 먼저 적히고, 이 뒤에 온 것은 받을 실행이 없는 것으로 본다
            handle.steerRoot = null;
            try {
                SteerSettlement ended = settlementOf(handle, turns.isStopConfirmed(handle));
                List<CardFact> returned = new ArrayList<>();
                SteerSettlement ofUser = withoutCardFacts(ended, handle.cardFacts, returned);
                undelivered = handle.cardFacts.stream()
                    .filter(fact -> fact.outcome() == SteerOutcome.REJECTED || returned.contains(fact)).toList();
                handle.cardFacts.clear();
                settle(root, conversationId, ofUser);
            } catch (RuntimeException ex) {
                log.warn("steer 말풍선을 정리하지 못했다 conversationId={}", conversationId, ex);
            }
        }
        reportUndelivered(handle, undelivered.stream().map(CardFact::undelivered).toList());
    }


    /**
     * 사용자가 카드에서 한 일을 그 카드를 띄운 도는 답에 알린다(mid-turn-message 설계 「카드에서 그만둔 일 알리기」). 말풍선과 대기 줄은 만들지 않는다.
     *
     * <p>도구가 실행 중인 것이 확인될 때만 보낸다. 도구가 끝난 뒤 다음 모델 호출에 들어가는 것은 그때뿐이다. 모델이 생각하거나 글을 쓰는 중에 넣은 글은 Hermes 가
     * 받았다고 답하고도 원래 답을 지우거나 다음 run 에 넣는다(hermes/docs/contract/runs-api.md 「넣지 못한 글의 실측」). 그 밖의 때와 모르는 때는 거절과 같이 다룬다.
     *
     * <p>{@code undelivered} 는 모델이 이 글을 받지 못한 것이 확실할 때만 한 번 부른다. 보내지 않았거나, 런타임이 거절했거나 돌려줬거나, 받을 실행이 이미 끝난
     * 때다. 받았는지 모르면 부르지 않는다. 부르면 같은 일에 답이 두 번 나올 수 있다. 사용자가 멈춘 turn 도 부르지 않는다.
     *
     * <p>중지를 요청만 한 turn 에는 보내지 않는다. 멈춘 turn 인지는 여기서 정하지 않고 닫힐 때 정한다({@link #reportUndelivered}).
     *
     * @param handle 카드를 닫기 전에 {@link #answering} 으로 얻은 turn. 그 사이 닫혔어도 멈춰서 닫혔는지 읽는다
     * @param rootExecutionId 그 카드를 띄운 답의 루트 실행
     * @param text 서버가 정한 한 줄 글. 외부에서 읽은 글을 넣지 않는다. 원래 요청과 같은 사용자 권한으로 들어간다
     */
    public void tellCardFact(TurnHandle handle, Long rootExecutionId, String text, Runnable undelivered) {
        synchronized (handle.steerLock) {
            if (Objects.equals(handle.steerRoot, rootExecutionId)) {
                handle.cardFacts.add(new CardFact(text, sendCardFact(handle, text), undelivered));
                return;
            }
        }
        reportUndelivered(handle, List.of(undelivered));
    }


    private SteerOutcome sendCardFact(TurnHandle handle, String text) {
        if (handle.cancelled().get() || !steerable(handle) || handle.runningTools.isEmpty()) {
            return SteerOutcome.REJECTED;
        }
        TurnRunRef run = handle.getRootRun();
        try {
            return runtimes.of(run.getTarget()).steer(run.getTarget(), run.getRunId(), text);
        } catch (RuntimeException ex) {
            // 보내기 전에 실패했다(profile key 를 읽지 못함 등)
            log.warn("카드에서 한 일을 도는 답에 보내지 못했다 conversationId={}", handle.conversationId, ex);
            return SteerOutcome.REJECTED;
        }
    }


    /**
     * 돌아온 글에서 카드 사실의 줄을 뺀다. 런타임은 넣지 못한 글을 줄바꿈으로 이어 돌려주므로, 그대로 두면 사용자 말풍선의 글과 맞지 않아 이미 넣은 글까지 다음
     * 차례로 다시 간다.
     *
     * @param returned 돌아온 카드 사실을 여기에 더한다
     */
    private static SteerSettlement withoutCardFacts(SteerSettlement ended, List<CardFact> facts, List<CardFact> returned) {
        if (ended.pendingSteer() == null || facts.isEmpty()) {
            return ended;
        }
        List<String> lines = new ArrayList<>(ended.pendingSteer().lines().toList());
        facts.stream().filter(fact -> fact.outcome() != SteerOutcome.REJECTED && lines.remove(fact.text())).forEach(returned::add);
        if (returned.isEmpty()) {
            return ended;
        }
        String rest = String.join("\n", lines);
        return new SteerSettlement(ended.kind(), rest.isBlank() ? null : rest);
    }


    /**
     * 전하지 못한 카드 사실을 turn 이 닫힐 때 한 번 알린다. 중지로 닫혔으면 알리지 않는다. 이미 닫혔으면 그때 정해진 값으로 바로 정한다.
     *
     * <p>닫히기 전에는 중지가 실패하거나 뒤늦게 확정될 수 있어 멈춘 답인지 알 수 없다. 그래서 판단하는 자리를 여기 하나로 둔다.
     */
    private static void reportUndelivered(TurnHandle handle, List<Runnable> undelivered) {
        if (undelivered.isEmpty()) {
            return;
        }
        handle.closedStopped.thenAccept(stopped -> {
            if (!stopped) {
                undelivered.forEach(report -> runUndelivered(report, handle.conversationId));
            }
        });
    }


    private static void runUndelivered(Runnable undelivered, Long conversationId) {
        try {
            undelivered.run();
        } catch (RuntimeException ex) {
            log.warn("전하지 못한 카드 사실을 이어 가지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 이 프로세스가 돌리지 않은 turn 의 루트 실행 줄이 닫혔다(재시작 정리, 잃은 run 의 회수). 그 결과로 말풍선을 정리한다. 예외를 올리지 않는다.
     *
     * @param result 읽은 결과. 결과 없이 실패로 닫았으면 null 이다
     */
    public void settleRecovered(Long rootExecutionId, Long conversationId, RunResult result) {
        settle(rootExecutionId, conversationId, ofSingleRun(result, false));
    }


    /**
     * 그 대화에서 지금 끼운 글을 받는 turn 의 루트 실행이다. 사람이 보낸 질문, 대기 글, 다시 시도, 위임 결과, 로그인 뒤 이어 가는 turn 이고 루트 run 이 있고
     * 아직 받기를 닫지 않았다. 없으면 빈 값이다.
     */
    public Optional<Long> acceptingRoot(Long conversationId) {
        return turns.findByConversation(conversationId).filter(TurnSteers::steerable).map(TurnHandle::getExecutionId);
    }


    /** 전날 요약 중이면 실행 번호를 기다릴 글을 그 turn 에 등록한다. */
    public Optional<JudgmentTarget> judgmentTarget(Long conversationId) {
        return turns.findByConversation(conversationId).filter(TurnSteers::judgeable)
            .map(handle -> {
                synchronized (handle.steerLock) {
                    Long root = handle.getExecutionId();
                    if (root != null) {
                        return new JudgmentTarget(root, handle.getRootRun() == null, null, null);
                    }
                    CompletableFuture<Void> judged = new CompletableFuture<>();
                    handle.earlyJudgments.add(judged);
                    return new JudgmentTarget(null, true, handle.rootReady, judged);
                }
            });
    }


    /** 그 루트 실행의 turn 이 지금 그 대화에서 돌고 아직 받기를 닫지 않았다. turn 의 종류는 보지 않는다. */
    public boolean isOpen(Long conversationId, Long rootExecutionId) {
        return liveTurn(conversationId, rootExecutionId).filter(handle -> !handle.steerClosed).isPresent();
    }


    /** 아직 닫히지 않은 그 루트 실행의 turn 이다. {@link #isOpen} 과 달리 받기를 닫은 뒤에도 준다. */
    public Optional<TurnHandle> answering(Long conversationId, Long rootExecutionId) {
        return liveTurn(conversationId, rootExecutionId);
    }


    /** 그 루트 실행의 turn 이 이미 중지를 요청받았다. 아직 닫히지 않은 turn 에서만 참이다. */
    public boolean stopRequested(Long rootExecutionId) {
        return turns.isCancelled(rootExecutionId);
    }


    /**
     * 그 루트 실행의 turn 이 아직 받기를 닫지 않았으면 {@code open} 을, 끝났거나 닫았으면 {@code ended} 를 돌려 그 값을 준다. {@code open} 은 turn 끝의
     * 정리와 겹치지 않는다. 그 안에서 대기 줄에 적은 표시는 정리가 반드시 본다. {@code open} 안에서 {@link #steer} 를 부르지 않는다.
     */
    public <T> T whileOpen(Long conversationId, Long rootExecutionId, Supplier<T> open, Supplier<T> ended) {
        Optional<TurnHandle> live = liveTurn(conversationId, rootExecutionId);
        if (live.isEmpty()) {
            return ended.get();
        }
        TurnHandle handle = live.get();
        synchronized (handle.steerLock) {
            return handle.steerClosed ? ended.get() : open.get();
        }
    }


    /**
     * 더한 대기 글을 도는 turn 의 루트 run 에 끼워 넣는다. 「끼우는 중」 표시가 이미 붙은 글이다. 결과마다 {@link TurnSteerLedger} 가 저장하고 사건을 낸다.
     *
     * <p>turn 이 그 사이 바뀌었거나 받기를 닫았으면 런타임을 부르지 않고 거절과 같이 대기열로 둔다. {@code expectedRoot} 가 있으면 그 루트 실행의 turn 일 때만
     * 보낸다. 판단이 늦게 끝나도 나중에 연 turn 에 글을 넣지 않는다(mid-turn-message 설계 「판단 결과를 보내기」).
     *
     * <p>런타임 호출은 트랜잭션과 대화 줄 잠금 밖에서, turn 끝의 정리와 같은 잠금 안에서 한다. 응답을 기다리는 동안 turn 이 끝나도 받은 말풍선이 정리에서
     * 빠지지 않는다.
     */
    public void steer(Conversation conversation, Long pendingId, String text, Long userId, Long expectedRoot) {
        Optional<TurnHandle> found = turns.findByConversation(conversation.id())
            .filter(TurnSteers::steerable)
            .filter(handle -> expectedRoot == null || expectedRoot.equals(handle.getExecutionId()));
        if (found.isEmpty()) {
            rows.reject(conversation, pendingId);
            return;
        }
        TurnHandle handle = found.get();
        synchronized (handle.steerLock) {
            if (handle.steerClosed) {
                rows.reject(conversation, pendingId);
                return;
            }
            TurnRunRef run = handle.getRootRun();
            Long executionId = handle.getExecutionId();
            SteerOutcome outcome;
            try {
                outcome = runtimes.of(run.getTarget()).steer(run.getTarget(), run.getRunId(), text);
            } catch (RuntimeException ex) {
                // 보내기 전에 실패했다(profile key 를 읽지 못함 등). 「끼우는 중」 이 남으면 그 대화의 다음 turn 이 막힌다.
                log.warn("끼우기를 보내지 못해 대기열로 둔다 conversationId={}", conversation.id(), ex);
                rows.reject(conversation, pendingId);
                return;
            }
            try {
                switch (outcome) {
                    case ACCEPTED -> rows.accept(conversation, pendingId, text, userId, executionId, childOf(handle, conversation));
                    case REJECTED -> rows.reject(conversation, pendingId);
                    case UNKNOWN -> rows.unknown(conversation, pendingId, text, userId, executionId);
                }
            } catch (RuntimeException ex) {
                // 저장이 실패하면 「끼우는 중」 이 남아 그 대화의 다음 turn 이 막힌다. 받았는지 모르는 글로 정리를 다시 해 보고,
                // 그마저 실패하면 retryFailed 가 정리하게 적어 둔다.
                log.warn("끼우기 결과를 저장하지 못했다 conversationId={} outcome={}", conversation.id(), outcome, ex);
                recoverAfterSaveFailure(conversation, pendingId, text, userId, executionId, outcome);
            }
        }
    }


    /**
     * 실패한 정리가 있으면 그 실행만 처음 끝난 방식대로 다시 정리하고, 저장하지 못해 남은 「끼우는 중」 글을 받았는지 모르는 글로 정리한다. 다음 turn 을 정하기 전에
     * 부른다.
     */
    public void retryFailed(Long conversationId) {
        Map<Long, SteerSettlement> failed = unsettled.remove(conversationId);
        if (failed != null) {
            failed.forEach((executionId, settlement) -> settle(executionId, conversationId, settlement));
        }
        if (staleSteering.remove(conversationId)) {
            try {
                rows.resolveStaleSteering(conversationId);
            } catch (RuntimeException ex) {
                staleSteering.add(conversationId);
                throw ex;
            }
        }
    }


    /**
     * 끝난 turn 의 말풍선을 정리한다. 이 프로세스에 그 실행의 turn 표시가 있으면 잠금 안에서 받기를 먼저 닫는다. 도는 끼우기가 먼저 끝나고, 그 뒤 온 끼우기는
     * 거절로 처리된다. 저장이 실패하면 예외를 올리지 않고 {@link #unsettled} 에 적는다.
     */
    private void settle(Long rootExecutionId, Long conversationId, SteerSettlement settlement) {
        if (rootExecutionId == null || conversationId == null) {
            return;
        }
        TurnHandle handle = turns.find(rootExecutionId).orElse(null);
        if (handle == null) {
            settleRows(rootExecutionId, conversationId, settlement);
            return;
        }
        synchronized (handle.steerLock) {
            handle.steerClosed = true;
            settleRows(rootExecutionId, conversationId, settlement);
        }
    }


    private void settleRows(Long rootExecutionId, Long conversationId, SteerSettlement settlement) {
        try {
            rows.settle(rootExecutionId, conversationId, settlement);
        } catch (RuntimeException ex) {
            log.warn("steer 말풍선을 정리하지 못했다 conversationId={} executionId={}", conversationId, rootExecutionId, ex);
            unsettled.computeIfAbsent(conversationId, key -> new ConcurrentHashMap<>()).put(rootExecutionId, settlement);
        }
    }


    /**
     * turn 이 끝난 방식이다. run 을 하나 더 열어 받기를 닫은 turn 은 끝난 방식과 상관없이 첫 run 의 결과로 정한다. 다시 묻는 run 에는 끼우지 않았다(answer-quality
     * DECISION47). 그 밖에는 마지막 결과로 정한다.
     */
    private static SteerSettlement settlementOf(TurnHandle handle, boolean stopConfirmed) {
        List<RunResult> runs = List.copyOf(handle.steerRuns);
        if (handle.steerClosed && !runs.isEmpty()) {
            RunResult first = runs.getFirst();
            return first.pendingSteerKnown() ? SteerSettlement.completed(first.pendingSteer()) : SteerSettlement.unknown();
        }
        RunResult last = runs.isEmpty() ? null : runs.getLast();
        if (last == null) {
            // 결과를 읽지 못했다. 중지를 확인했으면 중지로, 아니면 모르는 것으로 본다
            return stopConfirmed ? SteerSettlement.stopped(null) : SteerSettlement.unknown();
        }
        return ofSingleRun(last, stopConfirmed);
    }


    /**
     * run 하나의 결과로 정한 끝난 방식이다. 넘어간 글이 있었는지 모르면 중지 여부와 관계없이 「전달됐는지 확인 못 함」 이다(docs/features/platform/hermes-upgrade/spec.md
     * DECISION16).
     */
    private static SteerSettlement ofSingleRun(RunResult result, boolean stopConfirmed) {
        if (result == null || !result.pendingSteerKnown()) {
            return SteerSettlement.unknown();
        }
        if (stopConfirmed || result.outcome() == RunOutcome.CANCELLED) {
            return SteerSettlement.stopped(result.pendingSteer());
        }
        return SteerSettlement.completed(result.pendingSteer());
    }


    /**
     * 끼우기 결과를 저장하지 못했을 때 「끼우는 중」 을 남기지 않는다. 거절이면 표시만 다시 지워 보고, 받음과 모름이면 받았는지 모르는 글로
     * 정리한다(같은 지시를 두 번 보내지 않는다). 그마저 실패하면 적어 두고 {@link #retryFailed} 가 정리한다.
     */
    private void recoverAfterSaveFailure(
        Conversation conversation, Long pendingId, String text, Long userId, Long executionId, SteerOutcome outcome) {
        try {
            if (outcome == SteerOutcome.REJECTED) {
                rows.reject(conversation, pendingId);
            } else {
                rows.unknown(conversation, pendingId, text, userId, executionId);
            }
        } catch (RuntimeException ex) {
            log.warn("끼우기 결과 정리도 실패해 다음 차례에 다시 정리한다 conversationId={}", conversation.id(), ex);
            staleSteering.add(conversation.id());
        }
    }


    private Optional<TurnHandle> liveTurn(Long conversationId, Long rootExecutionId) {
        return turns.findByConversation(conversationId).filter(handle -> Objects.equals(handle.getExecutionId(), rootExecutionId));
    }


    private static boolean steerable(TurnHandle handle) {
        return judgeable(handle) && handle.getExecutionId() != null && handle.getRootRun() != null;
    }


    private static boolean judgeable(TurnHandle handle) {
        TurnIntent intent = handle.getIntent();
        boolean kind = intent instanceof TurnIntent.Fresh
            || intent instanceof TurnIntent.RetryQuestion
            || intent instanceof TurnIntent.DelegationResults
            || intent instanceof TurnIntent.LoginContinuation;
        return kind && !handle.steerClosed;
    }


    /** 받은 순간 도는 자식의 종류다. 말풍선이 자식 안내를 붙일지 정한다. */
    private SteerChild childOf(TurnHandle handle, Conversation conversation) {
        if (handle.getOpenSubagents().get() > 0) {
            return SteerChild.SUBAGENT;
        }
        return rows.delegationRunning(conversation.id()) ? SteerChild.DELEGATION : null;
    }
}
