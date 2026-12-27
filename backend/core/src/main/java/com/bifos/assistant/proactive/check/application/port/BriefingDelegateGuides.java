package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.UserGuide;
import java.util.List;

/**
 * 아침 브리핑이 전문 에이전트에게 맡길 때 함께 넘길 서비스 지침이다(docs/features/proactive/briefing-personalization/design.md 의 「맡긴 에이전트에 서비스
 * 지침 넘기기(PR1)」). {@code proactive} 가 맡기는 글에 붙이려고 부르고, 브리핑 설정을 가진 {@code task} 가 구현한다.
 */
public interface BriefingDelegateGuides {

    /** 브리핑 입력 끝과 맡기는 글에 붙이는 사용자 지침 구역의 머리다. */
    String HEADING = "사용자 지침(사용자가 이 브리핑에 바라는 것을 직접 쓴 글이다)";


    /**
     * 맡기는 글 뒤에 붙일 구역이다. 서비스 이름과 그 지침, 안전 경계를 지침이 바꾸지 못한다는 범위 문장을 담는다. 지침이 없으면 빈 글이다. 사용자 글이라 바깥 글로 감싸지
     * 않는다.
     */
    static String section(List<UserGuide> guides, InstructionSet set) {
        if (guides.isEmpty()) {
            return "";
        }
        StringBuilder section = new StringBuilder("\n\n").append(HEADING)
            .append('\n').append(set.part(InstructionCatalog.BRIEFING, "delegate-guides"));
        for (UserGuide guide : guides) {
            section.append("\n\n[").append(guide.title()).append("]\n").append(guide.instruction());
        }
        return section.toString();
    }


    /**
     * 그 사용자의 켜진 준비된 연결 가운데 그 에이전트에 준비된 바인딩으로 붙었고 서비스 지침이 있는 것이다. 지금 설정을 다시 읽는다. 없으면 빈 목록이다.
     */
    List<UserGuide> of(Long ownerUserId, Long agentId);
}
