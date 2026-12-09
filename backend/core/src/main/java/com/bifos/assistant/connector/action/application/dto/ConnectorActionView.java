package com.bifos.assistant.connector.action.application.dto;

import com.bifos.assistant.browser.lock.application.dto.BrowserQueueView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.hermes.application.dto.ConnectorArgumentLabels;
import java.time.Instant;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 주인에게 보이는 승인 줄이다(ADR-050). 인자와 결과를 담으므로 주인 밖에는 내지 않는다.
 *
 * @param actionId 승인 요청 번호. 공개 식별자다
 * @param toolName 원래 도구 이름. 확인하지 못한 호출은 null
 * @param title 사람에게 보일 이름. 카탈로그의 선언에 이름이 없거나 카탈로그를 읽지 못했으면 고정 문구다. 도구의 원래
 * 이름은 내부 값이라 여기 싣지 않는다
 * @param argsJson 승인할 인자. 비밀처럼 보이는 값은 가린 글이다. 커넥터가 식별자로 선언한 칸은 길이로 가리지
 * 않는다(ADR-089). 실행은 저장한 원문으로 한다
 * @param grantAllowed 승인하면서 상시 허락을 줄 수 있는 도구인가. 승인 줄에 저장하지 않고 줄을 읽을 때의 카탈로그로
 * 본다(ADR-065)
 * @param hiddenArgs 답을 기다리는 줄이고, 상시 허락을 닫은 도구이며, {@code argsJson} 에 가려진 글이 있는가. 참이면
 * 승인할 수 없다(ADR-065)
 * @param argLabels 지금 카탈로그가 선언한 표시 이름 중 가린 인자에 그대로 남은 원래 키의 이름. 실행 인자와 가림에는 쓰지 않는다
 * @param conversationGrantAllowed 승인하면서 이 대화에서 계속 허용할 수 있는 도구인가. 줄을 읽을 때의 카탈로그로
 * 본다(ADR-20261012 / conversation-grant)
 * @param acknowledgedAt 결과를 모르는 줄을 주인이 확인한 시각. 확인하지 않았으면 null
 * @param browserQueue 승인한 실행이 브라우저 차례를 기다리는 모양. 승인 단추의 응답에만 있고 기다리지 않으면 null
 * (docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」)
 */
public record ConnectorActionView(
    UUID actionId,
    String connectorId,
    String toolName,
    String title,
    ToolRisk risk,
    ActionStatus status,
    String argsJson,
    String resultText,
    String errorCode,
    Instant createdAt,
    Instant expiresAt,
    boolean grantAllowed,
    boolean hiddenArgs,
    Map<String, String> argLabels,
    boolean conversationGrantAllowed,
    Instant acknowledgedAt,
    BrowserQueueView browserQueue) {

    public ConnectorActionView {
        argLabels = ConnectorArgumentLabels.visible(argLabels, argsJson);
    }


    /** 브라우저 차례를 모르는 기존 호출과 호환한다. */
    public ConnectorActionView(UUID actionId, String connectorId, String toolName, String title, ToolRisk risk,
        ActionStatus status, String argsJson, String resultText, String errorCode, Instant createdAt,
        Instant expiresAt, boolean grantAllowed, boolean hiddenArgs, Map<String, String> argLabels, boolean conversationGrantAllowed,
        Instant acknowledgedAt) {
        this(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
            expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, acknowledgedAt, null);
    }


    /** 같은 줄에 브라우저 차례를 기다리는 모양을 붙인다. */
    public ConnectorActionView withBrowserQueue(BrowserQueueView queue) {
        return new ConnectorActionView(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
            expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, acknowledgedAt, queue);
    }


    /** 확인 시각을 모르는 기존 호출과 호환한다. */
    public ConnectorActionView(UUID actionId, String connectorId, String toolName, String title, ToolRisk risk,
        ActionStatus status, String argsJson, String resultText, String errorCode, Instant createdAt,
        Instant expiresAt, boolean grantAllowed, boolean hiddenArgs, Map<String, String> argLabels, boolean conversationGrantAllowed) {
        this(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
            expiresAt, grantAllowed, hiddenArgs, argLabels, conversationGrantAllowed, null);
    }


    /** 대화 허락을 모르는 기존 호출과 호환한다. */
    public ConnectorActionView(UUID actionId, String connectorId, String toolName, String title, ToolRisk risk,
        ActionStatus status, String argsJson, String resultText, String errorCode, Instant createdAt,
        Instant expiresAt, boolean grantAllowed, boolean hiddenArgs, Map<String, String> argLabels) {
        this(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
            expiresAt, grantAllowed, hiddenArgs, argLabels, false);
    }


    /** 표시 이름이 없는 기존 호출과 호환한다. */
    public ConnectorActionView(UUID actionId, String connectorId, String toolName, String title, ToolRisk risk,
        ActionStatus status, String argsJson, String resultText, String errorCode, Instant createdAt,
        Instant expiresAt, boolean grantAllowed, boolean hiddenArgs) {
        this(actionId, connectorId, toolName, title, risk, status, argsJson, resultText, errorCode, createdAt,
            expiresAt, grantAllowed, hiddenArgs, Map.of());
    }


    /** 선언한 이름이 없는 도구를 사용자에게 부르는 말이다. */
    public static final String UNNAMED_TITLE = "이름 없는 동작";


    /**
     * @param declared 카탈로그가 선언한 그 도구의 정책. 선언이 없거나 카탈로그를 읽지 못했으면 빈 값
     * @param grantable 지금 카탈로그로 볼 때 그 도구에 상시 허락을 줄 수 있는가
     * @param hiddenArgs 가려진 글이 있어 승인할 수 없는 줄인가
     */
    public static ConnectorActionView from(
        ConnectorAction action, Optional<ToolPolicy> declared, boolean grantable, boolean hiddenArgs) {
        return from(action, declared, grantable, hiddenArgs, Map.of(), false);
    }


    /**
     * 표시 이름은 현재 카탈로그에서 받으며 정책과 가림에는 쓰지 않는다.
     *
     * @param conversationGrantable 지금 카탈로그로 볼 때 그 도구를 한 대화에서 계속 허용할 수 있는가
     */
    public static ConnectorActionView from(ConnectorAction action, Optional<ToolPolicy> declared,
        boolean grantable, boolean hiddenArgs, Map<String, String> argLabels, boolean conversationGrantable) {
        return from(action, action.argsJson(), declared, grantable, hiddenArgs, argLabels, conversationGrantable);
    }


    /**
     * 위와 같고 카드에 보일 인자를 따로 받는다. Control Plane 동작이 서버가 만든 실행 칸을 뺀 인자를 넘긴다.
     *
     * @param argsJson 가리기 전의 보일 인자
     */
    public static ConnectorActionView from(ConnectorAction action, String argsJson, Optional<ToolPolicy> declared,
        boolean grantable, boolean hiddenArgs, Map<String, String> argLabels, boolean conversationGrantable) {
        return new ConnectorActionView(
            action.publicId(),
            action.connectorId(),
            action.toolName(),
            titleOf(declared),
            action.risk(),
            action.status(),
            ToolDetailRedactor.redactArguments(argsJson, identifiersOf(declared)),
            action.resultText(),
            action.errorCode(),
            action.createdAt(),
            action.expiresAt(),
            action.grantAllowed() && grantable,
            hiddenArgs,
            argLabels,
            action.conversationGrantAllowed() && conversationGrantable,
            action.acknowledgedAt());
    }


    /**
     * 승인 카드가 길이로 가리지 않을 식별자 인자의 이름이다(ADR-089). 승인 줄의 가림과 승인할 수 있는지의 판정이 같은
     * 규칙을 쓰도록 둘 다 이 규칙을 부른다.
     *
     * @param declared 카탈로그가 선언한 그 도구의 정책. 선언이 없거나 카탈로그를 읽지 못했으면 빈 값
     */
    public static Set<String> identifiersOf(Optional<ToolPolicy> declared) {
        return declared.map(ToolPolicy::identifiers).orElse(Set.of());
    }


    /**
     * 사람에게 보일 도구 제목이다. 승인 카드와 알림이 같은 제목을 쓰도록 둘 다 이 규칙을 부른다.
     *
     * @param declared 카탈로그가 선언한 그 도구의 정책. 선언이 없거나 카탈로그를 읽지 못했으면 빈 값
     * @return 선언의 제목. 없거나 공백이면 {@link #UNNAMED_TITLE}
     */
    public static String titleOf(Optional<ToolPolicy> declared) {
        return declared.map(ToolPolicy::title)
            .filter(declaredTitle -> !declaredTitle.isBlank())
            .orElse(UNNAMED_TITLE);
    }
}
