package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.check.domain.CheckNews;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.CheckReportJsonConverter;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ReportedFinding;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ProactiveCheckReportHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    private static final Duration WINDOW = Duration.ofDays(30);


    @Test
    @DisplayName("사건 살펴보기 입력은 읽지 못한 보고를 건너뛰고 나머지 보고를 사용한다")
    void usesReadableReportsInCheckHistory() {
        ProactiveCheck unreadable = storedReport(2L, "{\"announced\":123}");
        ProactiveCheck readable = report(1L, List.of(finding(1)), List.of("problem:a"));
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.findByUserIdAndAgentIdAndReportTextIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
            1L, 2L, NOW.minus(WINDOW), CheckTrigger.SPOT_TRIGGERS)).thenReturn(List.of(unreadable, readable));
        ProactiveCheckRun.Deps deps = mock(ProactiveCheckRun.Deps.class);
        when(deps.checks()).thenReturn(checks);
        when(deps.reports()).thenReturn(plainReports());
        when(deps.properties()).thenReturn(LiveProperties.fixed(ProactiveCheckProperties.class,
            new ProactiveCheckProperties(true, Duration.ofMinutes(4), 40, 3, 14, WINDOW, 20, 3)));
        when(deps.suggestions()).thenReturn(mock(FollowUpSuggestions.class));
        when(deps.followUps()).thenReturn(mock(FollowUpService.class));
        when(deps.rooms()).thenReturn(mock(RoomConversations.class));
        when(deps.wakeMemory()).thenReturn(mock(WakeMemoryRead.class));
        when(deps.plugins()).thenReturn((userId, agentId) -> List.of(new CheckPlugins.Attached("notes", "메모", false), new CheckPlugins.Attached("stocks", "주식", true)));
        CurrentUser owner = new CurrentUser(1L, "owner@example.test", "가", 1L, UserRole.MEMBER);
        EventBatch event = new EventBatch(1L, "test", "원천", "항목", "https://example.com/{id}", 1, List.of("a"));
        ProactiveCheck current = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW);

        String input = new ProactiveCheckInput(InstructionTestSupport.sets().current(), owner, 2L, current, event, deps).buildInput(new CheckNow(NOW, ZoneId.of("Asia/Seoul"), "Asia/Seoul"));

        assertThat(input).contains("최근 보고에서 알린 것", "topic:1 · 소식 1 · https://example.com/1 · 알린 날 2026-12-20", "받아들인 문제 키 · problem:a");
    }


    @Test
    @DisplayName("단추로 연 살펴보기의 입력에도 이 에이전트와 다른 에이전트에 붙은 플러그인의 이름과 id 를 싣는다")
    void carriesAttachedPlugins() {
        assertThat(inputWith(List.of(), List.of())).contains("\n\n붙은 플러그인\n- 메모 (플러그인 id: notes)\n- 주식 (플러그인 id: stocks, 다른 에이전트에 붙음)\n\n변화 신호\n");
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


    @Test
    @DisplayName("이미 알린 발견은 20개를 넘어도 모두 싣고, 주제와 주소가 같은 발견과 같은 문제 키는 마지막에 알린 사실로 한 줄만 남긴다")
    void carriesAllAnnouncedAndMergesSameTopic() {
        List<ReportedFinding> old = IntStream.rangeClosed(1, 25).mapToObj(i -> finding(i, "마감 12월 1일")).toList();

        String section = reportedSection(List.of(
            report(2L, List.of(finding(1, "마감 12월 31일")), List.of("problem:a")),
            report(1L, old, List.of("problem:a", "problem:b"))));

        assertThat(section.lines().filter(line -> line.startsWith("- topic:"))).hasSize(25);
        assertThat(section.lines().filter(line -> line.startsWith("- topic:1 "))).singleElement()
            .satisfies(line -> assertThat(line).endsWith("알린 사실: (1) 마감 12월 31일"));
        assertThat(section.lines().filter(line -> line.startsWith("- 받아들인 문제 키"))).hasSize(2);
        assertThat(section).endsWith("</external-data>");
    }


    @Test
    @DisplayName("알린 발견과 문제 키의 상한은 따로 세고 넘친 수를 각각 적는다")
    void countsOmittedSeparately() {
        int findings = ProactiveCheckInput.REPORTED_FINDINGS_MAX + 3;
        int problems = ProactiveCheckInput.REPORTED_PROBLEMS_MAX + 2;

        String section = reportedSection(List.of(report(1L,
            IntStream.rangeClosed(1, findings).mapToObj(i -> finding(i)).toList(),
            IntStream.rangeClosed(1, problems).mapToObj(i -> "problem:" + i).toList())));

        assertThat(section.lines().filter(line -> line.startsWith("- topic:"))).hasSize(ProactiveCheckInput.REPORTED_FINDINGS_MAX);
        assertThat(section.lines().filter(line -> line.startsWith("- 받아들인"))).hasSize(ProactiveCheckInput.REPORTED_PROBLEMS_MAX);
        assertThat(section).endsWith("이 밖에 알린 발견 3개는 싣지 않았다.\n이 밖에 받아들인 문제 키 2개는 싣지 않았다.");
    }


    @Test
    @DisplayName("더 최근의 사건 보고가 많아도 살펴보기가 알린 발견은 밀려나지 않고, 사건의 넘친 수를 따로 적는다")
    void eventFindingsDoNotPushOutCheckFindings() {
        List<ReportedFinding> events = IntStream.rangeClosed(1, ProactiveCheckInput.REPORTED_FINDINGS_MAX + 5)
            .mapToObj(i -> new ReportedFinding("mail:" + i, "https://mail.example.com/" + i, "메일 " + i, List.of(), false)).toList();

        String section = reportedSection(List.of(
            report(2L, CheckTrigger.EVENT, events, List.of()),
            report(1L, List.of(finding(1, "마감 12월 31일")), List.of())));

        assertThat(section.lines().filter(line -> line.startsWith("- topic:1 "))).hasSize(1);
        assertThat(section.lines().filter(line -> line.startsWith("- mail:"))).hasSize(ProactiveCheckInput.REPORTED_EVENT_FINDINGS_MAX);
        assertThat(section).endsWith("이 밖에 사건에서 알린 발견 105개는 싣지 않았다.").doesNotContain("이 밖에 알린 발견");
    }


    @Test
    @DisplayName("알린 사실이 여럿이면 모두 번호를 붙여 싣고, 잘린 기록에만 잘렸다고 적으며, 사실이 없으면 사실 칸을 두지 않는다")
    void carriesEveryAnnouncedFact() {
        ReportedFinding cut = new ReportedFinding("topic:2", "https://example.com/2", "소식 2", List.of("마감 12월 31일"), true);

        String section = reportedSection(List.of(
            report(1L, List.of(finding(1, "마감 12월 31일", "만 19세 이상", "참가비 1만 원"), cut, finding(3)), List.of())));

        assertThat(section.lines().filter(line -> line.startsWith("- topic:1 "))).singleElement().asString()
            .endsWith(" · 알린 사실: (1) 마감 12월 31일 (2) 만 19세 이상 (3) 참가비 1만 원");
        assertThat(section.lines().filter(line -> line.startsWith("- topic:2 "))).singleElement().asString()
            .endsWith(" · 알린 사실: (1) 마감 12월 31일" + ProactiveCheckInput.FACTS_CUT);
        assertThat(section.lines().filter(line -> line.startsWith("- topic:3 "))).singleElement().asString()
            .doesNotContain("알린 사실");
    }


    @Test
    @DisplayName("같은 소식을 다른 주소로 다시 알려 두 줄이 남으면 계기와 상관없이 가장 최근에 알린 줄을 위에 적는다")
    void putsLatestLineOfSameNewsFirst() {
        ReportedFinding old = new ReportedFinding("topic:a", "https://example.com/old", "소식", List.of("마감 12월 1일"), false);
        ReportedFinding latest = new ReportedFinding("topic:a", "https://example.com/new", "소식", List.of("마감 12월 31일"), false);

        String section = reportedSection(List.of(
            report(2L, CheckTrigger.EVENT, List.of(latest), List.of()), report(1L, List.of(old), List.of())));

        assertThat(section.lines().filter(line -> line.startsWith("- topic:a "))).satisfiesExactly(
            line -> assertThat(line).contains("https://example.com/new").endsWith("알린 사실: (1) 마감 12월 31일"),
            line -> assertThat(line).contains("https://example.com/old").endsWith("알린 사실: (1) 마감 12월 1일"));
    }


    /** 봉인하지 않은 보고를 읽는다. */
    private static CheckReports plainReports() {
        return new CheckReports(null, null, null, null, null);
    }


    private static ReportedFinding finding(int number, String... facts) {
        return new ReportedFinding("topic:" + number, "https://example.com/" + number, "소식 " + number, List.of(facts), false);
    }


    private static ProactiveCheck report(long id, List<ReportedFinding> announced, List<String> problemKeys) {
        return report(id, CheckTrigger.MANUAL, announced, problemKeys);
    }


    private static ProactiveCheck report(long id, CheckTrigger trigger, List<ReportedFinding> announced, List<String> problemKeys) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, trigger, false, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(check, "id", id);
        check.succeed(CheckOutcome.FINDINGS, 0, 0, NOW);
        ReflectionTestUtils.setField(check, "reportText", CheckReportJsonConverter.write(
            new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of(), announced, problemKeys, CheckNews.EMPTY)));
        return check;
    }


    private static String reportedSection(List<ProactiveCheck> reported) {
        String input = inputWith(List.of(), reported);
        String heading = "\n\n최근 보고에서 알린 것\n";
        return input.substring(input.indexOf(heading) + heading.length(), input.indexOf("\n\n열린 할 일\n"));
    }


    private static String openSection(List<FollowUpSnapshot> open) {
        String input = inputWith(open, List.of());
        String heading = "\n\n열린 할 일\n";
        return input.substring(input.indexOf(heading) + heading.length());
    }


    private static String inputWith(List<FollowUpSnapshot> open, List<ProactiveCheck> reported) {
        ProactiveCheckRun.Deps deps = mock(ProactiveCheckRun.Deps.class);
        FollowUpService followUps = mock(FollowUpService.class);
        when(followUps.openAndProposedOf(1L)).thenReturn(open);
        when(deps.followUps()).thenReturn(followUps);
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.findByUserIdAndAgentIdAndReportTextIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
            1L, 2L, NOW.minus(WINDOW), CheckTrigger.SPOT_TRIGGERS)).thenReturn(reported);
        when(deps.checks()).thenReturn(checks);
        when(deps.reports()).thenReturn(plainReports());
        RoomConversations rooms = mock(RoomConversations.class);
        when(rooms.find(1L)).thenReturn(Optional.empty());
        when(deps.rooms()).thenReturn(rooms);
        when(deps.properties()).thenReturn(LiveProperties.fixed(ProactiveCheckProperties.class,
            new ProactiveCheckProperties(true, Duration.ofMinutes(4), 40, 3, 14, WINDOW, 20, 3)));
        when(deps.suggestions()).thenReturn(mock(FollowUpSuggestions.class));
        when(deps.wakeMemory()).thenReturn(mock(WakeMemoryRead.class));
        when(deps.plugins()).thenReturn((userId, agentId) -> List.of(new CheckPlugins.Attached("notes", "메모", false), new CheckPlugins.Attached("stocks", "주식", true)));
        CurrentUser owner = new CurrentUser(1L, "owner@example.test", "가", 1L, UserRole.MEMBER);
        ProactiveCheck current = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.MANUAL, false, NOW);
        return new ProactiveCheckInput(InstructionTestSupport.sets().current(), owner, 2L, current, null, deps).buildInput(new CheckNow(NOW, ZoneId.of("Asia/Seoul"), "Asia/Seoul"));
    }


    private static FollowUpSnapshot followUp(String title, FollowUpStatus status) {
        return new FollowUpSnapshot(
            UUID.randomUUID(), null, null, title, null, false, status, false, null, NOW, NOW, null, null, false, false, false, null, null);
    }


    private static ProactiveCheck storedReport(long id, String raw) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(check, "id", id);
        ReflectionTestUtils.setField(check, "reportText", raw);
        return check;
    }
}
