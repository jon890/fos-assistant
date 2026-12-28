package com.bifos.assistant.quality.upload.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class EvalImportTokensTest {

    private static final CurrentUser ADMIN = new CurrentUser(2L, "admin@example.com", "관리자", 10L, UserRole.ADMIN);
    private static final String FIRST = "a".repeat(40);
    private static final String SECOND = "b".repeat(40);

    private final ServerSecrets secrets = mock(ServerSecrets.class);
    private final EvalImportTokens tokens = new EvalImportTokens(secrets);


    @Test
    @DisplayName("값이 묶인 그룹을 주고, 비운 그룹의 값과 모르는 값은 거절한다")
    void findsGroup() {
        stored(Map.of(10L, FIRST, 11L, SECOND));

        assertThat(tokens.authenticate("Bearer " + SECOND)).isEqualTo(11L);
        assertRejected("Bearer " + "c".repeat(40));
    }


    @Test
    @DisplayName("두 그룹이 같은 값을 넣었으면 어느 그룹의 결과인지 몰라 거절한다")
    void rejectsSharedToken() {
        stored(Map.of(10L, FIRST, 11L, FIRST));

        assertRejected("Bearer " + FIRST);
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Bearer ", "Basic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "Bearer short"})
    @DisplayName("인증값이 없거나 모양이 틀리면 저장한 값을 읽기 전에 거절한다")
    void rejectsMalformed(String authorization) {
        assertRejected(authorization);
        verify(secrets, never()).read(any());
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"short", "값에 한글과 빈칸이 있으면 머리말로 보낼 수 없어 받지 않는다 그래서 거절한다"})
    @DisplayName("짧거나 머리말로 보낼 수 없는 값은 저장하지 않고, 거절하는 글에 값을 넣지 않는다")
    void rejectsWeakToken(String token) {
        assertThatThrownBy(() -> tokens.write(ADMIN, token)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThat(ex.getMessage()).doesNotContain(String.valueOf(token));
        });
        verify(secrets, never()).write(any(), any(), any(), any());
    }


    private void assertRejected(String authorization) {
        assertThatThrownBy(() -> tokens.authenticate(authorization))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.UNAUTHENTICATED));
    }


    private void stored(Map<Long, String> values) {
        ServerSecretRecord[] rows = values.entrySet().stream().map(entry -> {
            String name = EvalImportTokens.SECRET_PREFIX + entry.getKey();
            when(secrets.read(name)).thenReturn(Optional.of(entry.getValue()));
            return new ServerSecretRecord(name, true, null, null, 2L, null);
        }).toArray(ServerSecretRecord[]::new);
        when(secrets.findByPrefix(EvalImportTokens.SECRET_PREFIX)).thenReturn(Arrays.asList(rows));
    }
}
