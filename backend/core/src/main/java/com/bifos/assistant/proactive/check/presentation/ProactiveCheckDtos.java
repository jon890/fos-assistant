package com.bifos.assistant.proactive.check.presentation;

import com.bifos.assistant.proactive.check.application.dto.CheckBlocker;
import com.bifos.assistant.proactive.check.application.dto.CheckBlockerCode;
import com.bifos.assistant.proactive.check.application.dto.CheckStatusView;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 에이전트 화면의 살펴보기 절이 주고받는 모양이다.
 *
 * <p>실행 번호, profile, 오류 코드 원문, 토큰, 금액은 싣지 않는다(ADR-063). 예외는 발견 목록의 {@code executionId} 다. 답 메시지에 이미
 * 보이는 실행 번호이고, 화면이 발견을 그릴 답 아래 자리를 정하는 데만 쓴다({@code ChatDtos.MemoryCaptureView} 와 같다).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ProactiveCheckDtos {

    /**
     * 살펴보기 상태다.
     *
     * @param available 지금 살펴보기를 시작할 수 있다. {@code blockers} 가 비었을 때만 참이다
     * @param blockers 막는 까닭. 화면이 까닭마다 안내를 그린다
     * @param lastCheck 요청자가 그 에이전트로 연 마지막 살펴보기. 없으면 null
     */
    public record StatusResponse(
        boolean available, List<BlockerView> blockers, LastCheckView lastCheck) {

        static StatusResponse from(CheckStatusView view) {
            return new StatusResponse(
                view.readiness().available(),
                view.readiness().blockers().stream().map(BlockerView::from).toList(),
                view.lastCheck() == null ? null : LastCheckView.from(view.lastCheck()));
        }
    }

    /**
     * 살펴보기를 시작했다. 결과는 끝난 뒤 기본 대화의 결과 메시지로 남고, 점검 자리는 사용자에게 보이지 않아 식별자를 주지 않는다.
     *
     * @param started 늘 참이다
     */
    public record StartedResponse(boolean started) {
    }

    /**
     * 막는 까닭 하나다.
     *
     * @param toolsets {@code TOOLSETS_NOT_ALLOWED} 일 때 끌 toolset 이름. 다른 까닭이면 빈 목록
     */
    public record BlockerView(CheckBlockerCode code, List<String> toolsets) {

        static BlockerView from(CheckBlocker blocker) {
            return new BlockerView(blocker.code(), blocker.toolsets());
        }
    }

    /**
     * 마지막 살펴보기다.
     *
     * @param outcome 성공했을 때만 있고 아니면 null
     * @param invalidReason {@code outcome} 이 {@code INVALID_RESULT} 일 때만 있고 아니면 null. 그 칸을 더하기 전에 끝난 살펴보기도 null 이다
     * @param finishedAt 끝난 시각. 돌고 있으면 null
     */
    public record LastCheckView(
        CheckStatus status,
        CheckOutcome outcome,
        CheckInvalidReason invalidReason,
        CheckSkippedReason skippedReason,
        Instant startedAt,
        Instant finishedAt) {

        static LastCheckView from(ProactiveCheck check) {
            return new LastCheckView(
                check.status(),
                check.outcome(),
                check.invalidReason(),
                check.skippedReason(),
                check.startedAt(),
                check.finishedAt());
        }
    }
}
