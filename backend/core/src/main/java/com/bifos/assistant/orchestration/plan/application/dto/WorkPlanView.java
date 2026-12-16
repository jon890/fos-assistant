package com.bifos.assistant.orchestration.plan.application.dto;

import com.bifos.assistant.orchestration.domain.WorkPlan;
import java.time.Instant;
import java.util.List;

/**
 * 계획으로 만든 일 하나의 카드 칸이다(docs/features/agent/plan-preview/design.md 의 「카드 응답」).
 *
 * @param workId 일 번호
 * @param plan 계획으로 만든 일이면 단계와 조건을 보존한다
 * @param conditions 시작한 일의 조건 줄. 시작하지 않았거나 조건이 없으면 null
 */
public record WorkPlanView(Long workId, Plan plan, String conditions) {

    /** 계획 카드의 상태다. */
    public enum State {
        /** 조건 입력이나 다시 시도할 차례다 */
        PLANNED,
        /** 비서가 로그인을 먼저 보는 중이다 */
        STARTING,
        /** 하위 작업을 실행 대기열에 넣었다 */
        STARTED,
        /** 기한이 지났는데 훑기가 아직 접지 않았다. 화면은 접힌 모양으로 그린다 */
        EXPIRED,
        /** 시작하지 않고 접었다 */
        UNSTARTED
    }

    /**
     * 계획 카드에 보이는 단계와 조건이다.
     *
     * @param expiresAt 접히는 시각. 화면이 서버 시각으로 타이머를 건다
     * @param steps 줄 순서대로의 단계. 조건 질문은 줄이 아니라 {@code questions} 다
     */
    public record Plan(State state, Instant plannedAt, Instant expiresAt, List<WorkPlan.Question> questions, List<String> known,
        List<Step> steps, boolean purchaseApprovalRequired) {

        public Plan(State state, Instant plannedAt, Instant expiresAt, List<WorkPlan.Question> questions, List<String> known, List<Step> steps) {
            this(state, plannedAt, expiresAt, questions, known, steps, false);
        }


        public Plan {
            questions = List.copyOf(questions);
            known = List.copyOf(known);
            steps = List.copyOf(steps);
        }
    }

    /** 계획 카드의 단계 한 줄이다. */
    public record Step(Long subtaskId, String name, String summary) {
    }
}
