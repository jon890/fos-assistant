package com.bifos.assistant.orchestration.plan.application.dto;

import com.bifos.assistant.orchestration.domain.WorkPlan;
import java.util.List;

/**
 * 비서가 {@code agent_delegate_steps} 의 {@code preview} 로 넘긴 계획 하나다(docs/features/agent/plan-preview/design.md 의 「계획 만들기」).
 *
 * @param steps 단계 목록
 * @param questions 시작 전에 사용자가 고를 조건 질문
 * @param known 비서가 대화에서 읽은 조건 글
 * @param loginCheck 시작하기 전에 비서가 로그인 상태를 볼지
 * @param workId 고칠 계획의 일 번호. 새 계획이면 null
 * @param title 카드 맨 위에 보일 일 이름. 없으면 null
 */
public record PlanDraft(
    List<PlanStep> steps, List<WorkPlan.Question> questions, List<String> known, boolean loginCheck, Long workId, String title, boolean withUserMessage) {

    public PlanDraft(List<PlanStep> steps, List<WorkPlan.Question> questions, List<String> known, boolean loginCheck, Long workId, String title) {
        this(steps, questions, known, loginCheck, workId, title, false);
    }


    public PlanDraft {
        steps = steps == null ? List.of() : List.copyOf(steps);
        questions = questions == null ? List.of() : List.copyOf(questions);
        known = known == null ? List.of() : List.copyOf(known);
    }
}
