package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.dto.RestoredCheck;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.ListedArguments;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.worklog.application.WorkLogReads;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.dto.RecordedCall;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 작업이 쓰려는 대상 가운데 사용자가 이미 되살린 것을 찾는다(docs/features/proactive/scheduled-write-permission/design.md 의 「한 일 목록과 되돌리기」).
 *
 * <p>되돌리는 도구를 부른 작업 기록에서 읽는다. 되지 않은 것이 분명한 호출과, 번호 없이 불러 아무것도 되살리지 못한 호출을 뺀다. 대화를 지워 원문을 지운 기록은 사용자가 지운 것이라 보지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RestoredTargets {

    private final ConnectorActionRepository actions;
    private final WorkLogReads workLogs;


    /**
     * 그 호출의 대상 번호 가운데 되살린 것을 찾는다. 그 호출이나 되살린 기록의 번호를 읽지 못했으면 견주지 못한 것이고, 부르는 쪽은 쓰지 않는다.
     */
    @Transactional(readOnly = true)
    public RestoredCheck among(Long userId, ConnectorManifest manifest, ConnectorScheduledWrite write, String argsJson) {
        if (write.undoneBy() == null) {
            return RestoredCheck.of(List.of());
        }
        Optional<List<String>> requested = ListedArguments.ids(argsJson, write.ids());
        if (requested.isEmpty()) {
            return RestoredCheck.UNREADABLE_CALL;
        }
        List<String> keys = actions.findSentCalls(userId, manifest.id(), HermesToolName.of(manifest.mcpServer(), write.undoneBy())).stream()
            .map(RestoredTargets::key).toList();
        Set<String> restored = new HashSet<>();
        for (RecordedCall call : workLogs.recorded(userId, keys).values()) {
            if (call.erased() || call.result() == WorkLogResult.FAILED || ListedArguments.namesNoTarget(call.raw(), write.ids())) {
                continue;
            }
            Optional<List<String>> ids = call.raw() == null ? Optional.empty() : ListedArguments.ids(call.raw(), write.ids());
            if (ids.isEmpty()) {
                log.warn("되살린 기록의 대상 번호를 읽지 못했다 connector={}", manifest.id());
                return RestoredCheck.UNREADABLE_RECORD;
            }
            restored.addAll(ids.get());
        }
        return RestoredCheck.of(requested.get().stream().filter(restored::contains).distinct().toList());
    }


    private static String key(ConnectorAction action) {
        return action.passed() ? WorkLogResults.HOOK_PREFIX + action.dedupeKey() : ConnectorWorkLogs.CARD_PREFIX + action.publicId();
    }
}
