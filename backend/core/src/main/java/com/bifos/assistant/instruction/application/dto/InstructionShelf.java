package com.bifos.assistant.instruction.application.dto;

import java.util.List;

/**
 * 한 번에 읽은 모든 지시문이다. 코드의 선언에 있는 것은 모두 든다.
 *
 * @param edition 읽은 때의 판 번호
 */
public record InstructionShelf(int edition, List<InstructionHistory> instructions) {
}
