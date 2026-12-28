package com.bifos.assistant.orchestration.subtask.domain;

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
 * @param achieved 맡은 목표를 이뤘는지. 진행 중이거나 이전 형식의 보고면 비어 있다
 * @param siteBlocked 사이트가 접근을 막아 목표를 이루지 못하고 멈췄는지. 참이면 서버가 다시 시키지 않는다. 이전 형식의 보고에는 없고 거짓이다
 * @param steps 칸이 차례로 하는 단계다. 화면이 칸 목록 대신 단계 줄로 그린다(docs/features/agent/multi-task-card/design.md 의 「플러그인 카드 기다림과 단계
 * 보기(2026-12-07)」)
 * @param verified 사이트에서 한 쓰기의 결과를 읽어 확인했는지. 참이면 된 것을 봤고, 거짓이면 제출했지만 되지 않은 것을 봤거나 확인하지 못했다. 쓰지 않은 일이면 비어 있다
 * @param evidence 본 곳과 본 상태 한 줄. 확인하지 못했으면 그 까닭
 */
public record SubtaskReport(
    String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId,
    Instant reportedAt, Boolean steps, Boolean achieved, Boolean siteBlocked, Boolean verified, String evidence) {


    /** 화면이 아이콘을 고르는 일 종류 코드다(docs/features/agent/multi-task-card/spec.md 의 DECISION39). */
    public static final List<String> KINDS = List.of("profile", "resume", "shopping", "ledger", "schedule", "research");

    /** 칸의 상태다. 반영함, 기다림, 아직이다(spec DECISION47). */
    public static final List<String> STATES = List.of("applied", "waiting", "not_yet");

    /** 반영한 칸의 상태다. */
    public static final String APPLIED = "applied";

    /**
     * 단계 종류 코드다. 화면이 플러그인 카드를 놓을 단계를 고르는 데만 쓴다. 뜻은 docs/features/connectors/purchase-flow/design.md 의 「구매 단계
     * 계약」 이 갖는다. 사이트마다의 단계 이름과 순서는 작업 지식이 갖고 여기 두지 않는다.
     */
    public static final List<String> STAGES = List.of("find", "pick", "options", "seller", "checkout", "review", "approve", "result");

    /** {@code steps} 나 {@code siteBlocked} 가 없는 옛 저장 보고도 읽는다. 없으면 거짓이다. */
    public SubtaskReport {
        fields = fields == null ? List.of() : List.copyOf(fields);
        steps = Boolean.TRUE.equals(steps);
        siteBlocked = Boolean.TRUE.equals(siteBlocked);
    }


    /** 사이트에서 한 쓰기의 확인 여부를 적지 않은 보고다. */
    public SubtaskReport(
        String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId, Instant reportedAt,
        Boolean steps, Boolean achieved, Boolean siteBlocked) {
        this(kind, basis, summary, fields, nextAction, view, executionId, reportedAt, steps, achieved, siteBlocked, null, null);
    }


    /** 사이트가 막지 않은 보고다. */
    public SubtaskReport(
        String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId, Instant reportedAt,
        Boolean steps, Boolean achieved) {
        this(kind, basis, summary, fields, nextAction, view, executionId, reportedAt, steps, achieved, false);
    }


    /** 단계 보고가 아닌 보고다. */
    public SubtaskReport(
        String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId, Instant reportedAt) {
        this(kind, basis, summary, fields, nextAction, view, executionId, reportedAt, false, null);
    }


    /** 이미 제출했지만 확인하지 못했다고 했는가. 다시 하면 같은 제출이 두 번 들어간다. */
    public boolean unverified() {
        return Boolean.FALSE.equals(verified);
    }


    /** 목표를 이루지 못해 다시 할 보고인가. 확인하지 못한 제출이면 {@code achieved} 가 거짓이어도 아니다. */
    public boolean undone() {
        return Boolean.FALSE.equals(achieved) && !unverified();
    }


    /** 반영하지 않은 칸이 있거나 제출한 결과를 확인하지 못했는가. 끝난 일의 일부 끝남을 정한다(spec DECISION49). */
    public boolean pending() {
        return unverified() || fields.stream().anyMatch(field -> !APPLIED.equals(field.state()));
    }


    /** 단계 보고면 결과 한 줄을 비우고 단계만 남긴 값이고, 단계 보고가 아니면 null 이다. */
    public SubtaskReport stagesOnly() {
        return steps ? new SubtaskReport(kind, basis, null, fields, nextAction, view, executionId, reportedAt, true, achieved) : null;
    }


    /** 보고를 부른 실행과 저장 시각을 적은 값이다. */
    public SubtaskReport recorded(Long byExecutionId, Instant at) {
        return new SubtaskReport(kind, basis, summary, fields, nextAction, view, byExecutionId, at, steps, achieved, siteBlocked, verified, evidence);
    }


    /**
     * 바꾼 칸 하나다.
     *
     * @param sensitive 비밀값이나 개인 식별 값이 든 칸이다. 참이면 전과 후를 두지 않는다
     * @param stage 단계 종류 코드. {@link #STAGES} 가운데 하나이거나 null 이다
     */
    public record Field(String name, String before, String after, String state, String waitLabel, boolean sensitive, String stage) {

        /** 단계 종류가 없는 칸이다. */
        public Field(String name, String before, String after, String state, String waitLabel, boolean sensitive) {
            this(name, before, after, state, waitLabel, sensitive, null);
        }
    }

    /** 새 탭으로 여는 단추다. 주소는 {@code https} 만 둔다. */
    public record Link(String label, String url) {
    }
}
