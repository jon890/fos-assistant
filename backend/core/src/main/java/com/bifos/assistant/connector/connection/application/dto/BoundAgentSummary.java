package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.shared.config.RemovedConnectors;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 연결이 붙은 에이전트 하나와 그 바인딩의 상태다. 외부 서비스 연결 화면이 「이 연결을 쓰는 에이전트」 로 보인다.
 *
 * @param restartRequired 그 에이전트의 profile 이 공유 gateway 재시작을 기다린다
 * @param applyFailed 자동 반영이 실패했다(스펙 DECISION10). 서버가 첫 설치를 다시 할 예정이면 거짓이다
 * @param removed 없앤 플러그인의 연결이다. 자동 반영 상태와 상관없이 쓸 수 없다
 * @param skippedSkills 마지막으로 성공한 설치가 이 에이전트에 설치하지 못한 에이전트용 스킬과 까닭. 연결 완료 안내의 기능 제한 안내와
 * 시작 단추가 쓴다(docs/features/connectors/career-evidence/design.md 의 「전문 에이전트의 셸」)
 * @param installStalled 첫 설치 호출이 실패해 멈춰 있고 서버가 다시 할 예정이 아니다. 화면이 기다리면 된다고 말하지 않게 한다
 * @param preparing 서버가 스스로 이어 가는 준비하는 중이거나({@link ConnectorBinding#preparing}) 실패한 첫 설치를 다시 할 예정이다. 거짓인 {@code PENDING} 은 기다려도 끝나지 않는다
 * @param readyInMinutes 준비하는 중이면 늦어도 준비되기까지 남은 분의 어림. 언제 끝날지 모르거나 준비하는 중이 아니면 null({@link ConnectorBinding#readyBy})
 */
public record BoundAgentSummary(
    String agentCode, String agentName, BindingStatus status, boolean restartRequired, boolean applyFailed,
    boolean removed, List<SkippedSkill> skippedSkills, boolean installStalled,
    boolean preparing, Integer readyInMinutes) {

    public BoundAgentSummary {
        skippedSkills = skippedSkills == null ? List.of() : List.copyOf(skippedSkills);
    }


    /** 준비하는 중이 아닌 줄이다. */
    public BoundAgentSummary(
        String agentCode, String agentName, BindingStatus status, boolean restartRequired, boolean applyFailed,
        boolean removed, List<SkippedSkill> skippedSkills, boolean installStalled) {
        this(agentCode, agentName, status, restartRequired, applyFailed, removed, skippedSkills, installStalled, false, null);
    }


    /** 빠진 스킬을 모르고, 없앤 플러그인이 아닌 줄이다. */
    public BoundAgentSummary(
        String agentCode, String agentName, BindingStatus status, boolean restartRequired, boolean applyFailed) {
        this(agentCode, agentName, status, restartRequired, applyFailed, false, List.of(), false);
    }


    /**
     * 준비하는 중이면 남은 시간까지 싣는다. 초는 분으로 올린다.
     *
     * @param retrying 서버가 실패한 첫 설치를 다시 할 예정인가({@code ConnectorAttachRetries.scheduled}). 참이면 멈춤과 실패가 아니라 준비하는 중이다
     */
    public static BoundAgentSummary from(ConnectorBinding binding, boolean retrying, Instant now, Duration applyDelay, Duration cycleIdleMax) {
        Instant readyBy = binding.readyBy(now, applyDelay, cycleIdleMax);
        Integer minutes = readyBy == null ? null : Math.toIntExact(Duration.between(now, readyBy).plusSeconds(59).toMinutes());
        return new BoundAgentSummary(
            binding.agent().code(), binding.agent().name(), binding.status(), binding.restartRequired(),
            binding.applyFailedAt() != null && !retrying, RemovedConnectors.contains(binding.connection().connectorId()),
            binding.skippedSkills(), binding.installStalled(now) && !retrying, binding.preparing(now) || retrying, minutes);
    }
}
