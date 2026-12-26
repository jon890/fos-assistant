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
     * 목록이 앞의 것과 다르면 쓴다. 등록과 연결 확인이 같은 줄을 통째로 저장하므로 주인 행을 잠그고 쓴다. 원격 서버를 기다리는 사이 저장한 목록이
     * 바뀌었으면 어느 쪽이 새것인지 알 수 없어 버린다. 너무 크거나 쓰지 못해도 저장한 목록을 둔다.
     *
     * @param stored 원격 서버에 묻기 전에 읽은 {@code relay_tools} 의 글. {@code initialize} 결과는 이것을 이어 쓴다
     * @param tools 원격 서버가 준 {@code tools/list} 결과 전체
     */
    void record(long connectionId, ConnectorManifest manifest, String stored, JsonNode tools) {
        JsonNode previous = JSON.readTree(stored);
        Optional<String> text = RelayTools.stored(manifest, previous.path("initialize"), tools);
        if (text.isEmpty()) {
            log.warn("connector {} relay tools kept: too_large", manifest.id());
            return;
        }
        if (JSON.readTree(text.get()).equals(previous)) {
            return;
        }
        try {
            Integer replaced = transactions.execute(status -> connections.findById(connectionId)
                .flatMap(connection -> users.findByIdForUpdate(connection.userId()))
                .map(owner -> connections.replaceRelayTools(connectionId, stored, text.get())).orElse(0));
            if (replaced == null || replaced == 0) {
                log.info("connector {} relay tools kept: changed_meanwhile", manifest.id());
            }
        } catch (RuntimeException ex) {
            log.warn("connector {} relay tools kept: {}", manifest.id(), ex.getClass().getSimpleName());
        }
    }
}
