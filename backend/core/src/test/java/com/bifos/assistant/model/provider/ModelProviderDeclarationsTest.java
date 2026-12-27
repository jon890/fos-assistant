package com.bifos.assistant.model.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderClient;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 선언 목록을 30초 동안 들고 있고, 읽지 못하면 마지막 목록을 쓰는지 본다. */
class ModelProviderDeclarationsTest {

    private static final ModelProviderDeclaration CLAUDE = new ModelProviderDeclaration(
        "claude-subscription",
        "Claude",
        "Claude 구독",
        "claude-subscription",
        List.of(new ModelProviderDeclaration.Model("haiku", "Haiku", List.of("low"))),
        List.of("anthropic"),
        true);

    private final TestClock clock = new TestClock();
    private final FakeClient client = new FakeClient();
    private ModelProviderDeclarations declarations;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-02T00:00:00Z"));
        declarations = new ModelProviderDeclarations(client, clock);
    }


    @Test
    @DisplayName("30초 안에는 한 번만 묻고, 30초가 지나면 다시 묻는다")
    void asksAgainAfterInterval() {
        client.answers.add(List.of(CLAUDE));
        client.answers.add(List.of());

        assertThat(declarations.current()).contains(List.of(CLAUDE));
        clock.advance(Duration.ofSeconds(29));
        assertThat(declarations.find("claude-subscription")).contains(CLAUDE);
        assertThat(client.calls).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        assertThat(declarations.current()).contains(List.of());
        assertThat(client.calls).isEqualTo(2);
    }


    @Test
    @DisplayName("읽지 못하면 마지막으로 읽은 목록을 계속 쓴다")
    void keepsLastListOnFailure() {
        client.answers.add(List.of(CLAUDE));
        declarations.current();
        clock.advance(Duration.ofSeconds(30));

        assertThat(declarations.current()).contains(List.of(CLAUDE));
        assertThat(declarations.personalProviders()).containsExactly("claude-subscription");
        assertThat(client.calls).isEqualTo(2);
    }


    @Test
    @DisplayName("한 번도 읽지 못했으면 비어 있고 provider 도 없다")
    void emptyWhenNeverRead() {
        assertThat(declarations.current()).isEmpty();
        assertThat(declarations.find("claude-subscription")).isEmpty();
        assertThat(declarations.personalProviders()).isEmpty();
        assertThat(declarations.cachedByHermesProvider("claude-subscription")).isEmpty();
    }


    @Test
    @DisplayName("도구 판정은 이미 읽은 목록만 보고 30초가 지나도 대시보드를 다시 묻지 않는다")
    void cachedLookupDoesNotAsk() {
        client.answers.add(List.of(CLAUDE));
        declarations.current();
        clock.advance(Duration.ofSeconds(30));

        assertThat(declarations.cachedByHermesProvider("claude-subscription")).contains(CLAUDE);
        assertThat(declarations.cachedByHermesProvider("other")).isEmpty();
        assertThat(declarations.cachedByHermesProvider(null)).isEmpty();
        assertThat(client.calls).isEqualTo(1);
    }


    /** 정한 답을 차례로 준다. 답이 없으면 대시보드가 답하지 않은 것이다. */
    private static final class FakeClient implements HermesModelProviderClient {
        private final Deque<List<ModelProviderDeclaration>> answers = new ArrayDeque<>();
        private int calls;


        @Override
        public List<ModelProviderDeclaration> listProviders() {
            calls++;
            if (answers.isEmpty()) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "unavailable");
            }
            return answers.removeFirst();
        }
    }
}
