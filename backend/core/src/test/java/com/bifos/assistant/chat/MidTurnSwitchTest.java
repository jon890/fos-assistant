package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.port.MidTurnTestUsers;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class MidTurnSwitchTest {

    private static MidTurnProperties properties(boolean enabled) {
        return new MidTurnProperties(enabled, "judge", ModelTier.INSTANT, Duration.ofSeconds(10));
    }


    private static MidTurnSwitch switchOf(boolean enabled, Set<Long> listed) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (listed != null) {
            beans.addBean("testUsers", (MidTurnTestUsers)listed::contains);
        }
        return new MidTurnSwitch(LiveProperties.fixed(MidTurnProperties.class, properties(enabled)), beans.getBeanProvider(MidTurnTestUsers.class));
    }


    @Test
    @DisplayName("설정이 꺼져 있고 테스트 목록이 없으면 누구에게도 켜지지 않는다")
    void offWithoutListIsOffForEveryone() {
        assertThat(switchOf(false, null).enabledFor(1L)).isFalse();
    }


    @Test
    @DisplayName("설정이 켜져 있으면 모든 사용자에게 켜진다")
    void onSettingIsOnForEveryone() {
        assertThat(switchOf(true, null).enabledFor(1L)).isTrue();
    }


    @Test
    @DisplayName("설정이 꺼져 있어도 테스트 목록에 든 사용자에게만 켜진다")
    void listedUserOnlyWhenSettingIsOff() {
        MidTurnSwitch midTurn = switchOf(false, Set.of(7L));

        assertThat(midTurn.enabledFor(7L)).isTrue();
        assertThat(midTurn.enabledFor(8L)).isFalse();
        assertThat(midTurn.enabledFor(null)).isFalse();
    }
}
