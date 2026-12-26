package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.secret.domain.RelayTools;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 중계가 원격 서버에서 받은 도구 목록으로 연결의 마지막 목록({@code relay_tools})을 새로 쓴다(docs/features/connectors/google-drive/design.md
 * 의 「도구 목록 거르기」). 도구 호출은 이 목록으로 열린 도구인지 정한다.
 */
@Slf4j
@Component
public class RelayToolRecorder {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConnectorConnectionRepository connections;
    private final AppUserRepository users;
    private final TransactionTemplate transactions;


    public RelayToolRecorder(ConnectorConnectionRepository connections, AppUserRepository users, PlatformTransactionManager transactionManager) {
        this.connections = connections;
        this.users = users;
        this.transactions = new TransactionTemplate(transactionManager);
    }


    /**
     * 목록이 앞의 것과 다르면 쓴다. 등록과 연결 확인이 같은 줄을 통째로 저장하므로 주인 행을 잠그고 쓴다. 너무 크거나 쓰지 못하면 앞의 목록을 둔다.
     *
     * @param previous 저장한 마지막 목록. {@code initialize} 결과는 이것을 이어 쓴다
     * @param tools 원격 서버가 준 {@code tools/list} 결과 전체
     */
    void record(long connectionId, ConnectorManifest manifest, JsonNode previous, JsonNode tools) {
        Optional<String> text = RelayTools.stored(manifest, previous.path("initialize"), tools);
        if (text.isEmpty()) {
            log.warn("connector {} relay tools kept: too_large", manifest.id());
            return;
        }
        if (JSON.readTree(text.get()).equals(previous)) {
            return;
        }
        try {
            transactions.executeWithoutResult(status -> connections.findById(connectionId)
                .flatMap(connection -> users.findByIdForUpdate(connection.userId()))
                .ifPresent(owner -> connections.replaceRelayTools(connectionId, text.get())));
        } catch (RuntimeException ex) {
            log.warn("connector {} relay tools kept: {}", manifest.id(), ex.getClass().getSimpleName());
        }
    }
}
