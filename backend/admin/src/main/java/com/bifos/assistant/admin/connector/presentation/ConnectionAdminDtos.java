package com.bifos.assistant.admin.connector.presentation;

import com.bifos.assistant.connector.connection.application.dto.AdminConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 연결 경로가 주고받는 모양이다. 사용자 경로와 계약이 따로 바뀔 수 있어 겹치는 record 는 {@code ConnectionDtos} 에서 복사해 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectionAdminDtos {

    /**
     * 관리자가 보는 바인딩 한 줄이다. 다른 사용자의 칸 값과 비밀 앞부분은 담지 않는다.
     *
     * @param restartRequiredSince 다시 확인 요청이 그대로 돌려보낼 재시작 대기 시작 시각
     * @param applyFailed 자동 반영이 실패했다. 서버가 첫 설치를 다시 할 예정이면 거짓이다
     * @param waitingSince 자동 대기가 시작된 시각. 대기가 없으면 null
     * @param recheckable 「다시 확인」 단추를 보일 줄이다. 실패했거나 멈췄거나 대기가 24시간을 넘었다(스펙 DECISION16)
     * @param installStalled 첫 설치 호출이 실패해 멈춰 있고 서버가 다시 할 예정이 아니다
     * @param preparing 서버가 스스로 이어 가며 준비하는 중이거나 실패한 첫 설치를 다시 할 예정이다. 거짓인 {@code PENDING} 은 관리자가 다시 확인해야 풀린다
     */
    public record AdminConnectionView(
        String connectorId,
        Long userId,
        String displayName,
        String agentCode,
        String status,
        boolean restartRequired,
        Instant restartRequiredSince,
        int undeclaredTools,
        boolean applyFailed,
        Instant waitingSince,
        boolean recheckable,
        boolean installStalled,
        boolean preparing) {
        static AdminConnectionView from(AdminConnectionSnapshot value, Instant staleBefore) {
            return new AdminConnectionView(
                value.connectorId(),
                value.userId(),
                value.displayName(),
                value.agentCode(),
                value.status().name(),
                value.restartRequired(),
                value.restartRequiredSince(),
                value.undeclaredTools(),
                value.applyFailed(),
                value.waitingSince(),
                value.recheckable(staleBefore),
                value.installStalled(),
                value.preparing());
        }
    }

    /**
     * 관리자 반영 완료 요청이다.
     *
     * @param restartRequiredSince 관리자 목록에서 본 그 바인딩의 재시작 대기 시작 시각. 대기가 없었으면 null
     */
    public record ConfirmRequest(Instant restartRequiredSince) {
    }

    /**
     * 에이전트 하나에서 본 연결 하나다. 상태는 enum 이름 그대로 내고, 붙어 있지 않으면 {@code status} 가 null 이다.
     *
     * @param toolCount 커넥터가 선언한 도구 수
     * @param skills 붙이면 그 profile 에 설치할 수 있는 스킬 이름. 에이전트용 스킬도 들어 있다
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
        List<String> skills) {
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
                value.skills());
        }
    }
}
