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
import java.time.Clock;
import java.util.List;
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
            Clock.systemUTC(), mock(BriefingWebReads.class), watches);

        assertThat(records.sectionOf(user, 1L, List.of(ResumeRef.watch(5L)))).contains(WatchResume.HEADER, WatchResume.ASK_AGAIN)
            .doesNotContain(WatchResume.INSTRUCTION);
    }
}
