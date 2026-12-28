package com.bifos.assistant.proactive.check.memoryjob.application.service;

import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.List;
import lombok.RequiredArgsConstructor;

/** 개인 지식 처음 채우기다(ADR-20261203 / personal-knowledge). 답과 보고, 무소식 줄을 남기지 않는다. 바꾼 것은 기억 화면에 있다. */
@RequiredArgsConstructor
class KnowledgeSeedCheck implements CheckKind {

    /** 입력에 넣는 열린 할 일 제목의 최대 수다. 만든 순서로 앞에서부터 넣는다. */
    static final int FOLLOW_UPS_MAX = 30;

    private final InstructionSet set;
    private final FollowUpService followUps;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.KNOWLEDGE_SEED;
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return set.part(InstructionCatalog.KNOWLEDGE_SEED, "rules");
    }


    /**
     * 시각과 그 사용자가 받아들인 열린 할 일({@code OPEN}) 제목만 넣는다. 제목은 바깥 글을 읽은 실행이 적었을 수 있어 {@code <external-data>} 로
     * 감싼다(rule-55). 기억 문맥은 지시문의 Memory 구역이 준다.
     */
    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        List<String> titles = followUps.openAndProposedOf(check.userId()).stream()
            .filter(item -> item.status() == FollowUpStatus.OPEN)
            .map(FollowUpSnapshot::title)
            .limit(FOLLOW_UPS_MAX)
            .map(title -> "- " + title)
            .toList();
        return set.part(InstructionCatalog.KNOWLEDGE_SEED, "opening") + "\n\n지금 시각: " + now.localTime().toLocalDateTime().withNano(0)
            + " (" + now.zoneName() + ")\n\n열린 할 일\n"
            + (titles.isEmpty() ? "없음" : ExternalData.wrap(String.join("\n", titles)));
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        return CheckKindAnswer.quiet(CheckOutcome.NOTHING_NEW, null);
    }
}
