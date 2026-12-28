package com.bifos.assistant.connector.secret.application;

import com.bifos.assistant.connector.connection.infra.RelayToolStore;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.domain.RelayTools;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
    private final RelayToolStore store;
    private final TransactionTemplate transactions;


    public RelayToolRecorder(ConnectorConnectionRepository connections, AppUserRepository users, RelayToolStore store, PlatformTransactionManager transactionManager) {
        this.connections = connections;
        this.users = users;
        this.store = store;
        this.transactions = new TransactionTemplate(transactionManager);
    }


    /**
     * 받은 목록을 쓴다. 원격 서버를 기다리는 사이 저장한 목록이 바뀐 경우는 {@link RelayToolStore#save} 가 맞춘다. 그 사이 해제해 목록이 비었으면
     * 쓰지 않는다. 너무 크거나 쓰지 못하면 저장한 목록을 둔다.
     *
     * @param stored 원격 서버에 묻기 전에 읽은 {@code relay_tools} 의 글. {@code initialize} 결과는 이것을 이어 쓴다
     * @param tools 원격 서버가 준 {@code tools/list} 결과 전체
     */
    void record(long ownerId, long connectionId, ConnectorManifest manifest, String stored, JsonNode tools) {
        JsonNode previous = JSON.readTree(stored);
        JsonNode nextTools = tools.deepCopy();
        if (previous.path("account_login").isString()) {
            ((ObjectNode)nextTools).put("account_login", previous.path("account_login").asString());
        }
        Optional<String> text = RelayTools.stored(manifest, previous.path("initialize"), nextTools);
        if (text.isEmpty()) {
            log.warn("connector {} relay tools kept: too_large", manifest.id());
            return;
        }
        try {
            transactions.executeWithoutResult(status -> {
                if (users.findByIdForUpdate(ownerId).isPresent() && connections.findRelayTools(connectionId).isPresent()) {
                    store.save(connectionId, manifest, stored, text.get());
                }
            });
        } catch (RuntimeException ex) {
            log.warn("connector {} relay tools kept: {}", manifest.id(), ex.getClass().getSimpleName());
        }
    }
}
