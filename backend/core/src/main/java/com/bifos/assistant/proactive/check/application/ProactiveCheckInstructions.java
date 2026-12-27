package com.bifos.assistant.proactive.check.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.PROACTIVE_CHECK;

import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.domain.CheckSafetyRule;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 살펴보기와 사건 실행의 Control Plane 지시를 경계에 맞게 조립한다. 글은 {@code proactive-check} 지시문이 갖고, 다른 종류의 지시는 그 종류의 패키지가 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ProactiveCheckInstructions {

    /**
     * 경계 줄을 골라 지시를 만든다. 나머지 규칙은 모든 살펴보기에 같다. 제안 칸의 설명은 제안 도구와 함께 쓰는 {@link ProposalText} 의 글을 채운다.
     *
     * @param viewOnly 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 살펴보기인가
     */
    static String wake(InstructionSet set, boolean viewOnly) {
        return set.part(PROACTIVE_CHECK, "rules", Map.of(
            "safety", CheckSafetyRule.of(set, viewOnly),
            "title-guide", ProposalText.TITLE_GUIDE,
            "reason-guide", ProposalText.REASON_GUIDE,
            "source-guide", ProposalText.SOURCE_GUIDE,
            "offer-guide", ProposalText.OFFER_GUIDE,
            "start-text-guide", ProposalText.START_TEXT_GUIDE,
            "principle", ProposalText.PRINCIPLE));
    }


    /** 사건 실행의 지시다. 살펴보기 지시 끝에 사건 실행 규칙을 더한다(ADR-20261105 / event-watch). */
    static String event(InstructionSet set, boolean viewOnly) {
        return wake(set, viewOnly) + "\n" + set.part(PROACTIVE_CHECK, "event-rules");
    }
}
