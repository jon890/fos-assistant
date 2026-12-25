package com.bifos.assistant.proactive.check.domain.type;

/** 문제 후보를 받아들였는지다. 판정 순서와 조건은 {@code ProblemJudgement} 가 갖는다(ADR-093). */
public enum ProblemStatus {
    /** 칸 모양이 맞다. 문제 키를 보고에 담는다. */
    ACCEPTED,
    /** 검사에 걸려 버렸다. 까닭은 {@link ProblemDropReason} 이 갖는다. */
    DROPPED
}
