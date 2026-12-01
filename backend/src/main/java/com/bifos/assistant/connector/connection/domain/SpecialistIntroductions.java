package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.agent.domain.AgentIntroduction;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 연결 하나만 맡는 새 전문 에이전트의 이름과 소개 기본값이다. 연결할 때 저절로 붙이기, 승인 카드의 만들기, 웹의 만들기 화면
 * ({@code specialistDraft})이 같은 값을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SpecialistIntroductions {

    /** 새 전문 에이전트의 아이콘이다. 운영 코드는 특정 플러그인을 모르므로 플러그인과 상관없이 같다. */
    public static final String ICON = "🤖";


    /** 「<서비스> 담당」 이다. 이름 상한을 넘으면 자른다. */
    public static String name(String connectorTitle) {
        String name = connectorTitle + " 담당";
        return name.length() <= AgentIntroduction.MAX_NAME_CHARS ? name : name.substring(0, AgentIntroduction.MAX_NAME_CHARS);
    }


    /** 그 이름과 「<서비스> 일을 맡아요」, 아이콘의 소개다. 소개 상한을 넘으면 소개를 비운다. */
    public static AgentIntroduction introduction(String agentName, String connectorTitle) {
        String description = connectorTitle + " 일을 맡아요";
        if (description.length() > AgentIntroduction.MAX_DESCRIPTION_CHARS) {
            description = null;
        }
        return AgentIntroduction.of(agentName, description, ICON, null);
    }
}
