package com.bifos.assistant.hermes.domain;

import java.util.List;
import java.util.Map;

/**
 * 카탈로그가 내는 도구 하나의 정책 선언이다(ADR-049).
 *
 * <p>위험도와 승인 방식을 받은 글자 그대로 담는다. 뜻을 읽고 하한을 검사하는 것은 받는 쪽이 한다.
 *
 * @param risk 위험도 글. 응답에 없으면 null
 * @param approval 승인 방식 글. 응답에 없으면 null
 * @param title 사람에게 보일 이름. 선언하지 않았으면 null
 * @param grant 그 도구에 상시 허락을 줄 수 있는가(ADR-065). 옛 대시보드 plugin 은 이 칸을 내지 않고, 응답에 없으면 null
 * 이다. boolean 이 아닌 값은 거짓으로 읽는다
 * @param description 도구의 기능과 입력, 결과, 부작용을 설명하는 평문. 읽을 수 없으면 null
 * @param identifiers 승인 카드가 길이로 가리지 않을 식별자 인자의 이름(ADR-089). 응답에 없거나 읽을 수 없으면 빈 목록이다
 * @param argLabels 승인 카드 인자의 표시 이름. 정책과 분리하며 누락·불량 메타데이터는 빈 객체다
 * @param summary 화면에 보일 한두 문장의 요약. 설명과 같은 규칙으로 읽고, 읽을 수 없으면 null
 * @param outbound 데이터를 계정 밖의 사람에게 보내는 도구인가. 옛 대시보드 plugin 은 이 칸을 내지 않고, 응답에 없으면 null
 * 이다. boolean 이 아닌 값은 참으로 읽는다
 * @param conversationGrant 그 도구를 한 대화에서 계속 허용할 수 있다고 선언했는가(ADR-20261012 / conversation-grant). 옛 대시보드
 * plugin 은 이 칸을 내지 않고, 응답에 없으면 null 이다. boolean 이 아닌 값은 거짓으로 읽는다
 * @param attendedOnly 사람이 연 대화에서만 부를 수 있는 도구라고 선언했는가. 대시보드 plugin 은 참일 때만 내고, 응답에 없으면
 * 거짓이다. boolean 이 아닌 값은 참으로 읽는다
 * @param paymentContext 도구 판정이 허용할 때 그 대화의 결제 넘기기 맥락을 실어 달라고 선언했는가. 대시보드 plugin 은 참일 때만
 * 내고, 응답에 없거나 boolean 이 아니면 거짓이다. 거짓이면 맥락을 싣지 않을 뿐이다
 * @param replacesPending 그 도구의 새 승인 줄이 같은 사용자의 같은 도구의 앞선 승인 대기 줄을 닫는다고 선언했는가({@code "pending":
 * "replace"}). 대시보드 plugin 은 선언한 도구에만 내고, 응답에 없거나 {@code "replace"} 가 아니면 거짓이다. 거짓이면 앞 줄이 저마다
 * 남을 뿐이다
 * @param controlPlaneOnly Control Plane 에서만 부를 수 있는 도구인가
 * @param secretArguments 기록과 로그에서 값을 가릴 인자의 이름(ADR-20261225 / plugin-secret-arguments). 배열과 객체 안의 같은 이름도
 * 뜻한다. 선언하지 않았으면 빈 목록이고, 선언을 읽을 수 없으면 null 이다
 * @param scheduledWrite 사용자가 시키면 예약 작업이 해도 되는 쓰기라는 선언. 선언하지 않았거나 읽을 수 없으면 null 이고 닫힌 것이다
 * @param formulaFree 수식을 받지 않을 배열 인자의 이름. 선언하면 다른 인자의 글도 같은 규칙으로 본다. 선언하지 않았으면 null 이고, 선언을 읽을 수 없으면 빈 글이다
 * @param unmarkedRead 서버가 읽기나 쓰기 표시를 하나도 주지 않을 때 이 선언만으로 읽기로 열라고 했는가. 대시보드 plugin 은 참일 때만 내고, 응답에 없거나
 * boolean 이 아니면 거짓이다. 거짓이면 표시 없는 도구가 닫힐 뿐이다
 */
public record ConnectorTool(
    String name, String risk, String approval, String title, Boolean grant, List<String> identifiers, String description,
    Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant, boolean attendedOnly,
    boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly, List<String> secretArguments,
    ConnectorScheduledWrite scheduledWrite, String formulaFree, ConnectorCallConstraints callConstraints,
    boolean unmarkedRead) {

    public ConnectorTool {
        description = ConnectorToolDescription.read(description);
        summary = ConnectorToolDescription.read(summary);
        identifiers = identifiers == null ? List.of() : List.copyOf(identifiers);
        argLabels = ConnectorArgumentLabels.read(argLabels);
        secretArguments = secretArguments == null ? null : List.copyOf(secretArguments);
    }


    /** 표시 없는 도구를 읽기로 열라고 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly, List<String> secretArguments,
        ConnectorScheduledWrite scheduledWrite, String formulaFree, ConnectorCallConstraints callConstraints) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, controlPlaneOnly, secretArguments, scheduledWrite, formulaFree, callConstraints,
            false);
    }


    /** 호출 인자 제한을 선언하기 전의 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly, List<String> secretArguments,
        ConnectorScheduledWrite scheduledWrite, String formulaFree) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, controlPlaneOnly, secretArguments, scheduledWrite, formulaFree, null);
    }


    /** 수식을 받지 않는 인자를 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly, List<String> secretArguments,
        ConnectorScheduledWrite scheduledWrite) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, controlPlaneOnly, secretArguments, scheduledWrite, null);
    }


    /** 예약 작업에 여는 선언이 없는 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly, List<String> secretArguments) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, controlPlaneOnly, secretArguments, null);
    }


    /** 비밀 인자를 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending, boolean controlPlaneOnly) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, controlPlaneOnly, List.of());
    }


    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext, boolean replacesPending) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, replacesPending, false);
    }


    /** 앞선 승인 대기 줄을 닫는다고 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly, boolean paymentContext) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, paymentContext, false);
    }


    /** 결제 넘기기 맥락을 받지 않는 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant,
        boolean attendedOnly) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant,
            attendedOnly, false);
    }


    /** 사람이 없는 실행을 막는 선언이 없는 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary, Boolean outbound, Boolean conversationGrant) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, outbound, conversationGrant, false);
    }


    /** 화면용 요약이 없는 카탈로그다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, Boolean outbound, Boolean conversationGrant) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, null, outbound, conversationGrant);
    }


    /** 화면용 요약과 대화 허락을 선언하는 칸을 내지 않는 옛 카탈로그다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, Boolean outbound) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, null, outbound, null);
    }


    /** 밖으로 나가는지와 대화 허락을 내지 않는 옛 카탈로그다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels, String summary) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, summary, null, null);
    }


    /** 화면용 요약이 없는 옛 카탈로그다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description, Map<String, String> argLabels) {
        this(name, risk, approval, title, grant, identifiers, description, argLabels, (String)null);
    }


    /** 표시 이름이 없는 옛 카탈로그다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers,
        String description) {
        this(name, risk, approval, title, grant, identifiers, description, Map.of());
    }


    /** 상세 설명을 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant, List<String> identifiers) {
        this(name, risk, approval, title, grant, identifiers, null);
    }


    /** 식별자 인자를 선언하지 않은 도구다. */
    public ConnectorTool(String name, String risk, String approval, String title, Boolean grant) {
        this(name, risk, approval, title, grant, List.of());
    }
}
