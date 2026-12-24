package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ProactiveCheckReportHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    private static final Duration WINDOW = Duration.ofDays(30);
    private static final String LEGACY_REPORT = """
        {"changed":["소식"],"done":[],"evidence":[],"needsApproval":[],"next":[],
         "announced":[{"topicKey":"topic:a","sourceUrl":"https://example.com/a","title":"알린 소식"}],
         "acceptedProblemKeys":["problem:a"]}
        """;


    @Test
    @DisplayName("사건 살펴보기 입력은 읽지 못한 보고를 건너뛰고 정상인 옛 보고를 사용한다")
    void usesReadableReportsInCheckHistory() {
        ProactiveCheck unreadable = storedReport(2L, "{\"announced\":123}");
        ProactiveCheck legacy = storedReport(1L, LEGACY_REPORT);
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.findByUserIdAndAgentIdAndReportIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
            1L, 2L, NOW.minus(WINDOW), CheckTrigger.SPOT_TRIGGERS)).thenReturn(List.of(unreadable, legacy));
        ProactiveCheckRun.Deps deps = mock(ProactiveCheckRun.Deps.class);
        when(deps.checks()).thenReturn(checks);
        when(deps.properties()).thenReturn(LiveProperties.fixed(ProactiveCheckProperties.class,
            new ProactiveCheckProperties(true, Duration.ofMinutes(4), 40, 3, 14, WINDOW, 20)));
        when(deps.suggestions()).thenReturn(mock(FollowUpSuggestions.class));
        when(deps.followUps()).thenReturn(mock(FollowUpService.class));
        when(deps.wakeMemory()).thenReturn(mock(WakeMemoryRead.class));
        CurrentUser owner = new CurrentUser(1L, "owner@example.test", "가", 1L, UserRole.MEMBER);
        EventBatch event = new EventBatch(1L, "test", "원천", "항목", "https://example.com/{id}", 1, List.of("a"));
        ProactiveCheck current = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW);

        String input = new ProactiveCheckInput(owner, 2L, current, event, deps).buildInput(NOW);

        assertThat(input).contains("최근 보고에서 알린 것", "topic:a · 알린 소식 · https://example.com/a · 알린 날 2026-12-19", "받아들인 문제 키 · problem:a");
    }


    @Test
    @DisplayName("입력은 그 사용자의 열린 할 일을 최근 것부터 상태와 함께 바깥 글로 감싸 싣고, 상한을 넘은 수를 적는다")
    void carriesOpenFollowUps() {
        assertThat(openSection(List.of())).isEqualTo("열린 할 일이 없다.");
        assertThat(openSection(List.of(followUp("먼저 만든 일", FollowUpStatus.OPEN), followUp("나중 제안", FollowUpStatus.PROPOSED))))
            .isEqualTo(ExternalData.wrap("- 나중 제안 · 제안됨\n- 먼저 만든 일 · 챙기는 중"));

        List<FollowUpSnapshot> many = IntStream.rangeClosed(1, ProactiveCheckInput.OPEN_FOLLOW_UPS_MAX + 2)
            .mapToObj(i -> followUp("일 " + i + "번", FollowUpStatus.OPEN))
            .toList();
        assertThat(openSection(many)).contains("- 일 3번 ", "- 일 52번 ").doesNotContain("- 일 2번 ")
            .endsWith("이 밖에 2개는 싣지 않았다.");
    }


    private static String openSection(List<FollowUpSnapshot> open) {
        ProactiveCheckRun.Deps deps = mock(ProactiveCheckRun.Deps.class);
        FollowUpService followUps = mock(FollowUpService.class);
        when(followUps.openAndProposedOf(1L)).thenReturn(open);
        when(deps.followUps()).thenReturn(followUps);
        when(deps.checks()).thenReturn(mock(ProactiveCheckRepository.class));
        when(deps.properties()).thenReturn(LiveProperties.fixed(ProactiveCheckProperties.class,
            new ProactiveCheckProperties(true, Duration.ofMinutes(4), 40, 3, 14, WINDOW, 20)));
        when(deps.suggestions()).thenReturn(mock(FollowUpSuggestions.class));
        when(deps.wakeMemory()).thenReturn(mock(WakeMemoryRead.class));
        CurrentUser owner = new CurrentUser(1L, "owner@example.test", "가", 1L, UserRole.MEMBER);
        ProactiveCheck current = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.MANUAL, false, NOW);
        String input = new ProactiveCheckInput(owner, 2L, current, null, deps).buildInput(NOW);
        String heading = "\n\n열린 할 일\n";
        return input.substring(input.indexOf(heading) + heading.length());
    }


    private static FollowUpSnapshot followUp(String title, FollowUpStatus status) {
        return new FollowUpSnapshot(
            UUID.randomUUID(), null, null, title, null, false, status, false, null, NOW, NOW, null, null, false);
    }


    private static ProactiveCheck storedReport(long id, String raw) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(check, "id", id);
        ReflectionTestUtils.setField(check, "report", raw);
        return check;
    }
}
