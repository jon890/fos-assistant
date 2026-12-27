package com.bifos.assistant.context.application.dto;

import com.bifos.assistant.instruction.domain.InstructionSet;

/**
 * 실행 하나에 넣을 공통 지침 글과, 그 글을 만든 지시문 한 벌이다.
 *
 * @param set 이 실행의 나머지 글도 만들 한 벌
 */
public record ComposedInstructions(String text, InstructionSet set) {
}
