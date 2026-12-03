package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.orchestration.application.WorkLogContexts;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 플러그인 연결 값을 풀기 직전에 값 없는 작업 기록 한 줄을 남긴다(ADR-20261203 / work-log, 설계 open-agent-tools 「쓰기 계약」 의 연결 값 두 행).
 *
 * <p>실행이 표식으로 값을 받을 때는 그 실행의 맥락과 표식의 해시를 키로 쓰고, Control Plane 이 실행 밖 호출에 값을 넣을 때는 실행 없는 맥락과 새
 * 번호를 키로 쓴다. 기록을 남기지 못하면 부르는 쪽은 값을 풀지 않는다. 값 받기는 읽기 전용 트랜잭션 안이라 줄은 새 트랜잭션에서 커밋한다. 연결 확인과 붙이기 설치는 사람이
 * 화면에서 방금 넣은 값을 쓰는 것이라 기록하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorSecretWorkLogs {

    static final String RUN_PREFIX = "secret:connector:";
    static final String BINDING_PREFIX = "secret:binding:";

    private final WorkLogContexts contexts;
    private final WorkLogWriter writer;
    private final WorkLogResults results;
    private final ConnectorCatalogCache catalog;
    private final PlatformTransactionManager transactions;


    /**
     * 실행이 표식으로 값을 받기 직전이다.
     *
     * @param ticketHash 표식의 SHA-256. 같은 표식은 한 번만 쓰여 줄도 하나다
     * @return 결과를 채울 줄 번호
     * @throws RuntimeException 기록하지 못했을 때
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long redeeming(AgentExecution origin, String connectorId, String ticketHash) {
        String plugin = title(connectorId);
        return writer.record(new WorkLogEntry(contexts.of(origin), WorkLogKind.SECRET, plugin, plugin + " 의 연결 값을 꺼냈다",
            RUN_PREFIX + ticketHash, null)).id();
    }


    /**
     * Control Plane 이 실행 밖 호출에 값을 넣기 직전이다.
     *
     * @return 결과를 채울 줄 번호
     * @throws RuntimeException 기록하지 못했을 때
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long binding(Long userId, String connectorId) {
        return writer.record(new WorkLogEntry(new WorkLogContext(userId, null, null, null, null), WorkLogKind.SECRET, title(connectorId),
            "플러그인 호출에 연결 값을 넣었다", BINDING_PREFIX + UUID.randomUUID(), null)).id();
    }


    /** 결과를 새 트랜잭션에서 채운다. 실패해도 값 받기를 막지 않는다. */
    public void finished(Long workLogId, WorkLogResult result) {
        try {
            TransactionTemplate fresh = new TransactionTemplate(transactions);
            fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            fresh.executeWithoutResult(status -> results.settle(workLogId, result));
        } catch (RuntimeException ex) {
            log.warn("연결 값 작업 기록의 결과를 채우지 못했다 reason={}", ex.getClass().getSimpleName());
        }
    }


    private String title(String connectorId) {
        return ConnectorActionDetails.readManifest(catalog, connectorId).map(ConnectorManifest::title)
            .filter(title -> title != null && !title.isBlank()).orElse(connectorId);
    }
}
