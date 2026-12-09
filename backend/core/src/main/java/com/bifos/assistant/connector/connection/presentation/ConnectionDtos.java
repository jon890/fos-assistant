package com.bifos.assistant.connector.connection.presentation;

import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.AgentColor;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionsView;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorFieldSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOAuthSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOption;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPaymentContext;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.application.dto.ConnectorRestartSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorToolSummary;
import com.bifos.assistant.connector.connection.application.dto.ScheduledTaskState;
import com.bifos.assistant.connector.connection.application.dto.SpecialistAgent;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.application.dto.ConnectorChange;
import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import com.bifos.assistant.shared.contract.common.AgentBindingStatus;
import com.bifos.assistant.shared.contract.common.AgentConnectionResponse;
import com.bifos.assistant.shared.contract.common.ConnectionStatusView;
import com.bifos.assistant.shared.contract.common.SkippedSkillResponse;
import com.bifos.assistant.shared.contract.connectors.AuthView;
import com.bifos.assistant.shared.contract.connectors.AutoSpecialistStatus;
import com.bifos.assistant.shared.contract.connectors.AutoSpecialistView;
import com.bifos.assistant.shared.contract.connectors.BoundAgentStatus;
import com.bifos.assistant.shared.contract.connectors.BoundAgentView;
import com.bifos.assistant.shared.contract.connectors.ConnectionAuthMethod;
import com.bifos.assistant.shared.contract.connectors.ConnectionView;
import com.bifos.assistant.shared.contract.connectors.ConnectorChangeView;
import com.bifos.assistant.shared.contract.connectors.ConnectorFieldView;
import com.bifos.assistant.shared.contract.connectors.ConnectorLinkKind;
import com.bifos.assistant.shared.contract.connectors.ConnectorOAuthSummaryView;
import com.bifos.assistant.shared.contract.connectors.ConnectorReleaseTier;
import com.bifos.assistant.shared.contract.connectors.ConnectorToolApproval;
import com.bifos.assistant.shared.contract.connectors.ConnectorToolRisk;
import com.bifos.assistant.shared.contract.connectors.ConnectorToolView;
import com.bifos.assistant.shared.contract.connectors.ConnectorView;
import com.bifos.assistant.shared.contract.connectors.DetachedAgentResponse;
import com.bifos.assistant.shared.contract.connectors.OAuthRevokeStatus;
import com.bifos.assistant.shared.contract.connectors.OAuthRevokeView;
import com.bifos.assistant.shared.contract.connectors.OptionView;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStateView;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStatusView;
import com.bifos.assistant.shared.contract.connectors.SpecialistAgentResponse;
import com.bifos.assistant.shared.contract.connectors.StartUseCaseView;
import com.bifos.assistant.task.domain.type.TaskState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 커넥터 연결 경로의 요청과 응답 모양이다. 칸은 {@code docs/features/connectors/connector/flow.md} 의 「플러그인 연결 API」 와 같다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectionDtos {

    /** 칸 값을 담은 요청이다. 값에 비밀 원문이 있으므로 문자열 표현에 싣지 않는다. */
    public record ValuesRequest(Map<String, String> values) {
        @Override
        public String toString() {
            return "ValuesRequest[values=[REDACTED]]";
        }
    }


    private static ConnectorFieldView connectorFieldView(ConnectorFieldSummary value) {
        return new ConnectorFieldView(
            value.key(),
            value.label(),
            value.description(),
            value.secret(),
            value.required(),
            value.pattern(),
            value.hasOptions(),
            value.autoSelectSingle());
    }


    private static ConnectorToolView connectorToolView(ConnectorToolSummary value) {
        return new ConnectorToolView(
            value.name(),
            value.title(),
            switch (value.risk()) {
                case READ -> ConnectorToolRisk.READ;
                case SENSITIVE -> ConnectorToolRisk.SENSITIVE;
                case WRITE -> ConnectorToolRisk.WRITE;
                case DESTRUCTIVE -> ConnectorToolRisk.DESTRUCTIVE;
                case FINANCIAL -> ConnectorToolRisk.FINANCIAL;
                case PURCHASE -> ConnectorToolRisk.PURCHASE;
            },
            switch (value.approval()) {
                case NONE -> ConnectorToolApproval.NONE;
                case REQUIRED -> ConnectorToolApproval.REQUIRED;
                case ALWAYS -> ConnectorToolApproval.ALWAYS;
            },
            value.grant(),
            value.summary(),
            value.guarded());
    }


    private static BoundAgentView boundAgentView(BoundAgentSummary value) {
        return new BoundAgentView(
            value.agentCode(), value.agentName(), switch (value.status()) {
                case PENDING -> BoundAgentStatus.PENDING;
                case READY -> BoundAgentStatus.READY;
            }, value.restartRequired(), value.applyFailed(),
            value.skippedSkills().stream()
                .map(skipped -> new SkippedSkillResponse(skipped.name(), skipped.reasons()))
                .toList());
    }


    static ConnectorView connectorView(ConnectorSummary value) {
        return new ConnectorView(
            value.id(),
            value.title(),
            value.description(),
            value.appearance().icon(),
            value.appearance().link(),
            value.fields().stream().map(ConnectionDtos::connectorFieldView).toList(),
            value.tools().stream().map(ConnectionDtos::connectorToolView).toList(),
            connectionStatus(value.myStatus()),
            value.available(),
            value.bindings().stream().map(ConnectionDtos::boundAgentView).toList(),
            value.appearance().readmeUrl(),
            ConnectorLinkKind.fromValue(value.appearance().linkKind()),
            value.standardPlugin(),
            value.singleBinding(),
            value.ownerBrowser(),
            oauthSummary(value.oauth()),
            value.appearance().release().version(),
            changes(value.appearance().release().changes()),
            value.appearance().release().changelogUrl(),
            startUseCaseView(value.startUseCase()),
            value.needsShell(),
            ConnectorReleaseTier.fromValue(value.appearance().tier()));
    }


    private static StartUseCaseView startUseCaseView(ConnectorUseCase value) {
        return value == null ? null : new StartUseCaseView(value.id(), value.title(), value.prompt());
    }


    static OptionView optionView(ConnectorOption value) {
        return new OptionView(value.value(), value.label());
    }


    /** 등록과 「연결 다시 확인」 의 응답이다. 연결 뒤 전문 에이전트를 저절로 붙인 결과를 함께 준다. */
    static ConnectionView connectionView(ConnectionSnapshot value, AutoSpecialistResult auto, List<ScheduledTaskState> states) {
        return new ConnectionView(
            value.connectorId(),
            connectionStatus(value.status()),
            value.secretPrefixes(),
            value.values(),
            value.checkedAt(),
            value.bindings().stream().map(ConnectionDtos::boundAgentView).toList(),
            value.undeclaredTools(),
            value.listedTools(),
            value.readOnlyTools(),
            new AuthView(
                value.auth().usesOAuth() ? ConnectionAuthMethod.OAUTH : ConnectionAuthMethod.MANUAL, value.auth().provider(), value.auth().reconnectRequired()),
            oauthRevokeView(value.oauthRevoke()),
            autoSpecialistView(auto),
            states.stream().map(ConnectionDtos::scheduledTaskView).toList());
    }


    private static ScheduledTaskStateView scheduledTaskView(ScheduledTaskState task) {
        ScheduledTaskStatusView status = ScheduledTaskState.LIMIT_REACHED.equals(task.state())
            ? ScheduledTaskStatusView.LIMIT_REACHED
            : switch (TaskState.valueOf(task.state())) {
                case ACTIVE -> ScheduledTaskStatusView.ACTIVE;
                case PAUSED -> ScheduledTaskStatusView.PAUSED;
                case ARCHIVED -> ScheduledTaskStatusView.ARCHIVED;
            };
        return new ScheduledTaskStateView(task.key(), task.title(), status);
    }


    private static AutoSpecialistView autoSpecialistView(AutoSpecialistResult value) {
        return value == null ? null
            : new AutoSpecialistView(switch (value.status()) {
                case ATTACHED -> AutoSpecialistStatus.ATTACHED;
                case SKIPPED -> AutoSpecialistStatus.SKIPPED;
                case FAILED -> AutoSpecialistStatus.FAILED;
            }, value.agentCode(), value.agentName(), value.reason());
    }


    private static OAuthRevokeView oauthRevokeView(ConnectionOAuthRevoke value) {
        return value == null ? null
            : new OAuthRevokeView(switch (value.status()) {
                case REVOKED -> OAuthRevokeStatus.REVOKED;
                case FAILED -> OAuthRevokeStatus.FAILED;
            }, value.settingsUrl(), value.installSettingsUrl());
    }


    /**
     * 도구 호출 판정의 응답이다.
     *
     * @param decision {@code allow} 나 {@code block}
     * @param message {@code block} 일 때 모델에게 보일 글. {@code allow} 이면 빈 글이다
     * @param actionId 승인 요청 번호. 승인 요청을 만들지 않았으면 null
     * @param paymentContext 허용한 호출에 hook 이 도구 인자 {@code _fos_payment} 로 넣을 결제 넘기기 맥락. 없으면 칸이 없다
     * @param credential 허용한 호출에 hook 이 도구 인자 {@code _fos_credential} 로 넣을 일회용 값 표식
     * (docs/features/platform/user-secret-store/design.md 의 「값 표식」). 없으면 칸이 없다
     */
    public record ConnectorPolicyResponse(
        String decision,
        String message,
        @JsonProperty("action_id") String actionId,
        @JsonProperty("payment_context") @JsonInclude(JsonInclude.Include.NON_NULL) PaymentContextBody paymentContext,
        @JsonInclude(JsonInclude.Include.NON_NULL) String credential) {
        public static ConnectorPolicyResponse from(ConnectorPolicyAnswer value) {
            return from(value, null);
        }


        /** 허용 답에 일회용 값 표식을 더한다. 허용이 아니면 표식을 넣지 않는다. 표식은 문자열 표현에 넣지 않는다. */
        public static ConnectorPolicyResponse from(ConnectorPolicyAnswer value, String credential) {
            return new ConnectorPolicyResponse(
                value.allowed() ? "allow" : "block",
                value.message(),
                value.actionId() == null ? null : value.actionId().toString(),
                value.paymentContext() == null ? null : PaymentContextBody.from(value.paymentContext()),
                value.allowed() ? credential : null);
        }


        @Override
        public String toString() {
            return "ConnectorPolicyResponse[decision=" + decision + "]";
        }
    }

    /**
     * 결제 넘기기 맥락의 응답 모양이다. fos-ctx 가 정확한 키와 타입으로 읽어 그대로 인자에 넣는다. 금액은 원 단위 정수다.
     *
     * @param v 모양의 버전. 1
     * @param handedOffAtMs 결제 넘기기를 적은 시각의 밀리초 epoch
     */
    public record PaymentContextBody(
        int v,
        @JsonProperty("handed_off_at_ms") long handedOffAtMs,
        @JsonProperty("final_amount_krw") long finalAmountKrw,
        @JsonProperty("expected_total_krw") long expectedTotalKrw,
        String url) {
        static PaymentContextBody from(ConnectorPaymentContext value) {
            return new PaymentContextBody(1, value.handedOffAt().toEpochMilli(), value.finalAmountKrw(), value.expectedTotalKrw(),
                value.url());
        }
    }


    static AgentConnectionResponse agentConnectionResponse(AgentConnectionView value) {
        return new AgentConnectionResponse(
            value.connectorId(),
            value.title(),
            connectionStatus(value.connectionStatus()),
            value.bound(),
            value.status() == null ? null : switch (value.status()) {
                case PENDING -> AgentBindingStatus.PENDING;
                case READY -> AgentBindingStatus.READY;
            },
            value.restartRequired(),
            value.applyFailed(),
            value.toolCount(),
            value.skills(),
            value.skippedSkills().stream()
                .map(skipped -> new SkippedSkillResponse(skipped.name(), skipped.reasons()))
                .toList());
    }


    /**
     * 에이전트 하나의 연결 목록이다. 주인에게만 낸다. env 이름, 보관 파일 이름, 서버 이름은 담지 않는다.
     *
     * @param blockedReason 붙일 수 없는 까닭. 붙일 수 있으면 null 이다. {@code AGENT_NOT_PRIVATE}, {@code PRIMARY_AGENT}
     */
    public record AgentConnectionsResponse(List<AgentConnectionResponse> connections, String blockedReason) {
        static AgentConnectionsResponse from(AgentConnectionsView value) {
            return new AgentConnectionsResponse(
                value.connections().stream()
                    .map(ConnectionDtos::agentConnectionResponse)
                    .toList(),
                value.blockedReason());
        }
    }

    /**
     * 전문 에이전트를 만드는 요청이다. 소개 네 칸은 에이전트 소개 고치기와 같은 판정이다.
     *
     * @param detach 그 연결이 지금 붙은 다른 에이전트에서 모두 뗀다
     */
    public record SpecialistAgentRequest(String name, String description, String icon, AgentColor color, boolean detach) {
        AgentIntroduction toIntroduction() {
            return AgentIntroduction.of(name, description, icon, color);
        }
    }


    static SpecialistAgentResponse specialistAgentResponse(SpecialistAgent value) {
        return new SpecialistAgentResponse(
            value.agentCode(),
            value.agentName(),
            agentConnectionResponse(value.connection()),
            value.detachedFrom().stream()
                .map(agent -> new DetachedAgentResponse(agent.agentCode(), agent.agentName()))
                .toList());
    }


    /** 운영 정기 작업의 재시작 조회 응답이다. 칸의 뜻은 {@link ConnectorRestartSnapshot} 이 갖는다. */
    public record RestartResponse(long restartWaiting, Instant oldestWaitingSince, int runningExecutions) {
        static RestartResponse from(ConnectorRestartSnapshot value) {
            return new RestartResponse(value.restartWaiting(), value.oldestWaitingSince(), value.runningExecutions());
        }
    }


    private static ConnectorOAuthSummaryView oauthSummary(ConnectorOAuthSummary oauth) {
        return oauth == null ? null : new ConnectorOAuthSummaryView(oauth.provider(), oauth.ready(), oauth.fields(), oauth.settingsUrl(), oauth.installSettingsUrl());
    }


    private static List<ConnectorChangeView> changes(List<ConnectorChange> changes) {
        return changes == null ? null : changes.stream().map(change -> new ConnectorChangeView(change.version(), change.date(), change.items())).toList();
    }


    private static ConnectionStatusView connectionStatus(ConnectionStatus status) {
        return switch (status) {
            case DISCONNECTED -> ConnectionStatusView.DISCONNECTED;
            case PENDING -> ConnectionStatusView.PENDING;
            case READY -> ConnectionStatusView.READY;
        };
    }
}
