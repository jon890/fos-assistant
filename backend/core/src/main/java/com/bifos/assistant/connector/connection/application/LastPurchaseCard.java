package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 현재 연결에서 확인된 결제의 카드 참조만 사용자 key 로 봉인한다. */
@Component
@RequiredArgsConstructor
public class LastPurchaseCard {
    private final ConnectorConnectionRepository connections;
    private final TextCipher cipher;


    public Optional<String> read(ConnectorConnection connection) {
        if (connection.lastPurchaseCardKeyId() == null || connection.lastPurchaseCard() == null) {
            return Optional.empty();
        }
        try {
            return cipher.open(connection.lastPurchaseCardKeyId(), connection.userId(), aad(connection.id()), connection.lastPurchaseCard());
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }


    /** 호출자는 사용자를 잠갔다. 연결을 바꿨거나 더 최근 승인으로 결제했으면 갱신하지 않는다. */
    public void remember(Long owner, Long connectionId, Instant connectionRevision, Instant approvedAt, String providerRef) {
        if (providerRef == null) {
            return;
        }
        cipher.seal(owner, aad(connectionId), providerRef).ifPresent(sealed -> connections.writeLastPurchaseCard(connectionId, owner, connectionRevision, approvedAt, sealed.content(), sealed.keyId()));
    }


    private static String aad(Long connectionId) {
        return "connector_connection:" + connectionId + ":column:last_purchase_card";
    }
}
