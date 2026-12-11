package com.bifos.assistant.proactive.check.application.port;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.UserGuide;
import java.util.List;

/**
 * 아침 브리핑이 전문 에이전트에게 맡길 때 함께 넘길 서비스 지침이다(docs/features/proactive/briefing-personalization/design.md 의 「맡긴 에이전트에 서비스
 * 지침 넘기기(PR1)」). {@code proactive} 가 맡기는 글에 붙이려고 부르고, 브리핑 설정을 가진 {@code task} 가 구현한다.
 */
public interface BriefingDelegateGuides {

    /**
     * 그 사용자의 켜진 준비된 연결 가운데 그 에이전트에 준비된 바인딩으로 붙었고 서비스 지침이 있는 것이다. 지금 설정을 다시 읽는다. 없으면 빈 목록이다.
     */
    List<UserGuide> of(Long ownerUserId, Long agentId);
}
