package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Map;

/**
 * 에이전트가 요청자의 연결을 쓰게 하는 길이다(스펙 service-concepts REQ15, REQ16, 비서 중심 대화 스펙 REQ9). 그 서비스만 맡는 새 전문
 * 에이전트를 승인 카드 없이 만들어 붙인다. 구현은 {@code connector} 가 갖고 mcp 는 connector 를 import 하지 않는다.
 *
 * <p>계약은 {@code docs/features/chat/assistant-hub/design.md} 의 「PR3」 이 갖는다.
 */
public interface ConnectorAttachRequests {
    /** 새 전문 에이전트를 만들어 붙였을 때의 {@code status} 값이다. */
    String ATTACHED = "attached";
    /** 만들거나 붙이지 못했을 때의 {@code status} 값이다. 만든 것은 남지 않는다. */
    String FAILED = "attach_failed";
    /** 기본 비서에 이미 붙어 있을 때의 {@code status} 값이다. 실패가 아니다. */
    String ALREADY_ATTACHED = "already_attached";
    /** 그 연결이 붙은 전문 에이전트가 있을 때의 {@code status} 값이다. 그 에이전트에게 맡기게 한다. 실패가 아니다. */
    String SPECIALIST_ATTACHED = "specialist_attached";


    /**
     * @param connectorId {@code connector_list} 의 {@code id}
     * @return {@code status} 와 {@code message}, 안내할 화면이 있으면 {@code link}. 붙였으면 새 에이전트의 번호와 이름도 있다
     */
    Map<String, Object> attach(CurrentUser user, String connectorId);
}
