package com.bifos.assistant.mcp.payment.application.port;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;

/**
 * 결제 뒤 정리 중인 묶음의 넘긴 탭에서 팝업 거절 단추 하나를 카드 없이 누르게 하는 포트다. 구현은 {@code connector.payment} 가 갖는다
 * (docs/features/connectors/payment-handoff/design.md 의 「확정 단추(REQ5)와 팝업(REQ6)」, DECISION19). 화면 조작 도구가 로그인 화면 거절 다음, 구매 탭
 * 허락 앞에서 묻는다. 트랜잭션 밖에서 부른다.
 */
public interface PaymentPopupGrant {

    /**
     * 그 탭의 조작을 판정한다.
     *
     * @param caller 조작을 부른 실행. 그 대화의 묶음만 보고, 화면을 돌려받은 뒤 승인한 구매이거나 다른 요청이 넘긴 화면을 떠나 쓰는 탭이면 정리 기록을 적용하지 않는다
     * @param read 비서가 조작하려는 탭을 방금 읽은 결과
     * @param steps 비서가 고른 조작 단계
     */
    Decision decide(AgentExecution caller, String tabId, PageRead read, List<PageStep> steps);


    /** 그 탭이 정리 중인 묶음의 넘긴 탭인가. 그러면 보낸 결제의 탭이어도 거절 단추를 {@link #decide} 로 판정한다. */
    default boolean wrapping(AgentExecution caller, String tabId) {
        return false;
    }


    /** 돌려받아 정리 중인 화면이 이 대화에 있는가. 그러면 주소를 열기 전에 탭의 지금 주소를 알아 {@link #opened} 에 준다. */
    default boolean guarding(AgentExecution caller) {
        return false;
    }


    /**
     * 비서가 그 탭에 주소를 열었다. 돌려받은 화면을 다른 주소로 떠났으면 다른 요청이 그 탭을 다시 쓸 수 있게 적어 둔다. 같은 주소를 다시 열었거나 앞 주소를 모르면 떠난 것으로 치지
     * 않고, 떠났다가 그 주소로 돌아오면 적은 것을 지운다.
     *
     * @param before 열기 전 그 탭의 주소. 모르면 null
     * @param requested 비서가 열려던 주소
     * @param arrived 도착한 주소
     */
    default void opened(AgentExecution caller, String tabId, String before, String requested, String arrived) {
    }


    /** 판정이다. */
    enum Decision {
        /** 정리 중인 묶음의 넘긴 탭이 아니거나, 그 뒤 승인한 구매나, 넘긴 화면을 떠난 새 요청이 다시 쓰는 탭이다. 지금 순서대로 구매 탭 허락으로 간다 */
        NONE,
        /** 판단이 고른 거절 단추와 같다. 카드 없이 한 번 누른다 */
        ALLOW,
        /** 넘긴 탭이지만 누르지 않는다. 사람에게 넘긴다 */
        REFUSE
    }
}
