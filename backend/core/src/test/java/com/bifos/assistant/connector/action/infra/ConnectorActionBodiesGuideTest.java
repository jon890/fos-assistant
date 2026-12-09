package com.bifos.assistant.connector.action.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 넘겨받은 화면의 비서 글을 봉인하고 푸는지 본다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 3, 4). 암호는 대역이다. */
@DisplayName("넘기기 비서 글의 봉인과 풀기")
class ConnectorActionBodiesGuideTest {

    /** 칸 자리(aad)까지 맞아야 열리는 대역이다. */
    private static final class FakeCipher implements TextCipher {
        private final boolean enabled;

        private FakeCipher(boolean enabled) {
            this.enabled = enabled;
        }

        @Override
        public boolean enabled() {
            return enabled;
        }

        @Override
        public Optional<SealedText> seal(Long ownerUserId, String aad, String plain) {
            return Optional.of(new SealedText(aad + "|" + new StringBuilder(plain).reverse(), 5L));
        }

        @Override
        public Optional<String> open(Long keyId, Long ownerUserId, String aad, String sealed) {
            return sealed.startsWith(aad + "|") ? Optional.of(new StringBuilder(sealed.substring(aad.length() + 1)).reverse().toString()) : Optional.empty();
        }
    }


    private static ConnectorAction action(ActionHandoff handoff) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.id()).thenReturn(90L);
        when(action.userId()).thenReturn(7L);
        when(action.risk()).thenReturn(ToolRisk.READ);
        when(action.handoff()).thenReturn(handoff);
        return action;
    }


    @Test
    @DisplayName("암호화가 켜져 있으면 비서 글을 handoff_guide 자리로 봉인하고 그 자리에서만 같은 글로 푼다. 멈춤 설명 칸은 건드리지 않는다")
    void sealsAndOpensGuide() {
        ConnectorActionBodies bodies = new ConnectorActionBodies(new FakeCipher(true));
        ActionHandoff handoff = ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-10T00:00:00Z"));
        ConnectorAction action = action(handoff);

        bodies.guideHandoff(action, "인증 번호를 넣어 주세요");

        assertThat(handoff.guide()).contains("column:handoff_guide").doesNotContain("인증 번호를 넣어 주세요");
        assertThat(handoff.guideKeyId()).isEqualTo(5L);
        assertThat(handoff.note()).isNull();
        assertThat(bodies.handoffGuide(action)).isEqualTo("인증 번호를 넣어 주세요");
        assertThat(bodies.sealHandoffGuide(action, "다시").content()).contains("column:handoff_guide");
    }


    @Test
    @DisplayName("글이 없으면 다시 쓰는 카드의 봉인 값은 둘 다 null 이라 앞 글을 지우고, 넘기기에 글이 없으면 푼 값도 null 이다")
    void missingGuideIsNull() {
        ConnectorActionBodies bodies = new ConnectorActionBodies(new FakeCipher(true));
        ConnectorAction action = action(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-10T00:00:00Z")));

        bodies.guideHandoff(action, null);

        assertThat(bodies.handoffGuide(action)).isNull();
        assertThat(bodies.sealHandoffGuide(action, null)).isEqualTo(new SealedText(null, null));
    }


    @Test
    @DisplayName("암호화가 꺼진 읽기 줄은 비서 글을 평문으로 두고 그대로 읽는다")
    void plainWhenCipherOff() {
        ConnectorActionBodies bodies = new ConnectorActionBodies(new FakeCipher(false));
        ActionHandoff handoff = ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.parse("2026-12-10T00:00:00Z"));
        ConnectorAction action = action(handoff);

        bodies.guideHandoff(action, "로그인해 주세요");

        assertThat(handoff.guide()).isEqualTo("로그인해 주세요");
        assertThat(handoff.guideKeyId()).isNull();
        assertThat(bodies.handoffGuide(action)).isEqualTo("로그인해 주세요");
    }
}
