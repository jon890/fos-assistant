package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Map;

/**
 * 「내 브라우저」 의 화면 조작 승인 카드를 띄운다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 승인 줄은 {@code connector} 가
 * 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다. 탭 열기와 닫기는 카드 없이 한다
 * (docs/features/profile-browser-sync/design.md 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 *
 * <p>돌려주는 표의 {@code status} 가 {@link #REQUESTED} 면 카드를 띄운 것이고, 아니면 카드 없이 끝난 까닭이다.
 */
public interface BrowserTabRequests {
    /** 카드를 띄웠다. 아직 아무것도 바뀌지 않았다. */
    String REQUESTED = "approval_requested";
    /** 같은 실행의 같은 요청 카드가 이미 끝났다. */
    String CLOSED = "closed";
    /** 넣을 글의 일부가 카드에서 가려져 사람이 다 볼 수 없다. */
    String TEXT_NOT_DISPLAYABLE = "text_not_displayable";


    /** 한 탭에서 할 누르기와 글자 넣기를 묶은 카드를 띄운다. 단계는 호출자가 방금 읽은 화면과 맞춰 보았다. */
    Map<String, Object> requestAct(CurrentUser user, Long originExecutionId, BrowserActRequest request);
}
