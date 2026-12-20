package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.proactive.check.application.dto.AnnouncedKey;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    @DisplayName("사건 살펴보기 입력과 되풀이 판정은 읽지 못한 보고를 건너뛰고 정상인 옛 보고를 사용한다")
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
        when(deps.wakeMemory()).thenReturn(mock(WakeMemoryRead.class));
        CurrentUser owner = new CurrentUser(1L, "owner@example.test", "가", 1L, UserRole.MEMBER);
        EventBatch event = new EventBatch(1L, "test", "원천", "항목", "https://example.com/{id}", 1, List.of("a"));
        ProactiveCheck current = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW);

        String input = new ProactiveCheckInput(owner, 2L, current, event, deps).buildInput(NOW);
        ProactiveCheckResults.Announced announced = ProactiveCheckResults.announcedSince(checks, 1L, 2L, NOW.minus(WINDOW));

        assertThat(input).contains("최근 보고에서 알린 것", "topic:a · 알린 소식", "받아들인 문제 키 · problem:a");
        assertThat(announced.keys()).containsExactly(new AnnouncedKey("topic:a", "https://example.com/a"));
        assertThat(announced.acceptedProblemKeys()).containsExactly("problem:a");
    }


    @Test
    @DisplayName("미열람 보고는 읽을 수 있는 보고만 반환한다")
    void skipsUnreadableCards() {
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.findByUserIdAndReportIsNotNullAndReportOpenedAtIsNullOrderByStartedAtDesc(1L))
            .thenReturn(List.of(storedReport(2L, "{\"announced\":123}"), storedReport(1L, LEGACY_REPORT)));

        assertThat(new ProactiveReportSource(checks).unreadOf(1L))
            .singleElement().satisfies(report -> {
                assertThat(report.checkId()).isEqualTo(1L);
                assertThat(report.report().changed()).containsExactly("소식");
            });
    }


    private static ProactiveCheck storedReport(long id, String raw) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(check, "id", id);
        ReflectionTestUtils.setField(check, "report", raw);
        return check;
    }
}
