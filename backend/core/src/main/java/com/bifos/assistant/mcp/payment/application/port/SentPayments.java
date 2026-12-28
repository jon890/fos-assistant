package com.bifos.assistant.mcp.payment.application.port;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Set;

/**
 * 비서가 보낸 결제와 그 결제의 화면을 기억하는 포트다. 구현은 {@code connector.payment} 가 갖는다
 * (docs/features/browser/browser-runtime/design.md 의 「결제를 보낸 뒤의 인증 화면」). 주소는 해시로만 주고받는다. 트랜잭션 밖에서 부른다.
 */
public interface SentPayments {

    /** 그 사용자가 보낸 결제 가운데 화면의 기억이 남은 것이다. 나중에 보낸 것이 앞이다. 결제를 확인했거나 보내지 않은 것은 없다. */
    List<SentPayment> of(AgentExecution caller);


    /** 그 결제의 탭에서 본 주소를 지금 시도에 적는다. 적지 못하면 예외다. */
    void remember(AgentExecution caller, Long rootId, String browser, String address);


    /** 주문 내역이나 완료로 판단한 화면의 주소를 그 사용자의 모든 결제에서 뺀다. */
    void forget(AgentExecution caller, String address);


    /** 비서가 방금 읽은 화면이 주문 내역이나 결제 완료 화면인가. 판단 호출을 한 번 한다. 판단하지 못했으면 거짓이다. */
    boolean settledScreen(AgentExecution caller, Long rootId, PageRead read);


    /**
     * 보낸 결제 하나다.
     *
     * @param browser 결제를 보낸 브라우저의 표시
     * @param addresses 그 결제의 탭에서 본 주소의 해시
     */
    record SentPayment(Long rootId, String browser, Set<String> addresses, State state) {
        public SentPayment {
            addresses = Set.copyOf(addresses);
        }


        public boolean awaiting() {
            return state == State.AWAITING;
        }
    }

    /** 부른 일에서 본 그 결제의 상태다. */
    enum State {
        /** 이 일이 보낸 결제이고 결과를 기다린다 */
        AWAITING,
        /** 다른 일이 보낸 결제이고 결과를 기다린다 */
        OTHER,
        /** 결과를 확인하지 못하고 닫았거나 할 일로 내렸다 */
        CLOSED,
        /** 결제되지 않은 것을 확인했다. 탭을 묶지 않지만, 그 확인을 되돌리면 다시 묶는다 */
        UNPAID
    }
}
