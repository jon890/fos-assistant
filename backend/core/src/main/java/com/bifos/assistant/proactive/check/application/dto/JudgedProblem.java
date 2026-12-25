package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.domain.type.ProblemDropReason;
import com.bifos.assistant.proactive.check.domain.type.ProblemStatus;

/**
 * 칸 모양 검사를 마친 문제 후보다.
 *
 * @param problemKey 앞뒤 공백을 지우고 소문자로 맞춘 문제 키다. 비었으면 빈 글이다
 * @param reason {@link ProblemStatus#DROPPED} 의 까닭이다. 받아들였으면 비어 있다
 */
public record JudgedProblem(String problemKey, ProblemStatus status, ProblemDropReason reason) {
}
