package com.bifos.assistant.connector.connection.presentation;

import com.bifos.assistant.connector.connection.application.dto.ScheduledTaskState;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.AgentColor;
import com.bifos.assistant.connector.connection.application.dto.ConnectorRestartSnapshot;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionsView;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.ConnectorFieldSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOAuthSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOption;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPaymentContext;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorToolSummary;
import com.bifos.assistant.connector.connection.application.dto.SpecialistAgent;
import com.bifos.assistant.hermes.application.dto.ConnectorChange;
import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 커넥터 연결 경로의 요청과 응답 모양이다. 칸은 {@code docs/features/connectors/connector/README.md} 의 「플러그인 연결 API」 와 같다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectionDtos {

    /** 칸 값을 담은 요청이다. 값에 비밀 원문이 있으므로 문자열 표현에 싣지 않는다. */
    public record ValuesRequest(Map<String, String> values) {
        @Override
        public String toString() {
            return "ValuesRequest[values=[REDACTED]]";
        }
    }

    public record ConnectorFieldView(
        String key,
        String label,
        String description,
        boolean secret,
        boolean required,
        String pattern,
        boolean hasOptions,
        boolean autoSelectSingle) {
        static ConnectorFieldView from(ConnectorFieldSummary value) {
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
    }

    /**
     * 위험도와 승인 방식은 enum 이름 그대로 낸다.
     *
     * @param grant 그 도구에 상시 허락을 줄 수 있는가
     * @param guarded 금융 보호 선언이 준비 도구와 승인 카드로 여는 도구인가
     */
    public record ConnectorToolView(
        String name, String title, String risk, String approval, boolean grant, String summary, boolean guarded) {
        /** 요약이 없는 옛 응답과 호환하는 생성자다. */
        public ConnectorToolView(String name, String title, String risk, String approval, boolean grant) {
            this(name, title, risk, approval, grant, null, false);
        }


        static ConnectorToolView from(ConnectorToolSummary value) {
            return new ConnectorToolView(
                value.name(),
                value.title(),
                value.risk().name(),
                value.approval().name(),
                value.grant(),
                value.summary(),
                value.guarded());
        }
    }

    /**
     * 연결이 붙은 에이전트 하나다. 상태는 enum 이름 그대로 낸다.
     *
     * @param restartRequired 그 에이전트의 profile 이 공유 gateway 재시작을 기다린다
     * @param applyFailed 자동 반영이 실패했다
     * @param skippedSkills 이 에이전트에 설치하지 못한 에이전트용 스킬과 까닭 낱말. {@link AgentConnectionResponse} 와 같은 꼴이다
     */
    public record BoundAgentView(
        String agentCode, String agentName, String status, boolean restartRequired, boolean applyFailed,
        List<SkippedSkillResponse> skippedSkills) {
        static BoundAgentView from(BoundAgentSummary value) {
            return new BoundAgentView(
                value.agentCode(), value.agentName(), value.status().name(), value.restartRequired(), value.applyFailed(),
                value.skippedSkills().stream()
                    .map(skipped -> new SkippedSkillResponse(skipped.name(), skipped.reasons()))
                    .toList());
        }
    }

    /**
     * 카탈로그의 커넥터 하나와 내 연결 상태다.
     *
     * @param icon 검증을 통과한 아이콘의 data URL. 없거나 틀렸으면 null
     * @param link 검증을 통과한 {@code https://} 링크. 없거나 틀렸으면 null
     * @param standardPlugin {@code assistant.json} 이 없는 표준 플러그인인가. 화면이 「모든 도구를 쓸 때마다 확인」 안내를 보인다
     * @param singleBinding 연결 하나를 에이전트 하나에만 붙이는가. 전문 에이전트 만들기 화면이 떼기 칸을 켠 채 잠근다
     * @param version 운영에 설치된 플러그인 버전. 없거나 틀렸거나 운영 목록에서 빠진 연결이면 null
     * @param changes 새것부터 최근 1~3개 버전의 바뀐 점. 없으면 null
     * @param changelogUrl 전체 변경 기록의 {@code https://} 주소. 없으면 null
     * @param startUseCase 연결 완료 안내의 시작 단추가 쓰는 사례. 고르지 않았으면 null
     * @param needsShell 셸이 필요한 플러그인인가. 연결 완료 안내가 전문 에이전트의 셸 상태를 읽는다
     * @param tier {@code stable} 또는 {@code experimental}. 화면이 안정과 실험 구역을 고른다. 운영 목록에서 빠진 연결은 실험이다
     */
    public record ConnectorView(
        String id,
        String title,
        String description,
        String icon,
        String link,
        List<ConnectorFieldView> fields,
        List<ConnectorToolView> tools,
        String myStatus,
        boolean available,
        List<BoundAgentView> bindings,
        String readmeUrl,
        String linkKind,
        boolean standardPlugin,
        boolean singleBinding,
        boolean ownerBrowser,
        ConnectorOAuthSummary oauth,
        String version,
        List<ConnectorChange> changes,
        String changelogUrl,
        StartUseCaseView startUseCase,
        boolean needsShell,
        String tier) {
        static ConnectorView from(ConnectorSummary value) {
            return new ConnectorView(
                value.id(),
                value.title(),
                value.description(),
                value.appearance().icon(),
                value.appearance().link(),
                value.fields().stream().map(ConnectorFieldView::from).toList(),
                value.tools().stream().map(ConnectorToolView::from).toList(),
                value.myStatus().name(),
                value.available(),
                value.bindings().stream().map(BoundAgentView::from).toList(),
                value.appearance().readmeUrl(),
                value.appearance().linkKind(),
                value.standardPlugin(),
                value.singleBinding(),
                value.ownerBrowser(),
                value.oauth(),
                value.appearance().release().version(),
                value.appearance().release().changes(),
                value.appearance().release().changelogUrl(),
                StartUseCaseView.from(value.startUseCase()),
                value.needsShell(),
                value.appearance().tier());
        }
    }

    /** 시작 단추의 사례다. 누르면 화면이 {@code prompt} 를 기본 대화에 보낸다. */
    public record StartUseCaseView(String id, String title, String prompt) {
        static StartUseCaseView from(ConnectorUseCase value) {
            return value == null ? null : new StartUseCaseView(value.id(), value.title(), value.prompt());
        }
    }

    public record OptionView(String value, String label) {
        static OptionView from(ConnectorOption value) {
            return new OptionView(value.value(), value.label());
        }
    }

    /**
     * 재시작 대기는 연결이 아니라 붙은 에이전트마다 {@code bindings} 에 있다.
     *
     * <p>{@code listedTools} 와 {@code readOnlyTools} 는 표준 플러그인 연결의 마지막 확인에서 받은 도구 수와 그 가운데 읽기 표시가 있는
     * 수다. 표준 플러그인이 아니거나 확인하기 전이면 null 이다.
     */
    public record ConnectionView(
        String connectorId,
        String status,
        Map<String, String> secretPrefixes,
        Map<String, String> values,
        Instant checkedAt,
        List<BoundAgentView> bindings,
        int undeclaredTools,
        Integer listedTools,
        Integer readOnlyTools,
        AuthView auth,
        OAuthRevokeView oauthRevoke,
        AutoSpecialistView autoSpecialist,
        List<ScheduledTaskState> scheduledTasks) {
        static ConnectionView from(ConnectionSnapshot value) {
            return from(value, null);
        }


        /** 등록과 「연결 다시 확인」 의 응답이다. 연결 뒤 전문 에이전트를 저절로 붙인 결과를 함께 준다. */
        static ConnectionView from(ConnectionSnapshot value, AutoSpecialistResult auto) {
            return new ConnectionView(
                value.connectorId(),
                value.status().name(),
                value.secretPrefixes(),
                value.values(),
                value.checkedAt(),
                value.bindings().stream().map(BoundAgentView::from).toList(),
                value.undeclaredTools(),
                value.listedTools(),
                value.readOnlyTools(),
                new AuthView(
                    value.auth().usesOAuth() ? "oauth" : "manual", value.auth().provider(), value.auth().reconnectRequired()),
                OAuthRevokeView.from(value.oauthRevoke()),
                AutoSpecialistView.from(auto),
                List.of());
        }


        /** 그 플러그인이 선언한 정기 작업의 상태를 더한다(docs/features/proactive/spending-review/design.md 의 「연결이 만든 작업의 수명」). */
        ConnectionView withScheduledTasks(List<ScheduledTaskState> states) {
            return new ConnectionView(connectorId, status, secretPrefixes, values, checkedAt, bindings, undeclaredTools, listedTools,
                readOnlyTools, auth, oauthRevoke, autoSpecialist, List.copyOf(states));
        }
    }

    /**
     * 연결 뒤 전문 에이전트를 저절로 붙인 결과다. {@code status} 는 {@code ATTACHED}, {@code SKIPPED}, {@code FAILED} 다. 등록과 확인 응답에만 있고
     * 그 밖의 연결 응답에서는 null 이다.
     */
    public record AutoSpecialistView(String status, String agentCode, String agentName, String reason) {
        static AutoSpecialistView from(AutoSpecialistResult value) {
            return value == null ? null
                : new AutoSpecialistView(value.status().name(), value.agentCode(), value.agentName(), value.reason());
        }
    }

    /**
     * 단추 연결을 해제할 때 서비스 쪽 허락을 취소한 결과다. {@code status} 는 {@code revoked} 나 {@code failed} 다. {@code failed} 면
     * 화면이 {@code settingsUrl} 로 직접 거두는 길을 안내한다. {@code installSettingsUrl} 은 앱 설치를 지울 수 있는 화면이다.
     */
    public record OAuthRevokeView(String status, String settingsUrl, String installSettingsUrl) {
        static OAuthRevokeView from(ConnectionOAuthRevoke value) {
            return value == null ? null
                : new OAuthRevokeView(value.status().name().toLowerCase(Locale.ROOT), value.settingsUrl(), value.installSettingsUrl());
        }
    }

    /** 연결 방식이다. {@code method} 는 {@code oauth} 나 {@code manual} 이고 {@code provider} 는 단추 연결에만 있다. */
    public record AuthView(String method, String provider, boolean reconnectRequired) {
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

    /**
     * 에이전트 하나에서 본 연결 하나다. 상태는 enum 이름 그대로 내고, 붙어 있지 않으면 {@code status} 가 null 이다.
     *
     * @param toolCount 커넥터가 선언한 도구 수
     * @param skills 붙이면 그 profile 에 설치할 수 있는 스킬 이름. 에이전트용 스킬도 들어 있다
     * @param skippedSkills 이 에이전트에 설치하지 못한 에이전트용 스킬과 까닭 낱말. 붙어 있지 않으면 빈 목록이다
     */
    public record AgentConnectionResponse(
        String connectorId,
        String title,
        String connectionStatus,
        boolean bound,
        String status,
        boolean restartRequired,
        boolean applyFailed,
        int toolCount,
        List<String> skills,
        List<SkippedSkillResponse> skippedSkills) {
        static AgentConnectionResponse from(AgentConnectionView value) {
            return new AgentConnectionResponse(
                value.connectorId(),
                value.title(),
                value.connectionStatus().name(),
                value.bound(),
                value.status() == null ? null : value.status().name(),
                value.restartRequired(),
                value.applyFailed(),
                value.toolCount(),
                value.skills(),
                value.skippedSkills().stream()
                    .map(skipped -> new SkippedSkillResponse(skipped.name(), skipped.reasons()))
                    .toList());
        }
    }

    /**
     * 설치하지 못한 에이전트용 스킬 하나다.
     *
     * @param reasons {@code terminal_off}, {@code sandbox_unregistered}, {@code sandbox_env_missing}, {@code name_taken}. 대시보드가
     * 낱말을 더하면 그대로 낸다
     */
    public record SkippedSkillResponse(String name, List<String> reasons) {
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
                    .map(AgentConnectionResponse::from)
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

    /** 연결을 뗀 에이전트 하나다. */
    public record DetachedAgentResponse(String agentCode, String agentName) {
    }

    /**
     * 전문 에이전트를 만든 결과다.
     *
     * @param connection 새 에이전트에서 본 그 연결
     * @param detachedFrom 그 연결을 뗀 다른 에이전트들
     */
    public record SpecialistAgentResponse(
        String agentCode,
        String agentName,
        AgentConnectionResponse connection,
        List<DetachedAgentResponse> detachedFrom) {
        static SpecialistAgentResponse from(SpecialistAgent value) {
            return new SpecialistAgentResponse(
                value.agentCode(),
                value.agentName(),
                AgentConnectionResponse.from(value.connection()),
                value.detachedFrom().stream()
                    .map(agent -> new DetachedAgentResponse(agent.agentCode(), agent.agentName()))
                    .toList());
        }
    }

    /** 운영 정기 작업의 재시작 조회 응답이다. 칸의 뜻은 {@link ConnectorRestartSnapshot} 이 갖는다. */
    public record RestartResponse(long restartWaiting, Instant oldestWaitingSince, int runningExecutions) {
        static RestartResponse from(ConnectorRestartSnapshot value) {
            return new RestartResponse(value.restartWaiting(), value.oldestWaitingSince(), value.runningExecutions());
        }
    }
}
