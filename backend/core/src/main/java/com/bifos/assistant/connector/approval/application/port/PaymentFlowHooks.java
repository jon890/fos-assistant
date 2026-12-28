package com.bifos.assistant.connector.approval.application.port;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 승인, 주문서, 넘기기가 결제 묶음 전이를 부르는 포트다. 상태 전이 메서드는 사용자와 결제 묶음을 잠근 트랜잭션 안에서 부른다. 읽기 전용
 * {@link #cardOutcomes} 는 잠금 없이 읽는다. {@link #finished} 와 {@link #givenBack} 은 사용자 잠금과 트랜잭션을 직접 잡으므로 트랜잭션 밖에서 부른다. 구현은 맨 위
 * 하위 기능 {@code connector.payment} 의 {@code PaymentFlows} 이다 (docs/features/connectors/payment-handoff/design.md 의 DECISION37).
 */
public interface PaymentFlowHooks {

    /**
     * 승인 결제가 본인 확인을 요구해 인증 넘기기를 열었다. 묶음이 없으면 이 승인 줄을 첫 줄로 묶음을 만들고, 이미 묶음에 든 승인 줄이면 그 묶음을
     * {@code HANDED} 로 보낸다.
     *
     * @param firstClaim 이 승인의 첫 claim 소비 시각. 새 묶음의 주문 하한이다
     */
    void authHanded(ConnectorAction approval, Instant firstClaim, Instant now);


    /**
     * 결제 넘기기의 마침 단추가 눌렸다. 제출 전 그만두기는 일을 멈추고, 제출 뒤에는 결과를 확인한다.
     *
     * @param done 사람이 "끝냈어요" 를 눌렀으면 참, "못 했어요" 면 거짓
     */
    FinishResult finished(ConnectorAction handoff, boolean done);


    /**
     * 결제 넘기기를 카드 단추가 아닌 길로 닫는다. 사람이 응답한 것으로 닫고 주문 내역만 읽는다. 이 길에는 돈이 오가는 동작이 없으므로 화면을 판단해 확정
     * 단추를 누르지 않고, 사람이 직접 결제했을 수 있으므로 주문서도 그만둔 것으로 끝내지 않는다(docs/features/browser/browser-lock/design.md 의 DECISION19).
     */
    FinishResult givenBack(ConnectorAction handoff);


    /**
     * 일을 그만두거나 놓으면서 결제 묶음의 열린 넘기기를 닫는다. 이미 결제를 제출하고 인증을 기다리던 묶음은 같은 트랜잭션에서 결과 모름으로 닫고 대화에 주문 내역을
     * 확인하라고 안내한다. 이어 갈 실행이 없어 그대로 두면 아무도 결과를 확인하지 않는다. 제출 전 주문서와 승인 줄의 인증은 넘기기만 닫는다.
     *
     * @param handoff 결제 묶음에 든 넘기기 줄
     * @param releaseTab 남긴 탭도 닫는가
     * @return 이 호출이 닫았으면 참. 사람이 먼저 닫았으면 묶음을 바꾸지 않고 거짓이다
     */
    boolean abandoned(ConnectorAction handoff, boolean releaseTab, HandoffOutcome outcome);


    /**
     * 새 승인 카드의 주문서를 처음 읽었다. 같은 범위에 새 승인을 기다리는 묶음이 있고 상품이 같으면 그 묶음에 카드를 붙이고 묶음 번호를 돌려준다.
     *
     * @param subtaskId 준비를 부른 실행의 하위 작업. 없으면 null
     * @param expiry 카드의 만료 시각. 묶음의 기다림 시각이 된다
     */
    Optional<Long> reapproving(Long userId, Long subtaskId, Long conversationId, String product, Instant expiry);


    /** 붙은 카드를 승인해 승인 줄을 만들었다. 묶음이 아직 새 승인을 기다리면 그 승인 줄을 묶음의 지금 시도로 넣는다. */
    void approvedForPayment(Long rootId, ConnectorAction approval);


    /** 카드가 붙은 묶음을 닫을 수 있는지 본다. 마지막 승인 줄의 상태와 까닭으로 정한다. */
    void reapprovalEnded(Long rootId, EndReason why);


    /** 인증 기다림이 묶음 밖에서(수명 일정, 브라우저 꺼짐) 결과 모름으로 끝났다. 그 승인 줄이 지금 시도인 넘김 상태의 묶음을 결과 모름으로 닫는다. */
    void authenticationEnded(Long rootId, Long approvalActionId);


    /**
     * 수명 일정이 인증 기다림을 끝내려 한다(30분이 지났거나 남긴 탭의 브라우저가 꺼짐). 그 승인 줄이 지금 시도인 넘김 상태의 인증 묶음이고 사람이 한 번도 넘겨받은
     * 화면을 열지 않았으면 결과 모름 대신 묶음을 결제 할 일로 내리고 참을 돌려준다(docs/features/connectors/payment-handoff/design.md 의 DECISION33). 참이면
     * 부르는 쪽은 승인 줄을 결과를 단정하지 않는 글로 끝내고 탭 확인 넘기기를 열지 않는다. 거짓이면 지금처럼 결과 모름으로 끝낸 뒤
     * {@link #authenticationEnded} 를 부른다.
     */
    boolean authenticationEnding(Long rootId, Long approvalActionId);


    /**
     * 맡긴 일 카드가 따를 결제 묶음의 상태다. 묶음이 할 일로 내려가 있거나, 한 번이라도 내렸던 묶음이 끝났을 때만 값이 있다
     * (docs/features/connectors/payment-handoff/design.md 의 「맡긴 일 카드와 보드(PR2)」). 잠그지 않고 읽는다.
     *
     * @return 묶음 첫 줄 번호마다의 카드 상태. 따를 것이 없는 묶음은 빠진다
     */
    Map<Long, CardOutcome> cardOutcomes(Collection<Long> rootIds);


    /**
     * 열린 결제 넘기기 가운데 만료된 인증 화면 대신 결제 단추를 다시 눌러 새로 띄운 것과 다시 연 주문서다. 넘겨받은 화면이 새로 띄운 까닭을 보일 때 읽는다(스펙 DECISION25).
     * 넘기기의 {@code note} 는 확인 안내나 닫은 결제의 글이 쓸 수 있어 따로 알린다. 잠그지 않고 읽는다.
     *
     * @param handoffs 결제 묶음에 든 열린 넘기기 줄
     * @return 새로 띄운 넘기기의 줄 번호
     */
    Set<Long> reopenedPayments(Collection<ConnectorAction> handoffs);


    /**
     * 비서가 사람의 승인으로 결제를 이미 보낸 뒤 넘긴 결제 넘기기({@code PAYMENT})다. 카드가 결제 전이라고 안내하지 않게 한다. 결제를 보내기 전에 넘긴 주문서와 사람이 직접 결제하는
     * 화면은 넣지 않는다. 잠그지 않고 읽는다.
     *
     * @param handoffs 결제 묶음에 든 열린 넘기기 줄
     * @return 결제를 보낸 넘기기의 줄 번호
     */
    Set<Long> sentPayments(Collection<ConnectorAction> handoffs);


    /** 결제를 보낸 카드에서 사람이 승인한 예매 회차를 넘기기 줄 번호별로 준다. 보내기 전에 넘긴 주문서와 예매가 아닌 줄, 읽지 못한 줄은 넣지 않는다. */
    Map<Long, String> approvedShowtimes(Collection<ConnectorAction> handoffs);


    /**
     * 실행 줄 정리({@code settleAll})가 끊긴 승인 줄을 끝냈다. 그 승인 줄이 지금 시도인 다시 누르기 중({@code RESUBMITTING}) 묶음을 결과 모름으로 닫는다. 서버가 살아
     * 있는 동안 결과 저장이 실패해 남은 묶음을 다음 기동까지 두지 않으려는 것이다(설계 「기동 정리」 표의 {@code RESUBMITTING} 줄).
     */
    void resubmitInterrupted(Long rootId, Long approvalActionId);


    /** 결제 넘기기를 닫은 결과다. */
    enum FinishResult {
        ALREADY_CLOSED,
        CHECKING,
        STOPPED
    }

    /** 맡긴 일 카드가 따를 결제 묶음의 상태다. */
    enum CardOutcome {
        /** 할 일로 내려가 있다. 카드는 "나중에 하기로 했어요" 다. */
        DEFERRED,
        /** 할 일을 끝냄으로 닫았거나 결제 완료를 확인했다. 카드는 끝남이다. */
        SUCCEEDED,
        /** 결과를 모른다. */
        FAILED,
        /** 할 일을 그만뒀거나 결제를 그만뒀다. */
        STOPPED
    }

    /** 카드가 붙은 묶음을 닫는 까닭이다. */
    enum EndReason {
        /** 승인한 결제가 끝났다. 금액이 바뀐 실패는 다시 연 카드를 기다린다. */
        SETTLED,
        /** 사람이 카드를 정했거나 카드가 만료됐다. */
        FINAL
    }
}
