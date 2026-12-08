package com.bifos.assistant.usage.responsetime.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;

/**
 * 맡긴 결과 하나가 사용자에게 어떻게 되었는가다(응답 시간 추이 스펙 DECISION10, DECISION22, DECISION35).
 *
 * @param status 전해짐, 전해지지 않고 닫힘, 아직 기다림
 * @param at 전해졌거나 닫힌 시각. 기다리면 null 이다
 */
public record ResultState(Status status, Instant at) {

    /** 결과가 루트 turn 이 끝난 뒤 이만큼 지나도 전해지지 않으면 닫힌 것으로 본다. 자동 전달의 기한과 같다. */
    public static final Duration HORIZON = Duration.ofHours(24);


    public enum Status {
        DELIVERED,
        CLOSED,
        PENDING
    }


    public static ResultState delivered(Instant at) {
        return new ResultState(Status.DELIVERED, at);
    }


    public static ResultState closed(Instant at) {
        return new ResultState(Status.CLOSED, at);
    }


    public static ResultState pending() {
        return new ResultState(Status.PENDING, null);
    }


    /**
     * 전달 표시만 있고 실제 전달을 찾지 못한 결과다. 루트가 답하기 전에 표시됐으면 그 turn 안에서 다룬 결과(도구 응답으로 돌려준 실패 등)라 답 저장 때
     * 전해진 것으로 본다. 그 뒤면 전달 없이 닫힌 것이다.
     */
    public static ResultState markedOnly(Instant markedAt, Instant answeredAt) {
        return !markedAt.isAfter(answeredAt) ? delivered(answeredAt) : closed(markedAt);
    }


    /**
     * 결과들로 루트 turn 이 언제 어떻게 끝났는지 정한다. 기한까지 전해지지 않은 결과는 뒤늦게 전해졌어도 기한 시각에 닫힌다. 닫힌 결과가 하나라도 있으면 다른 결과를 기다리지 않고 가장
     * 먼저 닫힌 때에 중지로 정한다(스펙 DECISION35). 그 turn 은 그때 이미 완료가 될 수 없다. 닫힌 결과가 없고 기다리는 결과가 있으면 아직 정하지 않는다
     * (null). 모두 전해졌으면 성공이고, 끝난 시각은 답 저장 시각과 결과 시각 가운데 늦은 것이다.
     *
     * @param answeredAt 루트가 성공한 답을 저장한 시각
     * @param now 지금
     */
    public static Settled settle(Collection<ResultState> results, Instant answeredAt, Instant now) {
        Instant deadline = answeredAt.plus(HORIZON);
        Instant delivered = answeredAt;
        Instant firstClosed = null;
        boolean pending = false;
        for (ResultState result : results) {
            // 기한까지 전해지지 않은 결과는 뒤늦게 전해지거나 닫혀도 기한 시각에 닫힌 것이다(스펙 DECISION35)
            boolean expired = result.status == Status.PENDING ? !now.isBefore(deadline) : result.at != null && result.at.isAfter(deadline);
            ResultState state = expired ? closed(deadline) : result;
            if (state.status == Status.CLOSED) {
                firstClosed = firstClosed == null || state.at.isBefore(firstClosed) ? state.at : firstClosed;
            } else if (state.status == Status.PENDING) {
                pending = true;
            } else if (state.at != null && state.at.isAfter(delivered)) {
                delivered = state.at;
            }
        }
        if (firstClosed != null) {
            return new Settled(Outcome.CANCELLED, firstClosed.isBefore(answeredAt) ? answeredAt : firstClosed);
        }
        return pending ? null : new Settled(Outcome.SUCCEEDED, delivered);
    }


    /** 묶음에 넣을 때의 결과와 끝난 시각이다. */
    public record Settled(Outcome outcome, Instant doneAt) {
    }

    /** 묶음에 넣을 때의 실행 결과다. 완료 지표는 {@link #SUCCEEDED} 만 센다. */
    public enum Outcome {
        SUCCEEDED,
        FAILED,
        CANCELLED
    }
}
