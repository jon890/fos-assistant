package com.bifos.assistant.context.application.dto;

/**
 * 실행 하나에 넣을 공통 지침 글과, 그 글을 만든 지시문의 판이다. 둘은 같은 한 벌에서 나온다.
 *
 * @param instructionSetRef 실행 기록에 남길 판의 이름. {@code instructions@r<판 번호>} 다
 */
public record ComposedInstructions(String text, String instructionSetRef) {
}
