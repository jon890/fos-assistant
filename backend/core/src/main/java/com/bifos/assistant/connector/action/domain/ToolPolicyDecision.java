package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.util.Optional;

/**
 * 커넥터 도구 호출 하나의 판정이다(ADR-049).
 *
 * <p>판정은 DB 와 Hermes 를 모르는 {@link #decide} 하나가 한다. 예약 작업 발화의 호출만 그 답을 {@link #forScheduledRun} 으로 한 번 더 본다. 조건을 위에서부터 차례로 보고 처음 맞는 것으로 정하며, 조건과
 * 그 순서는 {@link #decide} 의 코드가 갖는다. 모델이 준 인자의 내용은 판정에 들어가지 않는다. 선언이 없는 표준 플러그인 도구는 쓰기로 취급한다.
 *
 * @param denyReason {@code DENIED} 일 때만 있다
 * @param risk 판정에 쓴 위험도. 정책을 읽지 못했거나 연결이 준비되지 않았거나 선언이 없어 거절한 호출은 null
 * @param approval 판정에 쓴 승인 방식. 위와 같을 때 null
 */
public record ToolPolicyDecision(
    ActionDecision decision, ActionDenyReason denyReason, ToolRisk risk, ToolApproval approval) {


    /** 승인 줄에 원문으로 둘 수 있는 인자 글의 UTF-8 바이트 상한이다. */
    public static final int MAX_ARGS_BYTES = 16 * 1024;

    /** 도구를 선언하지 않는 manifest 판이다. */
    private static final int LEGACY_SCHEMA = 1;

    /** {@code assistant.json} 이 없어 도구를 선언하지 않는 표준 플러그인의 schema 값이다(ADR-20261101 / plugin-without-assistant-json). */
    private static final int STANDARD_SCHEMA = 3;

    /** 호출한 실행이 바깥 서비스에 어디까지 쓸 수 있는지다. 저장하지 않는다. */
    public enum CheckBoundary {
        /** 사람이 시작한 실행의 호출이다. 보통 판정을 그대로 한다. */
        NOT_CHECK,
        /** 살펴보기 밖의, 사람이 시작하지 않아 보기만 하는 실행(예약 작업)이다. 위험도가 {@code READ} 인 도구만 받고 승인 방식은 보지 않는다. */
        VIEW_ONLY,
        /** 사용자가 단추로 연 살펴보기 트리다. 승인 방식이 {@code none} 인 도구만 받는다. */
        READ_ONLY,
        /** 사람이 시작하지 않은 살펴보기 트리다. 위험도가 {@code READ} 이고 승인 방식이 {@code none} 인 도구만 받는다. 승인 없이 되는 쓰기도 막는다. */
        READ_RISK_ONLY
    }


    /** manifest 를 읽지 못했을 때다. */
    public static ToolPolicyDecision policyUnavailable() {
        return denied(ActionDenyReason.POLICY_UNAVAILABLE, null);
    }


    /** 대화 허락이 없는 호출이다. 뜻은 {@link #decide(ConnectionStatus, boolean, int, Optional, boolean, boolean, int, CheckBoundary)} 와 같다. */
    public static ToolPolicyDecision decide(
        ConnectionStatus connectionStatus,
        boolean ownServerTool,
        int schema,
        Optional<ToolPolicy> declared,
        boolean granted,
        int argsBytes,
        CheckBoundary boundary) {
        return decide(connectionStatus, ownServerTool, schema, declared, granted, false, argsBytes, boundary);
    }


    /** 읽기 표시를 보지 않는 호출이다. 뜻은 {@link #decide(ConnectionStatus, boolean, int, Optional, boolean, boolean, boolean, int, CheckBoundary)} 와 같다. */
    public static ToolPolicyDecision decide(
        ConnectionStatus connectionStatus,
        boolean ownServerTool,
        int schema,
        Optional<ToolPolicy> declared,
        boolean granted,
        boolean conversationGranted,
        int argsBytes,
        CheckBoundary boundary) {
        return decide(connectionStatus, ownServerTool, schema, declared, granted, conversationGranted, false, argsBytes, boundary);
    }


    /**
     * @param ownServerTool 등록 이름이 그 커넥터의 MCP 서버가 낸 도구의 것인가. 아니면 판과 상관없이 선언 없는 도구다
     * @param schema manifest 의 판. 선언하지 않은 도구를 호출마다 묻는 {@code schema: 2}({@code default_tool_policy: ask})는 부르는 쪽이
     * 표준 플러그인의 값(3)으로 바꿔 넘긴다. 선언한 도구는 값과 상관없이 선언으로 판정한다
     * @param declared 그 도구의 선언. manifest 에 없으면 빈 값
     * @param granted 이전 호출자와의 호환을 위해 받는 상시 허락 값이다
     * @param conversationGranted 이전 호출자와의 호환을 위해 받는 대화 허락 값이다
     * @param readOnlyMarked 이전 호출자와의 호환을 위해 받는 읽기 표시 값이다
     * @param argsBytes 인자 글의 UTF-8 바이트 수
     * @param boundary 호출한 실행의 쓰기 경계. 뜻은 {@link CheckBoundary} 가 갖는다
     */
    public static ToolPolicyDecision decide(
        ConnectionStatus connectionStatus,
        boolean ownServerTool,
        int schema,
        Optional<ToolPolicy> declared,
        boolean granted,
        boolean conversationGranted,
        boolean readOnlyMarked,
        int argsBytes,
        CheckBoundary boundary) {
        return decide(connectionStatus, ownServerTool, schema, declared, granted, conversationGranted, readOnlyMarked, argsBytes,
            boundary, false);
    }


    /**
     * 사람이 없는 실행인지까지 보는 판정이다. 나머지 인자의 뜻은 위와 같다.
     *
     * @param unattended 호출한 실행의 트리 루트가 사람이 없는 실행(먼저 살펴보기, 예약 작업)인가. 참이면 {@link
     * ToolPolicy#attendedOnly()} 도구를 거절한다
     */
    public static ToolPolicyDecision decide(
        ConnectionStatus connectionStatus,
        boolean ownServerTool,
        int schema,
        Optional<ToolPolicy> declared,
        boolean granted,
        boolean conversationGranted,
        boolean readOnlyMarked,
        int argsBytes,
        CheckBoundary boundary,
        boolean unattended) {
        if (connectionStatus != ConnectionStatus.READY) {
            return denied(ActionDenyReason.NOT_READY, null);
        }
        // 도구를 선언하지 않는 판이 쓰기로 읽어 주는 것은 그 커넥터의 MCP 서버가 낸 도구뿐이다.
        if (!ownServerTool || (declared.isEmpty() && schema != LEGACY_SCHEMA && schema != STANDARD_SCHEMA)) {
            return denied(ActionDenyReason.UNDECLARED, null);
        }
        // 선언 없는 도구는 무엇을 하는지 알 수 없어 읽기 실행에서 허용하지 않는다.
        // 위험도와 승인 방식을 비워, 쓰기라서가 아니라 읽기인지 알 수 없어 막았다고 알리게 한다.
        if (declared.isEmpty() && boundary != CheckBoundary.NOT_CHECK) {
            return denied(ActionDenyReason.READ_ONLY_RUN, null);
        }
        ToolPolicy policy = declared.orElseGet(
            () -> new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false));
        if (policy.risk() == ToolRisk.FINANCIAL || policy.risk() == ToolRisk.PURCHASE) {
            return denied(ActionDenyReason.RISK_NOT_OPEN, policy);
        }
        // 사람이 연 대화에서만 부르라고 선언한 도구는 사람이 없는 실행에서 승인 줄도 만들지 않는다. 선언으로만 알 수 있어
        // 선언 없음 뒤에 보고, 살펴보기의 읽기 경계보다 먼저 본다. 읽기 도구도 막는다.
        if (unattended && policy.attendedOnly()) {
            return denied(ActionDenyReason.ATTENDED_ONLY, policy);
        }
        // 사람이 시작하지 않은 실행은 바깥 서비스를 읽기만 한다. 승인 없이 되는 쓰기도 막고 카드로 제안하게 한다(open-agent-tools 설계 「제안만 하는 실행」).
        if ((boundary == CheckBoundary.VIEW_ONLY || boundary == CheckBoundary.READ_RISK_ONLY) && policy.risk() != ToolRisk.READ) {
            return denied(ActionDenyReason.READ_ONLY_RUN, policy);
        }
        // 살펴보기는 승인 필요한 도구를 막는다. manifest 는 READ 도구에도 required 나 always 를 선언할 수 있어 위험도만 보면 통과한다. 그래서 승인 방식까지 본다.
        if ((boundary == CheckBoundary.READ_ONLY || boundary == CheckBoundary.READ_RISK_ONLY) && policy.approval() != ToolApproval.NONE) {
            return denied(ActionDenyReason.READ_ONLY_RUN, policy);
        }
        if (argsBytes > MAX_ARGS_BYTES) {
            return denied(ActionDenyReason.ARGS_TOO_LARGE, policy);
        }
        return new ToolPolicyDecision(ActionDecision.ALLOWED, null, policy.risk(), policy.approval());
    }


    /**
     * 예약 작업 발화의 호출이면 읽기만 하는 실행이라 거절한 쓰기 가운데 플러그인이 예약 작업에 연 도구만 사람에게 묻는 것으로 바꾼다. 발화 번호가 있는
     * 호출에만 부른다.
     *
     * <p>{@link #decide} 의 다른 거절은 그대로다. 그래서 돈이 움직이는 도구, 되돌리기 어려운 도구, 선언 없는 도구, 사람이 연 대화에서만 쓰는 도구는
     * 저장된 허용을 읽기 전에 거절된다. 다른 사람에게 보내는 도구는 선언을 읽을 때({@code ConnectorToolPolicies}) 이미 닫힌다.
     */
    public ToolPolicyDecision forScheduledRun(Optional<ToolPolicy> declared, int argsBytes, CheckBoundary boundary) {
        boolean opened = denyReason == ActionDenyReason.READ_ONLY_RUN && boundary == CheckBoundary.VIEW_ONLY && risk == ToolRisk.WRITE
            && declared.map(ToolPolicy::scheduledWrite).isPresent();
        if (!opened) {
            return this;
        }
        if (argsBytes > MAX_ARGS_BYTES) {
            return denied(ActionDenyReason.ARGS_TOO_LARGE, declared.get());
        }
        return new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, risk, approval);
    }


    /** 사람에게 물을 예약 작업의 호출을 켜 둔 허용으로 통과시킨다. */
    public ToolPolicyDecision allowedByScheduledGrant() {
        if (decision != ActionDecision.NEEDS_APPROVAL) {
            throw new IllegalStateException("only a NEEDS_APPROVAL decision can be allowed by a scheduled grant");
        }
        return new ToolPolicyDecision(ActionDecision.ALLOWED, null, risk, approval);
    }


    private static ToolPolicyDecision denied(ActionDenyReason reason, ToolPolicy policy) {
        return new ToolPolicyDecision(
            ActionDecision.DENIED,
            reason,
            policy == null ? null : policy.risk(),
            policy == null ? null : policy.approval());
    }
}
