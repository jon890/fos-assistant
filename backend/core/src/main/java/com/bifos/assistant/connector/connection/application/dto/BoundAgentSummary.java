package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.shared.config.RemovedConnectors;
import java.time.Instant;
import java.util.List;

/**
 * 연결이 붙은 에이전트 하나와 그 바인딩의 상태다. 외부 서비스 연결 화면이 「이 연결을 쓰는 에이전트」 로 보인다.
 *
 * @param restartRequired 그 에이전트의 profile 이 공유 gateway 재시작을 기다린다
 * @param applyFailed 자동 반영이 실패했다(스펙 DECISION10)
 * @param removed 없앤 플러그인의 연결이다. 자동 반영 상태와 상관없이 쓸 수 없다
 * @param skippedSkills 마지막으로 성공한 설치가 이 에이전트에 설치하지 못한 에이전트용 스킬과 까닭. 연결 완료 안내의 기능 제한 안내와
 * 시작 단추가 쓴다(docs/features/connectors/career-evidence/design.md 의 「전문 에이전트의 셸」)
 * @param installStalled 첫 설치 호출이 실패해 멈춰 있다({@link ConnectorBinding#installStalled}). 화면 응답에는 넣지 않는다
 */
public record BoundAgentSummary(
    String agentCode, String agentName, BindingStatus status, boolean restartRequired, boolean applyFailed,
    boolean removed, List<SkippedSkill> skippedSkills, boolean installStalled) {

    public BoundAgentSummary {
        skippedSkills = skippedSkills == null ? List.of() : List.copyOf(skippedSkills);
    }


    /** 빠진 스킬을 모르고, 없앤 플러그인이 아닌 줄이다. */
    public BoundAgentSummary(
        String agentCode, String agentName, BindingStatus status, boolean restartRequired, boolean applyFailed) {
        this(agentCode, agentName, status, restartRequired, applyFailed, false, List.of(), false);
    }


    /** 설치가 멈췄는지 보지 않는 자리에서 쓴다. {@code installStalled} 는 늘 거짓이다. */
    public static BoundAgentSummary from(ConnectorBinding binding) {
        return of(binding, false);
    }


    public static BoundAgentSummary from(ConnectorBinding binding, Instant now) {
        return of(binding, binding.installStalled(now));
    }


    private static BoundAgentSummary of(ConnectorBinding binding, boolean installStalled) {
        return new BoundAgentSummary(
            binding.agent().code(), binding.agent().name(), binding.status(), binding.restartRequired(),
            binding.applyFailedAt() != null, RemovedConnectors.contains(binding.connection().connectorId()),
            binding.skippedSkills(), installStalled);
    }
}
