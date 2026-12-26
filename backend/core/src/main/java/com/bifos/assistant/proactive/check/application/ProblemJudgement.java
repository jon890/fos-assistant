package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Next;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.ProblemCandidate;
import com.bifos.assistant.proactive.check.application.dto.JudgedProblem;
import com.bifos.assistant.proactive.check.domain.type.ProblemDropReason;
import com.bifos.assistant.proactive.check.domain.type.ProblemStatus;
import java.util.Locale;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 문제 후보의 칸 모양만 본다(ADR-093 의 「판단 원칙 개정」). 근거와 목표가 맞는지, 이미 낸 문제인지, 이미 챙기는 일인지는 모델이 입력을 보고
 * 정하며 여기서 다시 판정하지 않는다. 길이 상한은 {@link CheckResultFields} 가 지킨다. 우선순위와 권한은 정하지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ProblemJudgement {

    private static final Set<String> ACTION_TYPES = Set.of("ACTION", "QUESTION");
    private static final Set<String> CONFIDENCES = Set.of("LOW", "MEDIUM", "HIGH");
    private static final Set<String> SIDE_EFFECTS = Set.of("NONE", "INTERNAL", "EXTERNAL");


    /** 후보 하나를 검사한다. 칸 모양이 어긋나면 {@link ProblemDropReason#INCOMPLETE} 로 버린다. */
    public static JudgedProblem judge(ProblemCandidate candidate) {
        String key = normalizedKey(candidate.problemKey());
        return isIncomplete(candidate, key)
            ? new JudgedProblem(key, ProblemStatus.DROPPED, ProblemDropReason.INCOMPLETE)
            : new JudgedProblem(key, ProblemStatus.ACCEPTED, null);
    }


    /** 앞뒤 공백을 지우고 소문자로 맞춘다. 비었으면 빈 글이다. */
    private static String normalizedKey(String problemKey) {
        return problemKey == null ? "" : problemKey.strip().toLowerCase(Locale.ROOT);
    }


    private static boolean isIncomplete(ProblemCandidate candidate, String key) {
        Next action = candidate.proposedAction();
        return key.isEmpty()
            || isBlank(candidate.problem())
            || isBlank(candidate.expectedBenefit())
            || action == null
            || isBlank(action.text())
            || !oneOf(ACTION_TYPES, action.type())
            || !oneOf(CONFIDENCES, candidate.confidence())
            || !oneOf(SIDE_EFFECTS, candidate.sideEffect());
    }


    /** {@code Set.of} 의 {@code contains} 는 null 을 받으면 예외를 던진다. */
    private static boolean oneOf(Set<String> allowed, String value) {
        return value != null && allowed.contains(value);
    }


    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
