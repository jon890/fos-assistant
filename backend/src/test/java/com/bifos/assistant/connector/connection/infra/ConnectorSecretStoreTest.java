package com.bifos.assistant.connector.connection.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 연결 값의 감싸기와 풀기, 저장 거절을 본다(docs/features/platform/user-secret-store/design.md 의 「값 보관」). */
class ConnectorSecretStoreTest {
    private final OwnedTextCipher cipher = mock(OwnedTextCipher.class);
    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final ConnectorSecretStore store = new ConnectorSecretStore(cipher, connections);


    @Test
    @DisplayName("KEK 가 없거나 데이터 key 를 풀지 못하면 SECRET_STORE_UNAVAILABLE 이고 아무것도 쓰지 않는다")
    void unavailableCipherRefusesToStore() {
        when(cipher.enabled()).thenReturn(false);
        assertCode(store::requireAvailable);

        when(cipher.seal(any(), anyString(), anyString())).thenThrow(new IllegalStateException("key"));
        assertCode(() -> store.seal(connection(), Map.of("token", "synthetic")));

        doReturn(Optional.empty()).when(cipher).seal(any(), anyString(), anyString());
        assertCode(() -> store.seal(connection(), Map.of("token", "synthetic")));
        verify(connections, never()).writeSecrets(anyLong(), anyString(), anyLong());
    }


    @Test
    @DisplayName("주인의 데이터 key 로 연결 번호와 사용자 번호를 묶어 감싸고, 같은 AAD 로 풀어 값을 돌려준다")
    void sealsWithConnectionAndOwnerBound() {
        when(cipher.seal(eq(KeyOwner.user(5L)), eq("connector_connection.secrets:7:5"), anyString()))
            .thenReturn(Optional.of(new SealedText("sealed", 3L)));
        store.seal(connection(), Map.of("token", "synthetic"));
        verify(connections).writeSecrets(7L, "sealed", 3L);

        when(connections.readSecrets(7L)).thenReturn(Optional.of(row("sealed", 3L)));
        when(cipher.open(3L, KeyOwner.user(5L), "connector_connection.secrets:7:5", "sealed"))
            .thenReturn(Optional.of("{\"v\":1,\"values\":{\"token\":\"synthetic\"}}"));
        assertThat(store.open(7L, 5L)).contains(Map.of("token", "synthetic"));
    }


    @Test
    @DisplayName("풀리지 않거나 모르는 모양이면 빈 값이 아니라 오류다. 빈 값으로 보면 다음 등록이 남은 값을 덮는다")
    void unreadableSecretsAreErrors() {
        when(connections.readSecrets(7L)).thenReturn(Optional.of(row("sealed", 3L)));
        when(cipher.open(anyLong(), any(), anyString(), anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> store.open(7L, 5L)).isInstanceOf(IllegalStateException.class);

        when(cipher.open(anyLong(), any(), anyString(), anyString())).thenReturn(Optional.of("{\"v\":2,\"values\":{}}"));
        assertThatThrownBy(() -> store.open(7L, 5L)).isInstanceOf(IllegalStateException.class);

        when(connections.readSecrets(7L)).thenReturn(Optional.of(row(null, null)));
        assertThat(store.open(7L, 5L)).isEmpty();
    }


    private static ConnectorConnection connection() {
        ConnectorConnection connection = ConnectorConnection.pending(5L, "demo-notes", Instant.parse("2026-10-01T00:00:00Z"));
        ReflectionTestUtils.setField(connection, "id", 7L);
        return connection;
    }


    private static SealedSecrets row(String sealed, Long keyId) {
        return new SealedSecrets() {
            @Override
            public String getSealed() {
                return sealed;
            }


            @Override
            public Long getKeyId() {
                return keyId;
            }
        };
    }


    private static void assertCode(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SECRET_STORE_UNAVAILABLE));
    }
}
