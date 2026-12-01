package com.bifos.assistant.quality.application;

import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 평가 문항의 자리 값을 평가 사용자의 데이터로 채운다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」). */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalSlots {
    private final EvaluationUserService evaluationUsers;
    private final ConnectorConnectionService connections;


    /**
     * 문항 자리의 값이다. 다른 에이전트는 평가 사용자의 위임 대상 에이전트, 플러그인은 그룹 카탈로그에서 평가 사용자가 연결하지 않은 첫 플러그인이다(스펙
     * DECISION35). 값이 없으면 그 자리를 쓰는 문항은 건너뛴다.
     */
    Map<String, String> of(CurrentUser evaluation) {
        Map<String, String> values = new HashMap<>();
        evaluationUsers.delegateAgent(evaluation).ifPresent(agent -> {
            values.put("otherAgentCode", agent.code());
            values.put("otherAgentName", agent.name());
        });
        try {
            connections.catalog(evaluation).stream()
                .filter(ConnectorSummary::available)
                .filter(summary -> summary.myStatus() == null || summary.myStatus() == ConnectionStatus.DISCONNECTED)
                .findFirst()
                .ifPresent(summary -> {
                    values.put("connectorId", summary.id());
                    values.put("connectorTitle", summary.title());
                });
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 플러그인 자리 값을 읽지 못했다", ex);
        }
        return values;
    }
}
