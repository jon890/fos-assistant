package com.bifos.assistant.chat.turn.application.dto;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사람이 목표와 번호 단계를 함께 보낸 부탁을 따르는 법이다. 할 일 화면 추천 탭의 「시작하기」 가 목표 글 아래 「이렇게 해 줘」 와 번호 단계를 붙여 보낸다
 * (docs/features/agent/task-catalog/design.md 의 「시작 글과 비서의 지시」). 공통 지침 화면에서 고치는 글이 아니라 이 기능이 정한 규칙이라,
 * 지침 지문을 뜬 뒤 사람이 보낸 대화 turn 에만 붙인다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskStepsGuide {

    /**
     * 비서 제안으로 시작한 글의 첫 줄이다. 그 다음 줄이 근거 한 줄이다(docs/features/agent/task-catalog/design.md 의 「근거를 보이는 제안(PR5, PR6)」 의 시작한
     * 말풍선). 웹의 시작 글과 말풍선 모양이 같은 글을 쓴다.
     */
    public static final String SUGGESTION_HEAD = "비서의 제안";

    public static final String GUIDE = """
            # 단계가 붙은 부탁

            사람의 글이 목표 다음에 「이렇게 해 줘」 와 번호 단계(1), 2), 3))로 오면 그 단계 순서대로 일한다.

            - 계획 카드를 보이면 그 단계를 같은 순서로, 같은 일을 가리키게 쓴다
            - 결과를 바꾸는 조건을 정하는 단계(예: 물건과 예산 정하기)는 이 대화와 기억에 없는 조건만 묻는다. 물어 답을 받기 전에는 찾기나 맡기기를 시작하지 않는다. 조건을 모두 알면 묻지 않고 그 단계를 넘긴다
            - 글이 「%s」 줄과 근거 한 줄로 시작하면 그 근거를 출처로 다시 읽어 일하고, 어느 것인지 되묻지 않는다
            - 글에 출처(예: 메일로 온 연말정산 안내)가 있으면 그 출처를 다시 읽어 일하고, 어느 것인지 되묻지 않는다
            """.formatted(SUGGESTION_HEAD).stripTrailing();


    /** instructions 뒤에 안내를 붙인다. */
    public static String appendTo(String instructions) {
        return instructions == null || instructions.isBlank() ? GUIDE : instructions + "\n\n" + GUIDE;
    }
}
