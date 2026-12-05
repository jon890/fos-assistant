package com.bifos.assistant.orchestration.domain;

import java.time.Instant;
import java.util.List;

/**
 * 맡은 에이전트가 {@code agent_report} 로 남긴 하위 작업의 보고다(docs/features/agent/multi-task-card/design.md 의 「맡은 에이전트의 결과 보고(PR2)」).
 *
 * <p>모델이 보낸 값과 검사하고 가린 뒤 저장한 값이 같은 모양이다. 모델이 보낸 값은 {@code executionId} 와 {@code reportedAt} 이 비어 있다.
 *
 * @param kind 일 종류 코드. {@link #KINDS} 가운데 하나이거나 null 이다
 * @param basis 무엇을 기준으로 했는지 한 줄
 * @param summary 결과 한 줄
 * @param fields 바꾼 칸. 없으면 빈 목록이다
 * @param nextAction 다음에 사람이 할 단추
 * @param view 결과를 보러 갈 단추. {@code label} 에 사이트 이름을 둔다
 * @param executionId 보고를 부른 실행
 * @param reportedAt 보고를 저장한 시각
 */
public record SubtaskReport(
    String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId,
    Instant reportedAt) {

    /** 화면이 아이콘을 고르는 일 종류 코드다(docs/features/agent/multi-task-card/spec.md 의 DECISION39). */
    public static final List<String> KINDS = List.of("profile", "resume", "shopping", "ledger", "schedule", "research");

    /** 칸의 상태다. 반영함, 기다림, 아직이다(spec DECISION47). */
    public static final List<String> STATES = List.of("applied", "waiting", "not_yet");

    /** 반영한 칸의 상태다. */
    public static final String APPLIED = "applied";


    public SubtaskReport {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }


    /** 반영하지 않은 칸이 있는가. 끝난 일의 일부 끝남을 정한다(spec DECISION49). */
    public boolean pending() {
        return fields.stream().anyMatch(field -> !APPLIED.equals(field.state()));
    }


    /** 보고를 부른 실행과 저장 시각을 적은 값이다. */
    public SubtaskReport recorded(Long byExecutionId, Instant at) {
        return new SubtaskReport(kind, basis, summary, fields, nextAction, view, byExecutionId, at);
    }


    /**
     * 바꾼 칸 하나다.
     *
     * @param sensitive 비밀값이나 개인 식별 값이 든 칸이다. 참이면 전과 후를 두지 않는다
     */
    public record Field(String name, String before, String after, String state, String waitLabel, boolean sensitive) {
    }


    /** 새 탭으로 여는 단추다. 주소는 {@code https} 만 둔다. */
    public record Link(String label, String url) {
    }
}
