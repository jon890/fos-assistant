package com.bifos.assistant.connector.action.domain.type;

/**
 * 화면 넘기기를 닫은 까닭이다. 맡긴 일 카드가 끝 상태를 정할 때 읽는다(docs/features/chat/mobile-default-chat/design.md 의 「맡긴 일 카드의 상태
 * 모델」). DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다.
 */
public enum HandoffOutcome {
    /** 「다 했어요」 로 닫았고 이어 간다. */
    DONE,
    /**
     * 로그인됐는지 확인하지 못한 로그인 카드를 「이대로 이어서 할게요」 로 닫았다. {@link #DONE} 처럼 이어 가지만 로그인된 사이트로 남기지 않는다
     * (docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」).
     */
    DONE_UNCONFIRMED,
    /**
     * 사람은 플러그인 연결을 마쳤고 비서가 그 플러그인을 쓸 준비가 끝나기를 서버가 기다린다. 준비가 끝나면 {@link #DONE} 으로 바꾸고 이어 간다
     * (docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
     */
    AWAITING_READY,
    /** 「그만할래요」 나 「사지 않을래요」 로 닫았다. */
    STOPPED,
    /** 「다 했어요」 로 닫았지만 남긴 탭이나 연결이 없어 이어 가지 않았다. */
    UNAVAILABLE,
    /** 같은 플러그인이 새 넘기기를 냈다. 새 넘기기가 같은 카드에 보인다. */
    SUPERSEDED,
    /** 같은 플러그인의 다음 호출이 넘기기 없이 끝났다. */
    PLUGIN_SUCCEEDED,
    /** Control Plane 이 저장한 로그인으로 다시 로그인해 같은 실행이 이어 갔다. 사람 손이 필요 없었다(in-chat-login 설계 「PR3 같은 실행 안에서 이어 가기」). */
    RELOGGED,
    /**
     * 대화가 넘어가 이어 가지 않고 닫았다. 카드의 단추를 눌렀을 때 이어 갈 화면은 없지만 사람이 이미 다음 메시지를 보냈다. 실패가 아니고 카드를 낸 turn 의 상태가 카드의 끝 상태를 정한다(docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인
     * 카드」). 준비를 기다리던 연결이면 다른 글에 답하는 비서가 그 일을 안내받았거나, 답을 받지 못한 글이 한도까지 남아 서버가 이어 가지 않는다.
     * 안내받은 비서가 준비 뒤에 이어 가기로 정하면 그 답이 끝난 뒤 {@link #AWAITING_READY} 로 되돌린다.
     */
    MOVED_ON,
    /**
     * 하위 작업의 막힌 주문서 준비 넘기기를 「다시 하기」 로 닫았다. 그 하위 작업이 같은 카드와 같은 준비 권한으로 주문서 준비를 처음부터 다시 한다
     * (docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」).
     */
    RETRY,
    /** 로그인 조작 기한이 지났다. */
    LOGIN_EXPIRED,
    /** 기다리던 일이 이미 끝났다. */
    INVALID,
    /**
     * 결제 넘기기를 사람이 30분 동안 열지 않아 결제 할 일로 내렸다. 결제는 끝나지 않았고 할 일의 「지금 하기」 가 이어 간다
     * (docs/features/connectors/payment-handoff/design.md 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」).
     */
    DEFERRED,
    /**
     * 맡은 에이전트가 이 연결 없이도 맡은 일을 이어 갈 수 있다고 보고해 연결 넘기기를 닫았다. 사람 손이 필요 없고 이어 갈 글도 없다
     * (docs/features/agent/multi-task-card/design.md 의 「필요 없는 연결 카드」).
     */
    NOT_NEEDED;


    /** 사람이 마쳤다고 닫아 멈춘 일을 이어 가는 까닭인가. 로그인이 확인됐다는 뜻은 아니다. 열려 있어 까닭이 없으면(null) 거짓이다. */
    public static boolean continues(HandoffOutcome outcome) {
        return outcome == DONE || outcome == DONE_UNCONFIRMED;
    }


    /** 사람이 카드에서 할 일을 마쳤는가. {@link #continues} 에 플러그인이 준비되기를 기다리는 것을 더한다. */
    public static boolean finished(HandoffOutcome outcome) {
        return continues(outcome) || outcome == AWAITING_READY;
    }
}
