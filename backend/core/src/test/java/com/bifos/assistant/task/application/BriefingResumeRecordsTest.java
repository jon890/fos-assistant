package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이어 하기 입력의 구역을 만들다 실패했을 때 무엇이 들어가는지 본다. */
class BriefingResumeRecordsTest {

    @Test
    @DisplayName("지켜보기 구역을 만들다 예외가 나면 부탁을 다시 말해 달라는 지시만 넣는다")
    void asksAgainWhenWatchSectionFails() {
        WatchResume watches = mock(WatchResume.class);
        CurrentUser user = mock(CurrentUser.class);
        when(watches.section(any(), any(), any())).thenThrow(new IllegalStateException("synthetic"));
        BriefingResumeRecords records = new BriefingResumeRecords(mock(BriefingResumeJudge.class), mock(BriefingStops.class),
            mock(ProactiveCheckRepository.class), mock(ChatMessageRepository.class), mock(StoppedWorkReads.class), mock(ServiceTimeProperties.class),
            Clock.systemUTC(), mock(BriefingWebReads.class), watches, mock(UnattendedOrigins.class));

        assertThat(records.sectionOf(user, 1L, List.of(ResumeRef.watch(5L)))).contains(WatchResume.HEADER, WatchResume.ASK_AGAIN)
            .doesNotContain(WatchResume.INSTRUCTION);
    }


    @Test
    @DisplayName("새 일을 고른 할 일 지금 하기와 지켜보기 이어서 하기는 쓸 수 있고, 멈춘 일은 처음 연 실행을 모두 확인했을 때만 쓸 수 있다")
    void onlyConfirmedOrNewWorkWrites() {
        UnattendedOrigins origins = mock(UnattendedOrigins.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(3L);
        when(origins.writable(3L, 7L)).thenReturn(true);
        BriefingResumeRecords records = new BriefingResumeRecords(mock(BriefingResumeJudge.class), mock(BriefingStops.class),
            mock(ProactiveCheckRepository.class), mock(ChatMessageRepository.class), mock(StoppedWorkReads.class), mock(ServiceTimeProperties.class),
            Clock.systemUTC(), mock(BriefingWebReads.class), mock(WatchResume.class), origins);

        assertThat(records.viewOnly(user, 1L, ResumeRef.followUp(UUID.randomUUID()))).as("할 일 지금 하기").isFalse();
        assertThat(records.viewOnly(user, 1L, ResumeRef.watch(5L))).as("지켜보기 이어서 하기").isFalse();
        assertThat(records.viewOnly(user, 1L, ResumeRef.catalog("question:7", List.of("question:7")))).as("사람이 시작한 일").isFalse();
        assertThat(records.viewOnly(user, 1L, ResumeRef.catalog("question:7", List.of("question:7", "question:8")))).as("하나라도 확인하지 못한 일").isTrue();
        assertThat(records.viewOnly(user, 1L, ResumeRef.catalog("other:7", List.of("other:7")))).as("모르는 종류의 멈춤").isTrue();
        assertThat(records.viewOnly(user, 1L, new ResumeRef(5L, "r1"))).as("찾을 수 없는 브리핑 항목").isTrue();
    }
}
