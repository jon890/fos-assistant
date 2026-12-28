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

import com.bifos.assistant.connector.connection.domain.ConnectionSecrets;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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


    @Test
    @DisplayName("단추 연결의 refresh token 을 oauth 칸에 함께 감싸 풀고, 값만 감싸면 그 칸이 남지 않는다. 틀린 oauth 모양은 오류다")
    void oauthGrantRoundTripsAndPlainSealDropsIt() {
        ArgumentCaptor<String> plain = ArgumentCaptor.forClass(String.class);
        when(cipher.seal(eq(KeyOwner.user(5L)), eq("connector_connection.secrets:7:5"), plain.capture()))
            .thenReturn(Optional.of(new SealedText("sealed", 3L)));
        store.seal(connection(), Map.of("scope", "a"), new OAuthGrant("github", "example-client", "synthetic-refresh", List.of("repo")));
        store.seal(connection(), Map.of("scope", "a"));
        assertThat(plain.getAllValues().get(0)).contains("\"oauth\"").contains("synthetic-refresh");
        assertThat(plain.getAllValues().get(1)).doesNotContain("oauth").doesNotContain("synthetic-refresh");

        when(connections.readSecrets(7L)).thenReturn(Optional.of(row("sealed", 3L)));
        when(cipher.open(3L, KeyOwner.user(5L), "connector_connection.secrets:7:5", "sealed"))
            .thenReturn(Optional.of(plain.getAllValues().get(0)));
        ConnectionSecrets opened = store.openSecrets(7L, 5L).orElseThrow();
        assertThat(opened.values()).isEqualTo(Map.of("scope", "a"));
        assertThat(opened.oauth()).isEqualTo(new OAuthGrant("github", "example-client", "synthetic-refresh", List.of("repo")));
        assertThat(opened.toString() + opened.oauth()).doesNotContain("synthetic-refresh");
        assertThat(store.open(7L, 5L)).contains(Map.of("scope", "a"));

        // PR1b 가 쓴 모양(oauth 칸 없음)은 refresh token 없이 풀린다.
        when(cipher.open(anyLong(), any(), anyString(), anyString())).thenReturn(Optional.of("{\"v\":1,\"values\":{}}"));
        assertThat(store.openSecrets(7L, 5L).orElseThrow().oauth()).isNull();
        for (String broken : List.of("{\"v\":1,\"values\":{},\"oauth\":{\"provider\":\"github\",\"granted_scopes\":[]}}",
            "{\"v\":1,\"values\":{},\"oauth\":{\"provider\":\"github\",\"refresh_token\":\"r\",\"granted_scopes\":[1]}}",
            "{\"v\":1,\"values\":{},\"oauth\":\"text\"}")) {
            when(cipher.open(anyLong(), any(), anyString(), anyString())).thenReturn(Optional.of(broken));
            assertThatThrownBy(() -> store.openSecrets(7L, 5L)).isInstanceOf(IllegalStateException.class);
        }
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
