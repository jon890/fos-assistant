package com.bifos.assistant.chat.turn.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.WAITING_ASKS;

import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 대화 turn 의 지시문 끝에 그 대화에서 답을 기다리는 맡은 에이전트의 질문을 넣는다(docs/features/agent/delegated-ask/design.md 의 「비서 쪽에 보이는
 * 것」, 스펙 DECISION12).
 *
 * <p>사용자가 대화에 쓴 글이 질문의 답이면 비서가 {@code agent_ask_answer} 로 넘긴다. 답인지, 일을 바꾸는 말인지, 상관없는 말인지는 비서가 정한다. 질문
 * 글은 맡은 에이전트가 쓴 글이라 감싼다(ADR-20261008 / read-data-flow).
 *
 * <p>글은 {@code waiting-asks} 지시문이 갖는다. 읽기에 실패해도 turn 을 막지 않는다. 구역을 빼고 경고 로그만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class WaitingAsksInstructions {

    /**
     * 맡긴 일을 바꾸는 말이 구매일 때의 문장이다. 결제와 승인의 글을 옮길 때 함께 옮긴다(docs/features/admin/shared-instructions/design.md 의 「옮기는 PR」 순서 10).
     */
    static final String PURCHASE_CHANGE = "다만 구매를 부탁받았는데 기존 일에 구매 맡김이 없거나 purchase_not_granted 로 끝났으면 replaces 를 쓰지 않는다. agent_delegate_steps 로 새 구매 계획 카드를 만든다.\n"
        + "이미 구매를 맡긴 단계를 바꾸는 말이어도 replaces 를 쓰지 않는다. agent_stop 의 subtask_id 로 멈추고, 결과가 STOPPED 나 ALREADY_ENDED 일 때만 work_id 없이 새 구매로 맡긴다.";

    private static final String SEPARATOR = "\n\n";

    private final WaitingAsksSource asks;


    /** 기다리는 질문이 있으면 구역을 지시문 끝에 더한다. 없으면 그대로 돌려준다. */
    AssembledContext appendTo(AssembledContext context, Long userId, Long conversationId) {
        String section;
        try {
            section = section(context.instructionSet(), asks.waiting(userId, conversationId));
        } catch (RuntimeException ex) {
            log.warn("waiting asks skipped conversationId={} reason={}", conversationId, ex.getClass().getSimpleName());
            return context;
        }
        if (section == null) {
            return context;
        }
        String base = context.instructions();
        String instructions = base == null || base.isBlank() ? section : base + SEPARATOR + section;
        return context.withInstructions(instructions);
    }


    /** 질문마다 「일 번호, 질문 번호, 줄 이름, 물은 에이전트」 한 줄과 질문 줄이다. 없으면 null 이다. */
    static String section(InstructionSet set, List<WaitingAsk> waiting) {
        if (waiting.isEmpty()) {
            return null;
        }
        StringBuilder list = new StringBuilder();
        for (WaitingAsk ask : waiting) {
            if (!list.isEmpty()) {
                list.append('\n');
            }
            list.append("- work_id ").append(ask.workId()).append(", ask_id ").append(ask.askId()).append(" / ").append(ask.lineName()).append(" / ").append(ask.agentName());
            for (WaitingAsk.Question question : ask.questions()) {
                list.append("\n  - ").append(question.line());
            }
        }
        return WAITING_ASKS.heading() + SEPARATOR + set.part(WAITING_ASKS, "rules", Map.of("purchase", PURCHASE_CHANGE)) + SEPARATOR
            + ExternalData.wrap(list.toString());
    }
}
