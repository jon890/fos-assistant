package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.mcp.application.dto.SimpleAuthResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Instant;
import java.util.Optional;

/**
 * 비서가 읽은 간편인증 화면으로 대화에 간편인증 카드를 띄운다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 넘기기 줄은
 * {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface SimpleAuthRequests {
    /** 카드를 띄웠거나 같은 실행이 같은 탭으로 띄운 카드가 아직 열려 있다. */
    String REQUESTED = "simple_auth_requested";
    /** 카드에서 인증 요청까지 했다. 사람은 휴대폰에서 승인만 하면 된다. */
    String APPROVAL = "approval_requested";
    /** 카드에서 요청하다 응답을 잃어 요청이 갔는지 모른다. 다시 요청하지 않고 사람이 휴대폰을 확인한다. */
    String UNCONFIRMED = "approval_unconfirmed";
    /** 요청이 갔는지 모른 채 카드가 끝났다. 휴대폰을 먼저 확인하고, 온 요청이 없으면 사람이 다시 부탁한다. */
    String UNCONFIRMED_ENDED = "approval_unconfirmed_ended";
    /** 이 사이트에 앞서 보낸 요청이 갔는지 모른다. 카드를 띄우지도 보내지도 않았다. 사람에게 휴대폰을 확인했는지 먼저 묻는다. */
    String PREVIOUS_UNCONFIRMED = "previous_unconfirmed";
    /** 요청은 갔지만 승인을 받지 못한 채 카드가 끝났다. */
    String EXPIRED = "approval_expired";
    /** 카드가 화면이 넘어간 것을 봤다. 곧 닫혀 비서가 이어 간다. */
    String ENDED = "simple_auth_ended";
    /** 화면에 카드가 받지 못하는 칸이 있어 원격 화면의 로그인 카드를 띄웠다. */
    String REMOTE = "remote_screen";
    /** 비서가 적은 요소가 그 화면에 없거나 종류가 맞지 않는다. */
    String INVALID = "invalid_elements";
    /** 화면에 있는 고를 칸을 비서가 적지 않아 카드를 띄우지 않았다. 까닭에 그 칸의 이름표(사이트가 쓴 글)를 담는다. */
    String MISSING_SELECT = "missing_select";
    /** 화면에 켜고 끄는 칸이 있는데 필수 동의를 아직 고르지 않아 카드를 띄우지 않았다. */
    String MISSING_AGREE = "missing_agree";
    /** 사이트가 까닭을 알리며 인증 요청을 받지 않았다. 고쳐 다시 부를 수 있다. */
    String REFUSED = "request_refused";
    /** 비서가 고르지 않은 동의가 켜져 본인 정보를 넣지 않고 멈췄다. */
    String AGREE_CHANGED = "agree_changed";
    /** {@code https} 최상위 공개 웹 화면이 아니다. */
    String BLOCKED = "blocked";
    /** 화면을 읽지 못했다. */
    String UNREADABLE = "unreadable";
    /** 같은 실행이 같은 탭으로 띄운 카드가 이미 닫혔다. */
    String CLOSED = "closed";
    /** 카드를 보일 대화가 없는 실행이다. */
    String NO_CONVERSATION = "no_conversation";


    /**
     * 그 탭의 요소를 읽어 판정하고, 카드로 받을 수 있으면 {@code SIMPLE_AUTH} 넘기기 줄을 적는다. 같은 실행과 탭이면 줄은 하나다. 사람이 연 대화이고 그
     * 사이트에 저장한 본인 정보가 있으면 그것으로 요청까지 한다. 카드로 받지 못하는 화면이면 로그인 카드의 원격 화면으로 넘긴다.
     *
     * @param guide 사람이 무엇을 하면 되는지 비서가 쓴 원문. 없으면 null 이다
     * @param previousSettled 앞 요청이 정리됐다고(휴대폰에 온 것이 없음, 온 것을 확인하고 새로 원함, 앞 인증이 끝난 것을 화면에서 확인함) 비서가 판단했는가. 거짓이고 앞 요청이 갔는지 모르면 보내지 않고 {@link #PREVIOUS_UNCONFIRMED} 다
     * @return 이 인터페이스의 상태 가운데 하나. 원격 화면으로 넘긴 로그인 카드가 줄 없이 끝났으면 {@link BrowserLoginRequests} 의 그 상태다
     */
    SimpleAuthResult request(CurrentUser user, Long originExecutionId, String tabId, SimpleAuthRequest request, String guide, boolean previousSettled);


    /**
     * 결제 창에 넣을 휴대폰 번호와 생년월일을 받아 저장만 하는 카드를 띄운다. 화면을 읽거나 누르지 않는다. 같은 실행에서는 한 번만 띄운다.
     *
     * @param host 주문한 사이트의 화면 호스트. 이 사이트에 저장한다
     * @return {@link #REQUESTED}, {@link #CLOSED} 나 {@link #NO_CONVERSATION}
     */
    String saveForPayment(CurrentUser user, Long originExecutionId, String tabId, String host);


    /**
     * 같은 실행이 같은 탭으로 띄운 간편인증 카드가 있으면 그 카드의 지금 단계에 맞는 상태다. 닫혔으면 {@link #CLOSED} 다. 여는 항목을 서버가 대신 누르기 전에 본다.
     * 카드가 이미 있으면 누르지 않는다.
     */
    Optional<String> entryCard(CurrentUser user, Long originExecutionId, String tabId);


    /**
     * 간편인증 칸 앞의 화면에서 비서가 짚고 확인을 지난 여는 항목을 서버가 대신 눌러 열지 못했을 때의 요청이다(chat-service-connection 설계 「PR8 간편인증
     * 카드」 의 「여는 항목 요청」, 설계 DECISION14). 같은 실행과 탭의 카드가 있으면 그 카드를 가리키고, 아니면 원격 화면으로 넘긴다.
     *
     * @param site 여는 항목을 확인한 화면의 사이트(등록 도메인). 앞서 보낸 요청이 갔는지 모르는지 볼 때 쓴다
     * @param previousSettled {@link #request} 와 같다
     * @return 이미 있는 카드의 상태({@link #entryCard}), {@link #REMOTE}, {@link #NO_CONVERSATION} 이나 원격 화면 카드가 줄 없이 끝난 {@link BrowserLoginRequests} 의 상태
     */
    SimpleAuthResult openEntry(CurrentUser user, Long originExecutionId, String tabId, String site, String guide, boolean previousSettled);


    /**
     * 그 사이트에 마지막으로 보낸 인증 요청이 갔는지 모르면 그 요청을 보낸 때다. 다시 보낸 요청이 간 것이 확실하거나 기억할 시간이 지났으면 비어 있다. 다른 도구가
     * 화면을 사람에게 넘길 때, 넘기기를 막지 않고 이 사실만 알리는 데 쓴다.
     *
     * @param site 넘길 화면의 사이트(등록 도메인)
     */
    Optional<Instant> unconfirmedAt(CurrentUser user, String site);
}
