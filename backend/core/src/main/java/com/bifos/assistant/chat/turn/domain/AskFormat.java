package com.bifos.assistant.chat.turn.domain;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.ASK_FORMAT;

import com.bifos.assistant.instruction.domain.InstructionSet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 에이전트가 사용자에게 물을 때 답 끝에 둘 형식을 알린다.
 *
 * <p>web 이 이 형식을 선택 카드로 그리고, 고른 답을 다음 메시지로 보낸다. 형식을 그리는 쪽이 이 저장소라
 * 안내도 여기서 준다. 에이전트마다 스킬에 적으면 형식이 바뀔 때 저장소 두 곳을 함께 고쳐야 한다.
 * 글은 {@code ask-format} 지시문이 갖는다. 형식을 바꾸면 {@code web/src/lib/ask.ts} 의 파서도 같이 바꾼다. 근거는 ADR-026 에 있다.
 *
 * <p>실행이 멈춰 답을 기다리지 않는다. 답은 평범한 다음 메시지로 온다. 그래서 기다리는 상태와 시간 제한이 없다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AskFormat {

    /** 사용자가 직접 답하는 대화의 instructions 에 안내를 붙인다. */
    public static String appendTo(String instructions, InstructionSet set) {
        String guide = ASK_FORMAT.heading() + "\n\n" + set.body(ASK_FORMAT);
        return instructions == null || instructions.isBlank() ? guide : instructions + "\n\n" + guide;
    }
}
