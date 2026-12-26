package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.shared.config.RemovedConnectors;
import java.time.Instant;
import java.util.List;

/**
 * 에이전트 하나에서 본 내 연결 하나다. 에이전트 상세의 「이 에이전트가 쓰는 연결」 한 줄이다(ADR-20261204 / connector-binding).
 *
 * @param title 카탈로그의 이름. 카탈로그에서 빠진 커넥터는 커넥터 번호다
 * @param connectionStatus 연결의 값이 확인됐는가
 * @param bound 이 에이전트에 붙어 있는가
 * @param status 바인딩의 상태. 붙어 있지 않으면 null
 * @param restartRequired 붙인 뒤 공유 gateway 재시작을 기다린다. 붙어 있지 않으면 거짓
 * @param applyFailed 자동 반영이 실패했다(스펙 DECISION10). 서버가 첫 설치를 다시 할 예정이거나 붙어 있지 않으면 거짓
 * @param removed 없앤 플러그인의 연결이다. 붙어 있어도 쓸 수 없고 떼기만 된다
 * @param toolCount 커넥터가 선언한 도구 수. 붙이면 이만큼의 도구 정의가 모든 turn 에 실린다
 * @param skills 붙이면 그 profile 에 설치할 수 있는 스킬 이름. 플러그인 스킬과 에이전트용 스킬을 합친 카탈로그 값이다
 * @param skippedSkills 마지막으로 성공한 설치가 이 에이전트에 설치하지 못한 에이전트용 스킬과 까닭. 붙어 있지 않으면 빈 목록
 * @param installStalled 첫 설치 호출이 실패해 멈춰 있고 서버가 다시 할 예정이 아니다. 화면이 기다리면 된다고 말하지 않게 한다. 붙어 있지 않으면 거짓
 * @param preparing 서버가 스스로 이어 가며 준비하는 중이거나 실패한 첫 설치를 다시 할 예정이다. 거짓인 {@code PENDING} 은 기다려도 끝나지 않는다. 붙어 있지 않으면 거짓
 */
public record AgentConnectionView(
    String connectorId,
    String title,
    ConnectionStatus connectionStatus,
    boolean bound,
    BindingStatus status,
    boolean restartRequired,
    boolean applyFailed,
    boolean removed,
    int toolCount,
    List<String> skills,
    List<SkippedSkill> skippedSkills,
    boolean installStalled,
    boolean preparing) {

    public AgentConnectionView {
        skills = List.copyOf(skills);
        skippedSkills = List.copyOf(skippedSkills);
    }


    /**
     * 카탈로그에서 빠진 커넥터는 이름 대신 번호를 쓰고 도구와 스킬을 모른다. 빠진 스킬은 바인딩의 기록이라 카탈로그와 상관없다.
     *
     * @param binding 이 에이전트에 붙인 줄. 붙어 있지 않으면 null
     * @param manifest 카탈로그의 선언. 카탈로그에서 빠졌으면 null
     * @param retrying 서버가 실패한 첫 설치를 다시 할 예정인가({@code ConnectorAttachRetries.scheduled}). 참이면 멈춤과 실패가 아니라 준비하는 중이다
     */
    public static AgentConnectionView from(
        ConnectorConnection connection, ConnectorBinding binding, ConnectorManifest manifest, boolean retrying, Instant now) {
        return new AgentConnectionView(
            connection.connectorId(),
            manifest == null ? connection.connectorId() : manifest.title(),
            connection.status(),
            binding != null,
            binding == null ? null : binding.status(),
            binding != null && binding.restartRequired(),
            binding != null && binding.applyFailedAt() != null && !retrying,
            RemovedConnectors.contains(connection.connectorId()),
            manifest == null ? 0 : manifest.tools().size(),
            manifest == null ? List.of() : manifest.skills(),
            binding == null ? List.of() : binding.skippedSkills(),
            binding != null && binding.installStalled(now) && !retrying,
            binding != null && (binding.preparing(now) || retrying));
    }
}
