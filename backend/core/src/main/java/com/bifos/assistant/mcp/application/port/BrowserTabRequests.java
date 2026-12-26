package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;

/** 사람이 직접 누를 단추 앞에서 멈춘 탭이나 비서가 진행할 수 없는 화면을 그 실행의 대화로 넘긴다. */
public interface BrowserTabRequests {

    /** 사람이 누를 단추 앞의 탭을 넘긴다. 사람이 누를 열린 카드가 있으면 참이고, 카드를 보일 대화가 없으면 거짓이다. */
    boolean handOff(CurrentUser user, Long originExecutionId, String tabId);


    /**
     * 비서가 스스로 진행할 수 없는 화면을 대화의 넘기기 카드로 사람에게 넘긴다(docs/features/browser/agent-browser/design.md 의 「사람에게 화면 넘기기」).
     *
     * @param needWire 넘기기 종류의 소문자 이름({@code bot_check}, {@code captcha}, {@code device_check}, {@code unexpected_page})
     * @param guide 사람이 그 화면에서 할 일 한 문장. 없으면 null
     * @param reason 화면을 넘기는 까닭. 없으면 null
     * @param userAsked 사용자가 넘기라고 했다. 횟수 상한을 세지 않고 카드가 "말씀하신 대로" 로 알린다
     */
    ScreenHandoff handOffScreen(CurrentUser user, Long originExecutionId, String tabId, String needWire, String guide, String reason, boolean userAsked);


    /** 그 사용자의 그 탭에 열린 넘기기 카드가 있는가. 종류와 넘긴 쪽을 가리지 않는다. */
    boolean handedOff(CurrentUser user, String tabId);


    /** 화면 넘기기의 결과다. */
    enum ScreenHandoff {
        /** 새 카드를 열었다. */
        OPENED,
        /** 같은 탭에 종류와 상관없이 열린 넘기기 카드가 이미 있다. 그 카드를 쓴다. */
        ALREADY_OPEN,
        /** 카드를 보일 대화가 없거나 다른 사용자의 실행이다. */
        NO_CONVERSATION,
        /** 같은 실행과 탭, 같은 종류로 이미 {@code 2} 번 넘겼다. 더 넘기지 않고 멈춘다. */
        LIMIT
    }
}
