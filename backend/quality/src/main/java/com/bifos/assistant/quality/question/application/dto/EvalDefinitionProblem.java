package com.bifos.assistant.quality.question.application.dto;

/**
 * 글이 검사에 걸린 자리와 까닭이다.
 *
 * @param field 칸의 자리. 글 전체면 빈 글자다
 */
public record EvalDefinitionProblem(String field, String reason) {
}
