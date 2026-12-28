package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.OpenWorkSection;
import com.bifos.assistant.context.application.dto.ContextSource;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서의 루트 turn 지시에 요청자의 대기와 진행 중 작업 구역을 붙인다(docs/features/agent/work-tree/design.md 의 「매 실행 구역(PR1)」, DECISION8).
 *
 * <p>대화와 예약 작업 turn 에 넣는다. 예약 작업 turn 도 일을 맡길 수 있어 같은 일을 두 번 맡기지 않게 한다. 먼저 살펴보기는 자기 입력에 할 일과 지난 결과를 따로
 * 받아 넣지 않는다. 맡긴 실행은 이 클래스를 거치지 않는다. 지침 지문을 뜬 뒤의 turn 전용 지시라 작업이 바뀌어도 지문이 그대로다.
 *
 * <p>만들지 못하면 구역 없이 진행하고 경고 로그만 남긴다. 작업 목록 때문에 답이 막히면 안 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class OpenWorkInstructions {
    private static final String EXECUTION_REF = "execution:";
    private static final String SEPARATOR = "\n\n";

    private final OpenWorkSection section;


    String appendTo(String instructions, CurrentUser user, TurnIntent intent, InstructionSet set) {
        if (TurnIntent.scope(intent) == InstructionScope.PROACTIVE) {
            return instructions;
        }
        String text;
        try {
            text = section.section(set, user, deliveredExecutions(intent));
        } catch (RuntimeException ex) {
            log.warn("open work section skipped userId={} reason={}", user.id(), ex.getClass().getSimpleName());
            return instructions;
        }
        if (text == null || text.isBlank()) {
            return instructions;
        }
        return instructions == null || instructions.isBlank() ? text : instructions + SEPARATOR + text;
    }


    /** 이 turn 이 결과를 전하는 맡긴 실행이다. 결과 항목의 참조({@code execution:<번호>})에서 읽는다. 그 일은 결과 입력이 이미 준다. */
    static Set<Long> deliveredExecutions(TurnIntent intent) {
        if (!(intent instanceof TurnIntent.DelegationResults results)) {
            return Set.of();
        }
        return results.items().stream()
            .filter(item -> item.source() == ContextSource.DELEGATION_RESULT && item.ref().startsWith(EXECUTION_REF))
            .map(item -> Long.valueOf(item.ref().substring(EXECUTION_REF.length())))
            .collect(Collectors.toUnmodifiableSet());
    }
}
