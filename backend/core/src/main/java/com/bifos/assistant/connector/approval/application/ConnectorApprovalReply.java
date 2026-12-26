package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 승인 줄에 대한 hook 응답을 조립한다. 승인 여부와 실행 가능 여부는 호출하는 서비스가 판정한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ConnectorApprovalReply {
    /**
     * 승인 카드를 띄운 판정 답의 첫머리다. Hermes 는 막힌 호출의 글도 {@code mcp_} 도구 결과처럼 외부 데이터 표시로 감싸므로,
     * 모델은 공통 실행 지침(trusted)이 설명한 이 표시로 Control Plane 의 판정임을 알아본다. 지침의 글과 같아야 한다.
     */
    static final String PENDING_MARKER = "[승인 대기]";
    /**
     * 모델이 읽는 승인 대기 안내다. 번호는 사용자에게 읽어 주지 않는다.
     * 승인 카드에서 허락하면 저장한 인자로 한 번 실행하고 결과가 같은 대화의 다음 turn 으로 온다({@link ConnectorActionResultSource}).
     */
    private static final String APPROVAL_MESSAGE = PENDING_MARKER + " 오류가 아니다. 이 동작은 사용자의 승인이 필요하다. 승인 요청 번호는 %s 다. "
        + "대화 화면에 승인 카드가 떴으니 사용자에게 거기서 승인해 달라고 알린다. 번호는 사용자에게 말하지 않는다. "
        + "같은 도구를 다시 부르지 않는다. 승인하면 저장한 인자 그대로 한 번 실행되고 결과가 이 대화로 온다.";

    /**
     * 예약 작업의 승인 줄 안내다. 한 번에 옮길 수 있는 수가 정해진 도구는 여러 번 나눠 부르므로, 남은 대상은 이어서 부르게 한다. 카드가 이미 물으므로 같은 일을
     * 할 일로 또 남기지 않게 한다.
     */
    private static final String SCHEDULED_APPROVAL_MESSAGE = PENDING_MARKER + " 오류가 아니다. 이 동작은 아직 실행되지 않았고, 사용자에게 묻는 승인 카드가 대화 화면에 떴다. "
        + "승인 요청 번호는 %s 다. 번호는 사용자에게 말하지 않는다. "
        + "같은 인자로는 다시 부르지 말고 남은 대상은 이어서 부른다. 이 일은 할 일로 남기지 않는다. "
        + "사용자가 허용하면 저장한 인자 그대로 실행되고 결과가 이 대화로 온다.";

    /** 대화 없이 돈 실행은 승인 카드가 뜰 화면이 없다. 승인받을 수 있다고 약속하지 않는다. */
    private static final ToolFailureText APPROVAL_WITHOUT_CONVERSATION_MESSAGE = ToolFailureText.askUser(
        "이 동작은 사용자의 승인이 필요하다. 승인 요청 번호는 %s 다. 이 실행은 대화가 없어 승인받을 화면이 없으므로 실행되지 않는다. 같은 도구를 다시 부르지 않는다.");


    static ConnectorPolicyAnswer of(ConnectorAction action) {
        String message = action.conversationId() == null ? APPROVAL_WITHOUT_CONVERSATION_MESSAGE.text()
            : action.scheduledRunId() == null ? APPROVAL_MESSAGE : SCHEDULED_APPROVAL_MESSAGE;
        return new ConnectorPolicyAnswer(false, String.format(message, action.publicId()), action.publicId());
    }
}
