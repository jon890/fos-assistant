package com.bifos.assistant.chat.conversation.domain;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 계획 카드의 「고칠게요」 로 보낸 글에 딸린 값이다(docs/features/agent/plan-preview/design.md 의 「계획 고치기」). 실행 입력에만 넣고 사용자 메시지에는
 * 저장하지 않는다.
 *
 * @param workId 사용자가 「고칠게요」 를 누른 계획의 일 번호. 없으면 null 이다
 * @param choices 그 카드에서 고르던 조건
 */
public record PlanEdit(Long workId, List<PlanChoice> choices) {

    /** 계획을 고치는 글이 아니다. */
    public static final PlanEdit NONE = new PlanEdit(null, List.of());


    public PlanEdit {
        choices = choices == null ? List.of() : List.copyOf(choices);
    }


    public boolean isEmpty() {
        return workId == null && choices.isEmpty();
    }


    /** Hermes 입력 끝에 붙일 구역이다. 없으면 빈 글이다. */
    public String section(String heading) {
        StringBuilder section = new StringBuilder();
        if (workId != null) {
            section.append("\n\n사용자가 고칠게요를 누른 계획").append(heading).append(": work_id=").append(workId);
        }
        if (!choices.isEmpty()) {
            section.append("\n\n사용자가 계획 카드에서 고르던 조건").append(heading).append(":\n").append(choices.stream()
                .map(choice -> "- " + choice.label() + ": " + choice.value())
                .collect(Collectors.joining("\n")));
        }
        return section.toString();
    }
}
