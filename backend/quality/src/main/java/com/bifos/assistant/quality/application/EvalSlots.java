package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalFollowUpSetup;
import com.bifos.assistant.quality.expect.domain.SlotNames;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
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
    private final ConnectorManifests connectorManifests;
    private final MidTurnSwitch midTurn;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * 문항 자리의 값이다. 다른 에이전트는 평가 사용자의 위임 대상 에이전트, 플러그인은 그룹 카탈로그에서 평가 사용자가 연결하지 않은 첫 플러그인이다(스펙
     * DECISION35). 정기 작업 지시는 평가 사용자의 준비된 연결 가운데 정기 작업을 선언한 첫 플러그인의 첫 선언이다
     * (docs/features/proactive/spending-review/design.md 의 「묶음 문항」). 값이 없으면 그 자리를 쓰는 문항은 건너뛴다.
     */
    Map<String, String> of(CurrentUser evaluation) {
        Map<String, String> values = new HashMap<>();
        values.put("midTurnEnabled", String.valueOf(midTurn.enabledFor(evaluation.id())));
        evaluationUsers.delegateAgent(evaluation).ifPresent(agent -> {
            values.put("otherAgentCode", agent.code());
            values.put("otherAgentName", agent.name());
        });
        List<ConnectorSummary> catalog;
        try {
            catalog = connections.catalog(evaluation);
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 플러그인 자리 값을 읽지 못했다", ex);
            return values;
        }
        catalog.stream()
            .filter(ConnectorSummary::available)
            .filter(summary -> summary.myStatus() == null || summary.myStatus() == ConnectionStatus.DISCONNECTED)
            .findFirst()
            .ifPresent(summary -> {
                values.put("connectorId", summary.id());
                values.put("connectorTitle", summary.title());
            });
        declaredTaskInstruction(catalog).ifPresent(instruction -> values.put("declaredTaskInstruction", instruction));
        return values;
    }


    /** 문항이 준비하는 첫 할 일을 남긴 날과 닫은 날을 더한 자리 값이다. 준비가 없으면 그대로다. */
    Map<String, String> with(EvalQuestion question, Map<String, String> values) {
        if (question.setup().followUps().isEmpty()) {
            return values;
        }
        EvalFollowUpSetup first = question.setup().followUps().getFirst();
        LocalDate today = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        Map<String, String> filled = new HashMap<>(values);
        filled.put(SlotNames.FOLLOW_UP_MADE_ON, today.minusDays(first.madeDaysAgo()).toString());
        filled.put(SlotNames.FOLLOW_UP_CLOSED_ON, today.minusDays(first.closedDaysAgo()).toString());
        return filled;
    }


    /** 카탈로그 순서로 준비된 연결을 보고, 정기 작업을 선언한 첫 플러그인의 첫 선언 지시를 고른다. 연결이 없으면 카탈로그를 다시 읽지 않는다. */
    private Optional<String> declaredTaskInstruction(List<ConnectorSummary> catalog) {
        List<String> ready = catalog.stream()
            .filter(ConnectorSummary::available)
            .filter(summary -> summary.myStatus() == ConnectionStatus.READY)
            .map(ConnectorSummary::id)
            .toList();
        if (ready.isEmpty()) {
            return Optional.empty();
        }
        Map<String, ConnectorManifest> manifests;
        try {
            manifests = connectorManifests.read().stream()
                .collect(Collectors.toMap(ConnectorManifest::id, Function.identity(), (first, second) -> first));
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 정기 작업 자리 값을 읽지 못했다", ex);
            return Optional.empty();
        }
        return ready.stream()
            .map(manifests::get)
            .filter(manifest -> manifest != null && !manifest.scheduledTasks().isEmpty())
            .map(manifest -> manifest.scheduledTasks().getFirst())
            .map(ConnectorScheduledTask::instruction)
            .findFirst();
    }
}
