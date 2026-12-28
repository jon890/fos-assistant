package com.bifos.assistant.connector.offer.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;

/** 같은 일에서 사람에게 넘긴 주문서 때문에 새 후보 카드를 받지 않을지와 앞선 결제가 어떻게 됐는지 묻는다. 판정은 저장한 결제 상태로 하고 결제 쪽이 갖는다. */
public interface HandedSheets {

    /**
     * 새 카드를 받지 않을 까닭이다. 받아도 되면 비어 있다. 사용자 줄을 잠근 트랜잭션 안에서 부른다.
     *
     * @param differentOrder 비서가 사용자가 닫은 결제와 다른 주문이라고 밝혔는가. 정리되지 않은 주문서가 있으면 밝혀도 거절한다
     */
    Optional<String> refusal(AgentExecution caller, boolean differentOrder);


    /** 앞선 확인에서 이번 주문인지 애매했는데 사용자가 카드에서 다른 주문이라고 고르지 않아 새 카드를 받지 않을 까닭이다. 받아도 되면 비어 있다. */
    Optional<String> doubtRefusal(AgentExecution caller);


    /**
     * 승인한 뒤 주문서를 돌려받아 그 승인으로는 결제하지 못하는 구매의 앞 승인을 거둔다. 돌려받은 뒤 주문 내역에 이 주문이 없음을 확인했고 사용자가 질문에 답했을 때만 거둔다.
     * 사용자 줄을 잠근 트랜잭션 안에서 부른다.
     *
     * @return 거두지 않은 까닭과 비서가 다음에 할 일이다. 거뒀으면 비어 있다
     */
    Optional<String> withdrawHanded(AgentExecution caller);


    /** 이 일에서 앞서 고른 뒤 넘긴 화면 가운데 주문 내역으로 확인하지 않은 것이 있으면 비서에게 줄 사실이다. 없으면 비어 있다. */
    Optional<String> unknownPayment(Long userId, Long conversationId, Long subtaskId);


    /** 사용자가 그만뒀거나 마쳤다고 한 앞선 결제를 새 카드에 알릴 글이다. 다른 메시지로 부탁한 구매도 본다. 없으면 비어 있다. */
    Optional<String> closedNote(AgentExecution caller);


    /** 그 결제 묶음의 결제를 내역에서 확인했는가. 보내기만 했거나 결과를 모르면 아니다. */
    boolean paid(Long paymentRootId);
}
