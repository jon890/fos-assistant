package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Next;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.ProblemCandidate;
import com.bifos.assistant.proactive.check.application.dto.JudgedProblem;
import com.bifos.assistant.proactive.check.domain.type.ProblemDropReason;
import com.bifos.assistant.proactive.check.domain.type.ProblemStatus;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문제 후보는 칸 모양만 검사하고 목표와 근거는 모델 판단으로 두는 것을 합성 후보로 고정한다(ADR-093). */
class ProblemJudgementTest {

    private static final Next ACTION = new Next("ACTION", "예제를 한 번 돌려 보기");


    private static ProblemCandidate candidate(
        String key, String problem, Next action, String confidence, String benefit, String sideEffect) {
        return new ProblemCandidate(key, problem, null, List.of(), action, confidence, benefit, sideEffect, null, null);
    }


    @Test
    @DisplayName("목표와 근거를 적지 않아도 칸 모양이 맞으면 받아들이고, 문제 키는 공백을 떼고 소문자로 맞춘다")
    void acceptsWithoutGoalOrEvidence() {
        JudgedProblem judged = ProblemJudgement.judge(candidate(" Study:Gap ", "문제", ACTION, "LOW", "효과", "NONE"));

        assertThat(judged).isEqualTo(new JudgedProblem("study:gap", ProblemStatus.ACCEPTED, null));
    }


    @Test
    @DisplayName("문제 키, 문제, 행동, 기대 효과가 비었거나 확신, 영향, 행동 종류가 없거나 정해진 값 밖이면 INCOMPLETE 로 버린다")
    void dropsMalformedCandidates() {
        List<ProblemCandidate> malformed = List.of(
            candidate(" ", "문제", ACTION, "LOW", "효과", "NONE"),
            candidate("key", null, ACTION, "LOW", "효과", "NONE"),
            candidate("key", "문제", null, "LOW", "효과", "NONE"),
            candidate("key", "문제", new Next("ACTION", null), "LOW", "효과", "NONE"),
            candidate("key", "문제", new Next(null, "행동"), "LOW", "효과", "NONE"),
            candidate("key", "문제", ACTION, "VERY_HIGH", "효과", "NONE"),
            candidate("key", "문제", ACTION, null, "효과", "NONE"),
            candidate("key", "문제", ACTION, "LOW", " ", "NONE"),
            candidate("key", "문제", ACTION, "LOW", "효과", "SEND_MAIL"));

        assertThat(malformed).allSatisfy(each -> {
            JudgedProblem judged = ProblemJudgement.judge(each);
            assertThat(judged.status()).isEqualTo(ProblemStatus.DROPPED);
            assertThat(judged.reason()).isEqualTo(ProblemDropReason.INCOMPLETE);
        });
    }
}
