package com.bifos.assistant.quality.application.dto;

import java.util.List;

/** 평가 실행에서 관측해야 할 session과 실제 도착한 턴 기록이다. */
public record ModelCallCoverage(List<ExpectedTurn> expected, List<TurnCounts> received) {

    public record ExpectedTurn(Long executionId, String sessionId, boolean ended) {
    }

    public record TurnCounts(Long executionId, String sessionId, int confirmed, int lastSequence, Integer expected) {

        public boolean complete() {
            return expected != null && expected > 0 && expected == confirmed && expected == lastSequence;
        }
    }
}
