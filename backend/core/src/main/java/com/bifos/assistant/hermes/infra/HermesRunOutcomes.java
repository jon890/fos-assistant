package com.bifos.assistant.hermes.infra;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import com.bifos.assistant.hermes.application.dto.HermesRunLookup;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunStatus;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;

/** Hermes 의 끝난 실행과 조회 답을 런타임에 묶이지 않는 결과로 옮긴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HermesRunOutcomes {

    /** 상태 글자는 받은 그대로 넘긴다. 실행 기록의 오류 코드가 그 글자로 남는다. */
    public static RunResult toRunResult(HermesRunResult result) {
        if (result == null) {
            return null;
        }
        return new RunResult(
            result.runId(),
            result.sessionId(),
            outcomeOf(result),
            result.quotaExhausted() ? RunResult.QUOTA_EXHAUSTED : result.status(),
            result.output(),
            result.model(),
            result.provider(),
            result.error(),
            result.usage(),
            result.runtime(),
            result.pendingSteer(),
            result.pendingSteerKnown(),
            result.providerBlocked() && !result.quotaExhausted());
    }


    public static RunLookup toRunLookup(HermesRunLookup lookup) {
        return switch (lookup.state()) {
            case RUNNING -> RunLookup.running();
            case FINISHED -> RunLookup.finished(toRunResult(lookup.result()));
            case NOT_FOUND -> RunLookup.notFound();
        };
    }


    private static RunOutcome outcomeOf(HermesRunResult result) {
        if (result.succeeded()) {
            return RunOutcome.SUCCEEDED;
        }
        return HermesRunStatus.CANCELLED.is(result.status()) ? RunOutcome.CANCELLED : RunOutcome.FAILED;
    }
}
