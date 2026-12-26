package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 도는 문항이 어느 차례에서 무엇을 하는지 적는다. 차례를 시작할 때와 하던 일이 바뀔 때만 {@code save} 를 부르고, 같은 일을 기다리는 동안에는 부르지 않는다.
 * 닫은 모양은 문항 결과와 함께 저장하므로 {@link #close} 는 {@code save} 를 부르지 않는다.
 */
public final class EvalTurnLog {

    private final Clock clock;
    private final Consumer<List<TurnTrace>> save;
    private final List<TurnTrace> turns = new ArrayList<>();
    /** 마지막 차례가 끝난 시각이다. 판정하고 비우는 시간을 차례의 시간에 넣지 않게 따로 적는다. */
    private Instant answeredAt;


    public EvalTurnLog(Clock clock, Consumer<List<TurnTrace>> save) {
        this.clock = clock;
        this.save = save;
    }


    /** 앞 차례를 마친 것으로 닫고 다음 차례를 준비부터 시작한다. */
    public void start() {
        Instant now = clock.instant();
        if (!turns.isEmpty()) {
            replaceLast(EvalTurnState.DONE, turns.getLast().step(), now);
        }
        turns.add(new TurnTrace(turns.size() + 1, now, null, EvalTurnState.RUNNING, EvalTurnStep.PREPARE));
        save.accept(List.copyOf(turns));
    }


    /** 지금 차례가 하는 일을 적는다. 시작한 차례가 없거나 하던 일이 그대로면 아무것도 하지 않는다. */
    public void step(EvalTurnStep step) {
        if (turns.isEmpty() || turns.getLast().step() == step) {
            return;
        }
        replaceLast(EvalTurnState.RUNNING, step, null);
        save.accept(List.copyOf(turns));
    }


    /** 차례의 시간을 여기까지로 센다. 처음 부른 때만 적는다. */
    public void answered() {
        answeredAt = answeredAt == null ? clock.instant() : answeredAt;
    }


    /** 판정까지 갔지만 그 판정을 쓰지 않는 문항이다. 답이 기대와 달랐다고 읽히지 않게 답을 받던 자리로 되돌린다. */
    public void discardJudgement() {
        if (!turns.isEmpty() && turns.getLast().step() == EvalTurnStep.JUDGE) {
            replaceLast(EvalTurnState.RUNNING, EvalTurnStep.ANSWER, null);
        }
    }


    /** 마지막 차례를 문항 결과에 맞게 닫은 모양이다. 통과했거나 건너뛴 문항에는 멈춘 차례가 없다. */
    public List<TurnTrace> close(EvalItemStatus status) {
        answered();
        if (!turns.isEmpty()) {
            boolean stopped = status != EvalItemStatus.PASSED && status != EvalItemStatus.SKIPPED;
            replaceLast(stopped ? EvalTurnState.STOPPED : EvalTurnState.DONE, turns.getLast().step(), answeredAt);
        }
        return List.copyOf(turns);
    }


    private void replaceLast(EvalTurnState state, EvalTurnStep step, Instant endedAt) {
        TurnTrace last = turns.removeLast();
        Long elapsedMs = endedAt == null ? null : Duration.between(last.startedAt(), endedAt).toMillis();
        turns.add(new TurnTrace(last.index(), last.startedAt(), elapsedMs, state, step));
    }
}
