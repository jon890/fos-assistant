package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import java.util.Set;

/**
 * 커넥터 도구 하나에 선언된 정책이다(ADR-049).
 *
 * @param title 사람에게 보일 이름. 선언하지 않았으면 null
 * @param grantable 그 도구에 상시 허락을 줄 수 있는가(ADR-065). 거짓이면 유효한 허락이 남아 있어도 호출마다 승인을
 * 받는다
 * @param identifiers 승인 카드가 길이로 가리지 않을 식별자 인자의 이름(ADR-089). 승인을 받는 도구만 가질 수 있다
 * @param conversationGrantable 그 도구를 한 대화에서 계속 허용할 수 있는가(ADR-20261012 / conversation-grant). 선언이 연
 * 도구만 참이다
 * @param attendedOnly 사람이 연 대화에서만 부를 수 있는가. 먼저 살펴보기와 예약 작업처럼 사람이 없는 실행의 호출은 판정이
 * 거절한다
 * @param paymentContext 판정이 허용할 때 그 대화의 결제 넘기기 맥락을 답에 싣는가
 * @param replacesPending 새 승인 줄을 만들 때 같은 사용자의 같은 연결, 같은 도구의 앞선 {@code PENDING} 줄을 닫는가. 승인을 받는
 * 도구만 참일 수 있다
 * @param secretArguments 기록과 로그에서 값을 가릴 인자의 이름(ADR-20261225 / plugin-secret-arguments). 배열과 객체 안의 같은 이름도 뜻한다
 * @param scheduledWrite 사용자가 시키면 예약 작업이 해도 되는 쓰기의 선언. 없으면 null 이고 닫힌 도구다. 이 값만으로 쓰기가 열리지 않는다
 * @param formulaFree 수식을 받지 않을 배열 인자의 이름. 선언하면 다른 인자의 글도 같은 규칙으로 본다. 선언하지 않았으면 null 이고 인자의 내용을 보지 않는다
 * @param unmarkedRead 원격 서버가 읽기나 쓰기 표시를 하나도 주지 않은 도구를 이 선언만으로 여는가. {@code READ} 도구만 참일 수 있다
 */
public record ToolPolicy(
    ToolRisk risk,
    ToolApproval approval,
    String title,
    boolean grantable,
    Set<String> identifiers,
    boolean conversationGrantable,
    boolean attendedOnly,
    boolean paymentContext,
    boolean replacesPending,
    Set<String> secretArguments,
    ConnectorScheduledWrite scheduledWrite,
    String formulaFree,
    boolean unmarkedRead) {

    public ToolPolicy {
        identifiers = identifiers == null ? Set.of() : Set.copyOf(identifiers);
        secretArguments = secretArguments == null ? Set.of() : Set.copyOf(secretArguments);
    }


    /** 사용자의 지시가 시켰을 때 예약 작업에 열어도 되는 도구인가. 되돌릴 수 있는 쓰기를 선언한 {@code WRITE} 도구만 그렇다. */
    public boolean opensForDirectedRun() {
        return risk == ToolRisk.WRITE && scheduledWrite != null;
    }


    /** 수식을 받지 않는 인자를 선언하지 않은 도구다. */
    public ToolPolicy(ToolRisk risk, ToolApproval approval, String title, boolean grantable, Set<String> identifiers,
        boolean conversationGrantable, boolean attendedOnly, boolean paymentContext, boolean replacesPending, Set<String> secretArguments,
        ConnectorScheduledWrite scheduledWrite) {
        this(risk, approval, title, grantable, identifiers, conversationGrantable, attendedOnly, paymentContext, replacesPending,
            secretArguments, scheduledWrite, null, false);
    }


    /** 앞선 승인 대기 줄을 닫지 않는 도구다. */
    public ToolPolicy(ToolRisk risk, ToolApproval approval, String title, boolean grantable, Set<String> identifiers,
        boolean conversationGrantable, boolean attendedOnly, boolean paymentContext) {
        this(risk, approval, title, grantable, identifiers, conversationGrantable, attendedOnly, paymentContext, false, Set.of(), null);
    }


    /** 결제 넘기기 맥락을 받지 않는 도구다. */
    public ToolPolicy(ToolRisk risk, ToolApproval approval, String title, boolean grantable, Set<String> identifiers,
        boolean conversationGrantable, boolean attendedOnly) {
        this(risk, approval, title, grantable, identifiers, conversationGrantable, attendedOnly, false);
    }


    /** 사람이 없는 실행을 막는 선언이 없는 도구다. */
    public ToolPolicy(
        ToolRisk risk, ToolApproval approval, String title, boolean grantable, Set<String> identifiers, boolean conversationGrantable) {
        this(risk, approval, title, grantable, identifiers, conversationGrantable, false);
    }


    /** 대화 허락을 선언하지 않은 도구다. 대화 허락은 선언한 도구에만 연다. */
    public ToolPolicy(ToolRisk risk, ToolApproval approval, String title, boolean grantable, Set<String> identifiers) {
        this(risk, approval, title, grantable, identifiers, false);
    }


    /** 식별자 인자를 선언하지 않은 도구다. */
    public ToolPolicy(ToolRisk risk, ToolApproval approval, String title, boolean grantable) {
        this(risk, approval, title, grantable, Set.of());
    }
}
