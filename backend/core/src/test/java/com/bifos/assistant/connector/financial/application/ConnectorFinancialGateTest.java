package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.config.ConnectorFinancialProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConnectorFinancialGateTest {
    private static final String KEY = "core/src/testFixtures/resources/financial/test-digest.key";
    private static final String OWNER = "owner@example.test";
    private static final FinancialDigest DIGEST = new FinancialDigest(LiveProperties.fixed(ConnectorFinancialProperties.class, accounts("7:" + OWNER)));
    private final ConnectorActionExecutionRepository contents = mock(ConnectorActionExecutionRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);


    @Test
    @DisplayName("설정 기본값은 key 파일 없음, 빈 허용 목록 이다")
    void defaultsAreClosed() {
        var closed = new ConnectorFinancialProperties(null, "");
        var gate = gate(closed);
        assertThatThrownBy(gate::requireOpen).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gate.requireAccounts(9L, List.of("7"))).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("keyed hash key 가 없거나 이전 protocol, 이전 key 의 열린 줄이 남았으면 허용 목록을 채워도 닫는다")
    void closesWithoutDigestKeyOrWithOpenRowsOfOtherKey() {
        var noKey = new ConnectorFinancialProperties(List.of("7:" + OWNER), "");
        assertThatThrownBy(gate(noKey)::requireOpen).isInstanceOf(ApiException.class);
        assertThatCode(gate(accounts("7:" + OWNER))::requireOpen).doesNotThrowAnyException();
        when(contents.existsOpenOutside(eq(ConnectorExecutionSnapshot.PROTOCOL), eq(DIGEST.currentPrefix()),
            eq(Set.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.UNKNOWN, ActionStatus.WAITING)))).thenReturn(true);
        assertThatThrownBy(gate(accounts("7:" + OWNER))::requireOpen).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("keyed hash 는 칸마다 다르고 평문 SHA 와 다른 64글자다")
    void digestsArePurposeBoundAndDistinguishable() {
        String value = "{\"account_seq\":\"7\"}";
        assertThat(DIGEST.of("scope_json", value)).hasSize(64).startsWith(FinancialDigest.PREFIX)
            .isNotEqualTo(DIGEST.of("execution_args_json", value));
        // 앞 10글자는 key 마다 같은 식별자다. 관문이 이전 key 로 만든 열린 줄을 DB 조회로 가른다.
        assertThat(DIGEST.of("scope_json", value)).startsWith(DIGEST.currentPrefix());
        assertThat(DIGEST.of("request_key", value)).startsWith(DIGEST.currentPrefix());
        assertThat(DIGEST.currentPrefix()).hasSize(10).startsWith(FinancialDigest.PREFIX);
        assertThat(DIGEST.of("scope_json", value)).isNotEqualTo(Sha256.hex(value));
    }


    @ParameterizedTest
    @ValueSource(strings = {"7", "7:", ":" + OWNER, "a7:" + OWNER, "12345678901234567890:" + OWNER,
        "7:owner", "7:@", "7:a@", "7:@example.test", "7:own er@example.test", "7:owner@example.test:x", "7:a@b@example.test"})
    @DisplayName("허용 목록 항목이 계좌 순번과 메일 모양이 아니면 값 원문 없이 기동을 멈춘다")
    void rejectsMalformedAllowListEntry(String entry) {
        assertThatThrownBy(() -> accounts(entry)).isInstanceOf(IllegalStateException.class)
            .hasMessageNotContaining(entry);
    }


    @Test
    @DisplayName("같은 계좌를 두 항목에 적으면 메일이 달라도 기동을 멈춘다")
    void rejectsDuplicatedAccount() {
        assertThatThrownBy(() -> accounts("7:" + OWNER, "7:other@example.test")).isInstanceOf(IllegalStateException.class);
        assertThat(accounts("7:" + OWNER, "8:" + OWNER).ownerOf("8")).contains(OWNER);
        // 중복은 글자 그대로 본다. 앞의 0 만 다른 표기는 다른 계좌다.
        assertThat(accounts("7:" + OWNER, "000007:other@example.test").ownerOf("000007")).contains("other@example.test");
    }


    @Test
    @DisplayName("허용 목록은 계좌의 주인 메일을 돌려주고 목록에 없는 계좌는 빈 값이다")
    void findsOwnerOfAccount() {
        var listed = accounts("7:" + OWNER, "1234567890123456789:Other@Example.Test");
        assertThat(listed.ownerOf("7")).contains(OWNER);
        assertThat(listed.ownerOf("1234567890123456789")).contains("Other@Example.Test");
        assertThat(listed.ownerOf("8")).isEmpty();
        assertThat(listed.ownerOf("07")).isEmpty();
        assertThat(listed.ownerOf("")).isEmpty();
        assertThat(listed.ownerOf(null)).isEmpty();
    }


    @Test
    @DisplayName("scope 계좌의 항목 메일이 줄 주인의 메일과 대소문자 없이 같을 때만 지나고 다른 사용자와 없는 사용자는 닫는다")
    void requiresAccountOwnedByUser() {
        when(users.findById(9L)).thenReturn(Optional.of(AppUser.of("Owner@Example.Test", "주인", 1L, UserRole.MEMBER)));
        when(users.findById(10L)).thenReturn(Optional.of(AppUser.of("other@example.test", "다른 사람", 1L, UserRole.MEMBER)));
        var gate = gate(accounts("7:" + OWNER));
        assertThatCode(() -> gate.requireAccounts(9L, List.of("7"))).doesNotThrowAnyException();
        assertThatCode(() -> gate.requireScope(9L, "{\"account_seq\":\"7\"}")).doesNotThrowAnyException();
        assertThatThrownBy(() -> gate.requireAccounts(10L, List.of("7"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gate.requireScope(10L, "{\"account_seq\":\"7\"}")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gate.requireAccounts(11L, List.of("7"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gate.requireAccounts(9L, List.of("8"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> gate.requireAccounts(9L, List.of())).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("000007 항목이 있어도 scope 7 은 맞지 않고 scope 000007 만 지난다")
    void comparesAccountTextExactly() {
        when(users.findById(9L)).thenReturn(Optional.of(AppUser.of(OWNER, "주인", 1L, UserRole.MEMBER)));
        var settings = accounts("000007:" + OWNER);
        var gate = gate(settings);
        assertThat(settings.ownerOf("7")).isEmpty();
        assertThatThrownBy(() -> gate.requireAccounts(9L, List.of("7"))).isInstanceOf(ApiException.class);
        assertThatCode(() -> gate.requireAccounts(9L, List.of("000007"))).doesNotThrowAnyException();
    }


    private ConnectorFinancialGate gate(ConnectorFinancialProperties properties) {
        var live = LiveProperties.fixed(ConnectorFinancialProperties.class, properties);
        var digest = new FinancialDigest(live);
        return new ConnectorFinancialGate(live, contents, digest, users);
    }


    private static ConnectorFinancialProperties accounts(String... entries) {
        return new ConnectorFinancialProperties(List.of(entries), KEY);
    }
}
