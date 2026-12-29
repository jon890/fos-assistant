package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;
import java.util.UUID;

/**
 * 에이전트 브라우저 도구가 로그인 화면을 만나면 대화에 로그인 카드를 띄운다(docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의 로그인
 * 신호」). 넘기기 줄은 {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface BrowserLoginRequests {
    /** 카드를 띄웠거나(같은 사이트의 앞 카드를 새 카드로 바꾼 때도 같다), 같은 실행이 같은 탭이나 사이트로 띄운 카드가 아직 열려 있다. */
    String REQUESTED = "login_requested";
    /** 같은 실행이 같은 탭으로 띄운 카드가 이미 닫혔다. */
    String CLOSED = "closed";
    /** 카드를 보일 대화가 없는 실행이다. */
    String NO_CONVERSATION = "no_conversation";
    /** 저장한 로그인으로 다시 로그인하고 탭을 새로 고쳤다. 줄은 적지 않았고 같은 탭을 다시 읽으면 된다. */
    String RELOGGED = "relogged";
    /**
     * 저장한 로그인으로 다시 로그인하려고 같은 주소로 새로 연 탭에 로그인 칸이 없어 멈춘 탭만 새로 고쳤다. 줄과 알림 줄은 없다. 같은 탭을 다시 읽어 로그인됐는지를
     * 모델이 화면으로 판단한다.
     */
    String REFRESHED = "refreshed";
    /** 비서가 알린 로그인 주소를 연 화면이 로그인 화면이 아니다. 쿠키로 이미 로그인된 화면이다. 줄을 적지 않았고 값을 꺼내지 않았다. */
    String NOT_LOGIN = "not_login";
    /** 로그인 화면이 아니고 로그인 입구를 눌러 들어가지도 못했다. 줄을 적지 않았고 비서가 로그인 화면을 연 뒤 다시 알린다. */
    String NOT_OPENED = "not_login_screen";
    /** 다른 사이트에서 멈춘 일을 그만둘지 고르는 카드가 열렸다. 카드에서 선택하기 전에는 새 로그인을 시작하지 않는다. */
    String SITE_CHANGE_PENDING = "site_change_pending";


    /** 현재 대화에서 확인할 수 있는 열린 로그인 카드의 공개 번호다. */
    default Optional<UUID> blockingLogin(CurrentUser user, Long conversationId) {
        return Optional.empty();
    }


    /**
     * 그 탭으로 로그인 넘기기 줄을 적고 처음 적을 때 알림 한 건을 낸다. 같은 실행과 탭이면 줄은 하나이고, 그 사용자의 같은 사이트 카드가 열려
     * 있으면 대화나 실행이 달라도 새 카드로 바꾼다. 적기 전에 저장한 로그인으로 다시 로그인해 보고, 마치거나 탭만 새로 고쳤으면 줄을 적지 않는다.
     *
     * <p>{@code guide} 는 비서가 사람에게 무엇을 하면 되는지 쓴 원문이다. 구현이 잘라 넘겨받은 화면의 한 줄로 둔다(docs/features/browser/handoff-screen/
     * design.md 의 「서버의 비서 글(3번)」). 카드 제목과 알림은 바꾸지 않는다. 없으면 null 이다.
     *
     * @return 상태는 {@link #REQUESTED}, {@link #CLOSED}, {@link #NO_CONVERSATION}, {@link #RELOGGED}, {@link #REFRESHED}, {@link #NOT_OPENED},
     * {@link #SITE_CHANGE_PENDING} 가운데 하나다
     */
    LoginCardResult requestLogin(CurrentUser user, Long originExecutionId, String tabId, String guide);


    /** 비서가 작업 탭에서 직접 로그인하다 사람에게 넘길 때, 그 탭의 로그인 카드를 띄운다. */
    LoginCardResult requestAssistantLogin(CurrentUser user, Long originExecutionId, String tabId, String guide);


    /**
     * 이미 화면에서 로그인이 필요하다고 판단한 호출임을 재로그인 판단까지 전달한다.
     *
     * @param siteBlocked 부르는 쪽의 판단이 사이트가 로그인을 막은 화면이라고 보았는가. 참이면 카드에 남겨 만료된 뒤 다시 열지 않는다
     * @param entrance 부르는 쪽의 판단이 로그인 입구만 있는 화면이라고 보았는가. 참이면 카드를 띄우기 전에 서버가 로그인 화면까지 들어간다
     */
    default LoginCardResult requestLogin(CurrentUser user, Long originExecutionId, String tabId, String guide, boolean loginRequested, boolean siteBlocked,
        boolean entrance) {
        return requestLogin(user, originExecutionId, tabId, guide);
    }


    /**
     * 비서가 화면을 보기 전에 알린 로그인 주소를 그 실행의 탭에 연 뒤 부른다(in-chat-login 설계 「PR10 저장한 로그인 먼저」, 스펙 REQ36). 그 사이트에 저장한
     * 로그인이 있으면 쿠키와 상관없이 그것으로 로그인해 보고, 없으면 판단 없이 아이디와 비밀번호 칸만 받는 "판단 전" 카드의 넘기기 줄을 적는다. 같은 실행과
     * 사이트면 줄은 하나다. 비서 글은 {@link #requestLogin} 과 같게 둔다.
     *
     * @param site 비서가 준 주소의 등록 도메인
     * @param siteBlocked 부르는 쪽의 판단이 사이트가 로그인을 막은 화면이라고 보았는가. 참이면 카드에 남겨 만료된 뒤 다시 열지 않는다
     * @return 상태는 {@link #REQUESTED}, {@link #CLOSED}, {@link #NO_CONVERSATION}, {@link #RELOGGED}, {@link #REFRESHED}, {@link #NOT_LOGIN},
     * {@link #NOT_OPENED}, {@link #SITE_CHANGE_PENDING} 가운데 하나다
     */
    LoginCardResult requestLoginAt(CurrentUser user, Long originExecutionId, String tabId, String site, String guide, boolean siteBlocked);


    /** {@link #reloginOnly} 가 저장한 로그인으로 끝내지 못했다. 줄과 카드는 없고 남은 로그인 탭은 닫았다. */
    String UNATTENDED = "unattended";


    /**
     * 카드 없이 저장한 로그인으로만 다시 로그인해 본다. 아침 브리핑이 웹 서비스의 로그인 화면을 만났을 때 쓴다(briefing-personalization 설계 「로그인 줄과 이어
     * 하기」). 넘기기 줄, 카드, 대화의 알림 줄을 남기지 않는다. 최근 다시 로그인이 사람 단계에서 멈춘 줄은 해 보지 않고, 사람 단계에서 멈추면 남은 로그인 탭을 닫고
     * 잠금을 놓는다. CDP 를 부르므로 트랜잭션 밖에서 부른다. 던지지 않는다.
     *
     * @return {@link #RELOGGED}, {@link #REFRESHED}, {@link #UNATTENDED} 가운데 하나
     */
    String reloginOnly(CurrentUser user, Long originExecutionId, String tabId);


    /**
     * 같은 실행과 사이트로 {@link #requestLoginAt} 이 적은 줄이 있으면 그 상태다. 던지지 않는다.
     *
     * @return 열렸으면 {@link #REQUESTED}, 닫혔으면 {@link #CLOSED}. 줄이 없거나 읽지 못하면 빈 값이다
     */
    Optional<LoginCardResult> existingAt(CurrentUser user, Long originExecutionId, String site);


    /**
     * 같은 실행과 탭으로 적은 로그인 넘기기 줄이 있으면 그 상태다. 알림 도구가 판단을 부르기 전에 이미 띄운 카드를 가리킨다(in-chat-login 설계 「PR9 비서의
     * 로그인 알림」 의 2). 던지지 않는다.
     *
     * @return 열렸으면 {@link #REQUESTED}, 닫혔으면 {@link #CLOSED}. 줄이 없거나 읽지 못하면 빈 값이다
     */
    Optional<LoginCardResult> existing(CurrentUser user, Long originExecutionId, String tabId);


    /**
     * 그 사용자의 열린 로그인 넘기기 가운데 멈춘 탭이 그 탭인 것이 있는가. 비서 도구가 그 탭을 조작하지 못하게 한다(in-chat-login 설계 「PR9 비서 도구 거절」).
     * 읽지 못하면 거짓이다. 던지지 않는다.
     */
    boolean waiting(Long userId, String tabId);
}
