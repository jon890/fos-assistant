package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 누르기 도구가 다른 화면 도구와 같은 글로 답하려고 쓰는 도구 결과다. 화면 도구가 구현한다. */
public interface BrowserClickReplies {

    /** 도구가 도는 도중 사람이 쥐어 끝난 결과다. 아직 쓰는 중이면 기다리게 하고, 이미 마쳤으면 화면부터 읽고 이어 하라고 답한다. */
    Map<String, Object> humanHeld(McpCaller caller, String done);


    /** 그 탭에서 조작이 성공했다. */
    void screenActed(McpCaller caller, String tabId);


    /** 브라우저를 쓸 수 없다는 결과다. */
    Map<String, Object> unavailable();


    /** 화면 동작의 실패를 자원 부족 신호로 센 뒤 만든 결과다. */
    Map<String, Object> cdpFailure(McpCaller caller, RuntimeException ex, String done);


    /** 화면을 읽지 못한 까닭의 결과다. */
    Map<String, Object> readFailure(PageReadStatus read);


    /** 화면을 읽지 못한 까닭과 그동안 만난 창의 결과다. */
    Map<String, Object> readFailure(PageReadStatus read, PageDialogs dialogs);


    /** 앞 화면이 보낸 요청에 사이트가 아직 답하지 않아 누르지 않은 결과다. */
    Map<String, Object> clickWaiting(PageDialogs dialogs);


    /** 비서가 답할 수 있는 창이면 그렇게 표시한다. 창을 결과에 담기 전에 부른다. */
    PageDialogs offered(McpCaller caller, PageDialogs dialogs);


    /** 확인 창이 떠 있어 하지 못했거나 누르다 멈춘 결과다. */
    Map<String, Object> dialogOpen(PageDialogs dialogs, boolean acted);


    /** 아직 아무 주소도 열지 않은 빈 화면이면 주소를 열라는 결과다. */
    Optional<Map<String, Object>> blankScreen(String url);


    /** 맡은 구매 탭이면 비서가 읽을 때와 같은 구매용 읽기로 다시 읽은 화면이다. 그런 탭이 아니면 받은 화면 그대로다. */
    ScreenRead observedView(McpCaller caller, ScreenRead screen, List<OwnedSite> sites);


    /**
     * 맡은 구매의 주문서를 purchase 없이 조작한 결과다. 결제를 확정할 수 없는 단계만 하고, 단추는 누르지 않고 까닭을 알린다.
     *
     * @param screen 일반 읽기로 읽은 화면
     * @param observed {@link #observedView} 로 읽은 화면
     * @param money 비서가 적은 누르기의 결과. 이 값을 받지 않는 누르기 도구면 null 이다
     */
    Map<String, Object> orderSheet(McpCaller caller, ScreenRead screen, ScreenRead observed, List<PageStep> steps, boolean handoff,
        MoneyPress money);
}
