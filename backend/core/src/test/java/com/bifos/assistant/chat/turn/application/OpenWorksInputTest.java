package com.bifos.assistant.chat.turn.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.OPEN_WORKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.MidTurnTestUsers;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 기능이 켜진 사용자의 turn 입력 앞에 맡긴 일 구역을 넣는지 본다(mid-turn-message 설계 「맡긴 일 구역」). */
class OpenWorksInputTest {

    private static final CurrentUser DAD = new CurrentUser(7L, "dad@example.com", "dad", 1L, UserRole.MEMBER);
    private static final InstructionSet SET = InstructionTestSupport.sets().current();
    private static final OpenWork SEARCH = new OpenWork("work:12", "운동화 찾기", "RUNNING",
        List.of(new OpenWork.Line("가격 비교", "RUNNING")));

    private final OpenWorksSource source = mock(OpenWorksSource.class);
    private final WaitingAsksSource asks = mock(WaitingAsksSource.class);


    private OpenWorksInput input(boolean enabled) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("works", source);
        MidTurnSwitch midTurn = new MidTurnSwitch(
            LiveProperties.fixed(MidTurnProperties.class, new MidTurnProperties(enabled, ModelTier.INSTANT, Duration.ofSeconds(10))),
            new StaticListableBeanFactory().getBeanProvider(MidTurnTestUsers.class));
        return new OpenWorksInput(midTurn, beans.getBeanProvider(OpenWorksSource.class), asks,
            new StaticListableBeanFactory().getBeanProvider(WaitingConnectionsSource.class));
    }


    @Test
    @DisplayName("끝나지 않은 맡긴 일이 있으면 감싼 목록 구역을 대화방 요약 앞에 두고 지시는 멈추기와 고쳐 맡기기를 알린다")
    void prependsWrappedSectionBeforeLead() {
        when(source.openWorks(eq(DAD), eq(3L), any())).thenReturn(List.of(SEARCH));
        when(asks.waiting(7L, 3L)).thenReturn(List.of());

        String lead = input(true).prependTo("[대화방 요약]\n", DAD, 3L, new TurnIntent.Fresh(List.of(), List.of(), "질문", null, null, null), SET);

        assertThat(lead).startsWith("# 이 대화에서 맡긴 일").endsWith("[대화방 요약]\n");
        assertThat(lead).contains("기존 일에 구매 맡김이 없", "replaces 를 쓰지 않는다", "새 구매 계획 카드");
        assertThat(lead).contains("이미 구매를 맡긴 단계를 바꾸는 말이어도 replaces 를 쓰지 않는다", "STOPPED 나 ALREADY_ENDED 일 때만");
        assertThat(lead).contains("agent_stop", "agent_delegate_steps", "<external-data>", "work:12", "운동화 찾기", "가격 비교");
        assertThat(Sha256.hex(lead)).isEqualTo("ca7a5bea0232127529186d427f9a19276ccef920c26cf7397c092b55a6a2d231");
    }


    @Test
    @DisplayName("뒤에 붙일 단락이 없으면 사용자 메시지 머리를 붙이고, 맡긴 일도 질문도 없으면 그대로 둔다")
    void addsUserLabelOrLeavesLeadAlone() {
        when(asks.waiting(7L, 3L)).thenReturn(List.of());
        when(source.openWorks(eq(DAD), eq(3L), any())).thenReturn(List.of(SEARCH));
        assertThat(input(true).prependTo("", DAD, 3L, null, SET)).endsWith(MentionInputs.USER_MESSAGE_LABEL);

        when(source.openWorks(eq(DAD), eq(3L), any())).thenReturn(List.of());
        assertThat(input(true).prependTo("앞", DAD, 3L, null, SET)).isEqualTo("앞");
    }


    @Test
    @DisplayName("답을 기다리는 질문은 맡긴 일 구역 안에 함께 넣어 지침 끝 구역을 대신한다")
    void waitingAsksMoveIntoSection() {
        when(source.openWorks(eq(DAD), eq(3L), any())).thenReturn(List.of());
        when(asks.waiting(7L, 3L)).thenReturn(List.of(new WaitingAsk(12L, 41L, "가격 비교", "쇼핑", Instant.EPOCH, List.of(new WaitingAsk.Question("예산", "얼마까지요?", List.of())))));
        OpenWorksInput enabled = input(true);

        assertThat(enabled.prependTo("", DAD, 3L, null, SET)).contains("agent_ask_answer", "work_id 12, ask_id 41", "예산: 얼마까지요?");
        assertThat(enabled.replacesWaitingAsks(DAD)).isTrue();
    }


    @Test
    @DisplayName("맡긴 일 구역도 여러 질문 가운데 하나만 답한 글이면 받은 답을 바로 넘기고 나머지를 되묻지 않게 안내한다")
    void forwardsPartialAnswer() {
        assertThat(SET.part(OPEN_WORKS, "rules", Map.of("purchase", ""))).contains("일부에만 답했어도", "받은 답을 바로 넘기고", "나머지를 사용자에게 되묻지 않는다");
    }


    @Test
    @DisplayName("기능이 꺼진 사용자나 먼저 살펴보기에는 넣지 않고, 읽기에 실패하면 구역을 뺀다")
    void skipsWhenDisabledProactiveOrFailing() {
        when(source.openWorks(eq(DAD), eq(3L), any())).thenReturn(List.of(SEARCH));
        when(asks.waiting(7L, 3L)).thenReturn(List.of());
        assertThat(input(false).prependTo("앞", DAD, 3L, null, SET)).isEqualTo("앞");
        assertThat(input(false).replacesWaitingAsks(DAD)).isFalse();

        when(source.openWorks(eq(DAD), eq(3L), any())).thenThrow(new IllegalStateException("down"));
        assertThat(input(true).prependTo("앞", DAD, 3L, null, SET)).isEqualTo("앞");
    }
}
