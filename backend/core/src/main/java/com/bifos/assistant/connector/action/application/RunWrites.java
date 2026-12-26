package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.dto.RunWrite;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.RunWriteUndo;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.ListedArguments;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.worklog.application.WorkLogReads;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.dto.RecordedCall;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 하나가 플러그인으로 한 쓰기를 작업 기록에서 만든다. 모델의 답은 쓰지 않는다(docs/features/proactive/scheduled-write-permission/design.md 의 「한 일
 * 목록과 되돌리기」).
 */
@Service
@RequiredArgsConstructor
public class RunWrites {
    /** 플러그인의 선언을 읽지 못한 쓰기의 제목이다. 도구 이름은 사람에게 보이지 않는다. */
    private static final String UNNAMED = "바깥 서비스에 쓰기";

    private final ConnectorActionRepository actions;
    private final ConnectorCatalogCache catalog;
    private final WorkLogReads workLogs;


    /** 그 실행이 쓰기를 하나라도 보냈는가. 실패하거나 결과를 모르는 쓰기도 센다. */
    @Transactional(readOnly = true)
    public boolean any(Long userId, Long executionId) {
        return executionId != null && !actions.findPassedWrites(userId, executionId).isEmpty();
    }


    /** 그 실행이 한 쓰기를 부른 순으로 준다. */
    @Transactional(readOnly = true)
    public List<RunWrite> of(Long userId, Long executionId) {
        if (executionId == null) {
            return List.of();
        }
        List<ConnectorAction> writes = actions.findPassedWrites(userId, executionId);
        Map<String, RecordedCall> logs = workLogs.recorded(userId, writes.stream().map(RunWrites::key).toList());
        return writes.stream().map(action -> view(action, logs.get(key(action)))).toList();
    }


    private RunWrite view(ConnectorAction action, RecordedCall log) {
        Optional<ToolPolicy> declared = ConnectorActionDetails.readManifest(catalog, action.connectorId())
            .flatMap(manifest -> ConnectorToolPolicies.find(manifest, action.toolName()));
        ConnectorScheduledWrite write = declared.filter(ToolPolicy::opensForDirectedRun).map(ToolPolicy::scheduledWrite).orElse(null);
        WorkLogResult result = log == null || log.result() == null ? WorkLogResult.UNKNOWN : log.result();
        return new RunWrite(
            log == null ? action.connectorId() : log.target(),
            declared.map(ToolPolicy::title).filter(title -> !title.isBlank()).orElse(UNNAMED),
            write == null || log == null || log.raw() == null ? List.of() : ListedArguments.names(log.raw(), write.items()),
            result,
            undo(write, result),
            action.createdAt());
    }


    private static RunWriteUndo undo(ConnectorScheduledWrite write, WorkLogResult result) {
        if (write == null || result == WorkLogResult.FAILED) {
            return RunWriteUndo.NONE;
        }
        return write.undoneBy() == null ? RunWriteUndo.MANUAL : RunWriteUndo.TOOL;
    }


    private static String key(ConnectorAction action) {
        return WorkLogResults.HOOK_PREFIX + action.dedupeKey();
    }
}
