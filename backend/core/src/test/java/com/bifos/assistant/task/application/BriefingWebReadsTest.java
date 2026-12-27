package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices.ResumeScope;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * [이어 하기] 읽기 turn 의 브라우저 범위를 찾지 못할 때 막는 쪽으로 실패하는지 본다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과
 * 이어 하기(PR3)」). 저장소는 대역이고 주소는 지어낸 값이다.
 */
class BriefingWebReadsTest {

    private static final Long OWNER = 7L;
    private static final Long CHECK = 50L;
    private static final Instant NOW = Instant.parse("2026-11-03T00:00:00Z");
    private static final String WEB = "w1";

    private final TaskRepository tasks = mock(TaskRepository.class);
    private final BriefingItems items = mock(BriefingItems.class);
    private final ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ProactiveCheck check = mock(ProactiveCheck.class);
    private BriefingWebReads reads;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        reads = new BriefingWebReads(tasks, items, checks, mock(LiveProperties.class), transactions, mock(SavedLogins.class), mock(ConnectorSiteOwners.class),
            Clock.fixed(NOW, ZoneOffset.UTC));
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(mock(TransactionStatus.class)));
        when(check.id()).thenReturn(CHECK);
        recorded();
        when(checks.findLockedById(CHECK)).thenReturn(Optional.of(check));
        when(checks.findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(eq(OWNER), eq(CheckTrigger.BRIEFING), any())).thenReturn(List.of(check));
        service(true);
    }


    @Test
    @DisplayName("읽기 turn 의 루트 실행을 항목에 적으면 그 실행의 범위는 그 웹 서비스이고, 그 밖의 실행은 범위가 없다")
    void recordedRootIsScopedToItsService() {
        reads.started(CHECK, "r1", 71L);
        recorded(71L);

        assertThat(reads.resumed(OWNER, 71L)).map(scope -> scope.services().stream().map(web -> web.url()).toList()).contains(List.of("https://calendar.example.com/home"));
        assertThat(reads.resumed(OWNER, 99L)).as("읽기 turn 이 아닌 실행").isEmpty();
    }


    @Test
    @DisplayName("읽기 turn 뒤에 그 웹 서비스를 끄거나 지우면 범위는 그대로이고 서비스만 비어, 보통 대화의 권한으로 풀리지 않는다")
    void disabledOrDeletedServiceKeepsScopeWithoutService() {
        recorded(71L);

        service(false);
        assertThat(reads.resumed(OWNER, 71L)).as("끈 서비스").contains(new ResumeScope(List.of()));

        when(items.webServices(any())).thenReturn(Optional.of(List.of()));
        assertThat(reads.resumed(OWNER, 71L)).as("지운 서비스").contains(new ResumeScope(List.of()));
    }


    @Test
    @DisplayName("읽기 turn 의 루트 실행을 적다 예외가 나거나 그 항목이 없으면 그 실행은 서비스 없는 범위가 되어 브라우저 도구가 모두 거절된다")
    void unrecordedRootIsBlocked() {
        when(checks.findLockedById(CHECK)).thenThrow(new IllegalStateException("db"));
        reads.started(CHECK, "r1", 71L);

        when(checks.findLockedById(60L)).thenReturn(Optional.empty());
        reads.started(60L, "r1", 72L);
        reads.started(CHECK, "r9", 73L);

        assertThat(reads.resumed(OWNER, 71L)).as("적다 예외").contains(new ResumeScope(List.of()));
        assertThat(reads.resumed(OWNER, 72L)).as("브리핑 줄이 없다").contains(new ResumeScope(List.of()));
        verify(checks, never()).recordResumeItems(anyLong(), any());
    }


    @Test
    @DisplayName("로그인 카드 뒤에 이어 가는 turn 은 앞 읽기 turn 의 항목에 더해지고, 앞 실행을 적지 못했거나 찾다 예외가 나면 새 루트도 막는다")
    void continuedTurnInheritsScopeOrIsBlocked() {
        recorded(71L);
        reads.continued(OWNER, 71L, 81L);
        verify(checks).recordResumeItems(eq(CHECK), any());

        reads.unknown(75L);
        reads.continued(OWNER, 75L, 85L);
        assertThat(reads.resumed(OWNER, 85L)).as("앞 실행을 적지 못했다").contains(new ResumeScope(List.of()));

        when(checks.findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(eq(OWNER), eq(CheckTrigger.BRIEFING), any()))
            .thenThrow(new IllegalStateException("db"));
        reads.continued(OWNER, 71L, 86L);
        when(checks.findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(eq(OWNER), eq(CheckTrigger.BRIEFING), any())).thenReturn(List.of(check));
        assertThat(reads.resumed(OWNER, 86L)).as("찾다 예외").contains(new ResumeScope(List.of()));
    }


    @Test
    @DisplayName("[이어 하기] 여럿이 한 turn 으로 합쳐져 로그인 줄 둘이 같은 루트 실행을 가지면 범위는 두 서비스 모두이고, 이어 가는 turn 도 두 줄에 더해진다")
    void mergedResumeTurnIsScopedToEveryPickedService() {
        String other = "w9z8y7x6w";
        when(check.resumeItems()).thenReturn(ResumeItems.of(List.of(
            ResumeItems.Item.ofWeb("r1", WEB, NOW).withRun(71L), ResumeItems.Item.ofWeb("r2", other, NOW).withRun(71L))));
        Task task = mock(Task.class);
        when(tasks.findFirstByOwnerUserIdAndKind(OWNER, TaskKind.BRIEFING)).thenReturn(Optional.of(task));
        when(items.webServices(task)).thenReturn(Optional.of(List.of(
            new BriefingWebService(WEB, "example.com", "https://calendar.example.com/home", "example.com", "오늘 일정", true, true, NOW),
            new BriefingWebService(other, "example.org", "https://news.example.org/", "example.org", "새 글", true, true, NOW))));

        assertThat(reads.resumed(OWNER, 71L)).map(scope -> scope.services().stream().map(web -> web.url()).toList())
            .contains(List.of("https://calendar.example.com/home", "https://news.example.org/"));

        reads.continued(OWNER, 71L, 81L);
        verify(checks, times(2)).recordResumeItems(eq(CHECK), any());
    }


    @Test
    @DisplayName("읽기 turn 이 아닌 실행에서 이어 가는 turn 은 범위가 없는 보통 대화다")
    void continuedFromOrdinaryTurnStaysUnscoped() {
        recorded(71L);

        reads.continued(OWNER, 90L, 91L);

        assertThat(reads.resumed(OWNER, 91L)).isEmpty();
        verify(checks, never()).recordResumeItems(anyLong(), any());
    }


    /** 브리핑 줄의 웹 항목 r1 이 그 루트 실행들을 가진다. */
    private void recorded(Long... roots) {
        ResumeItems.Item item = ResumeItems.Item.ofWeb("r1", WEB, NOW);
        for (Long root : roots) {
            item = item.withRun(root);
        }
        when(check.resumeItems()).thenReturn(ResumeItems.of(List.of(item)));
    }


    private void service(boolean enabled) {
        Task task = mock(Task.class);
        when(tasks.findFirstByOwnerUserIdAndKind(OWNER, TaskKind.BRIEFING)).thenReturn(Optional.of(task));
        when(items.webServices(task)).thenReturn(Optional.of(List.of(
            new BriefingWebService(WEB, "example.com", "https://calendar.example.com/home", "example.com", "오늘 일정", enabled, true, NOW))));
    }
}
