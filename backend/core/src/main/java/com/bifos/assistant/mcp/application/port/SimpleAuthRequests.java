package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;

/**
 * 비서가 읽은 간편인증 화면으로 대화에 간편인증 카드를 띄운다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 넘기기 줄은
 * {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface SimpleAuthRequests {
    /** 카드를 띄웠거나 같은 실행이 같은 탭으로 띄운 카드가 아직 열려 있다. */
    String REQUESTED = "simple_auth_requested";
    /** 카드를 띄우고 저장한 본인 정보로 인증 요청까지 했다. 사람은 휴대폰에서 승인만 하면 된다. */
    String APPROVAL = "approval_requested";
    /** 여는 항목만 적은 요청이라 그 항목을 눌렀고 새 칸이 나왔다. 비서가 화면을 다시 읽고 카드를 다시 청한다. */
    String ENTRY_OPENED = "simple_auth_entry_opened";
    /** 화면에 카드가 받지 못하는 칸이 있어 원격 화면의 로그인 카드를 띄웠다. */
    String REMOTE = "remote_screen";
    /** 비서가 적은 요소가 그 화면에 없거나 종류가 맞지 않는다. */
    String INVALID = "invalid_elements";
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
     * @return 이 인터페이스의 상태 가운데 하나. 원격 화면으로 넘긴 로그인 카드가 줄 없이 끝났으면 {@link BrowserLoginRequests} 의 그 상태다
     */
    String request(CurrentUser user, Long originExecutionId, String tabId, SimpleAuthRequest request, String guide);


    /**
     * 간편인증 칸 앞의 화면에서 비서가 짚고 확인을 지난 여는 항목 하나를 탭마다 한 번 누른다(chat-service-connection 설계 「PR8 간편인증 카드」 의 「여는 항목
     * 누르기」, 설계 DECISION14). 같은 실행과 탭의 카드가 있으면 누르지 않는다. 새 칸이 나오면 {@link #ENTRY_OPENED} 이고, 나오지 않았거나 이동과 새 창을 막았거나
     * 이미 누른 탭이면 원격 화면으로 넘긴다.
     *
     * @param identity 확인한 요소의 신원. 지금 화면의 같은 번호 요소가 이와 다르면 누르지 않는다({@link #INVALID})
     */
    String openEntry(CurrentUser user, Long originExecutionId, String tabId, String entry, List<Object> identity, String guide);
}
