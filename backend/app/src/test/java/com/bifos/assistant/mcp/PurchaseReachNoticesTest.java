package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.tool.delegate.application.DelegateToolBeans;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateStepsArguments;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.purchase.application.dto.PurchaseReachNotice;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 결제가 확인되지 않은 사이트를 언제 무엇으로 알리는지 실제 DB 로 본다(docs/features/connectors/purchase-site-reach/design.md 「안내할 사실」). 값은 합성이다. */
@BackendIntegrationTest
class PurchaseReachNoticesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROFILE = "purchase-reach-notice";
    private static final long GROUP = 7_301L;
    @Autowired
    PurchaseReachNotices notices;
    @Autowired
    PurchaseReach reach;
    @Autowired
    AppUserRepository users;
    @Autowired
    ConversationRepository conversations;
    @Autowired
    AgentExecutionRepository executions;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactionManager;

    private final List<Long> created = new ArrayList<>();
    private AppUser me;


    @BeforeEach
    void setUp() {
        me = user(GROUP);
    }


    @AfterEach
    void tearDown() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        for (Long id : created) {
            jdbc.update("delete from conversation where user_id = ?", id);
            users.deleteById(id);
        }
    }


    @Test
    @DisplayName("기록이 없는 사이트는 단계 없이 사이트만 주고, 주소와 하위 도메인은 등록 도메인으로 모으며, 도메인이 아닌 글은 버린다")
    void givesSiteWithoutStage() {
        JsonNode body = body(notices.claim(turn(me), List.of("https://shop.example.com/cup", "www.example.com", "올리브영", "", "example.org")));

        assertThat(body.path("sites")).extracting(site -> site.path("site").asString()).containsExactly("example.com", "example.org");
        assertThat(body.path("sites")).noneMatch(site -> site.has("reached"));
        assertThat(body.path("instruction").asString()).contains("한 문장", "처음");
        assertThat(notices.claim(turn(me), List.of("올리브영")).sites()).isEmpty();
    }


    @Test
    @DisplayName("같은 그룹에서 가장 멀리 간 단계를 주고 사람과 시각은 주지 않으며, 다른 그룹의 기록은 쓰지 않는다")
    void usesFarthestStageOfGroup() {
        reach(me, "example.com", PurchaseStage.ITEM);
        reach(user(GROUP), "example.com", PurchaseStage.ORDER_SHEET);
        reach(user(GROUP), "example.com", PurchaseStage.LOGIN);
        reach(user(GROUP + 1), "example.com", PurchaseStage.PAID);

        JsonNode site = body(notices.claim(turn(me), List.of("example.com"))).path("sites").get(0);

        assertThat(site.path("reached").asString()).isEqualTo("주문서");
        assertThat(site.propertyNames()).containsExactlyInAnyOrder("site", "reached");
    }


    @Test
    @DisplayName("그룹의 누구든 실제 결제가 확인된 사이트는 알리지 않는다")
    void paidSiteIsNotTold() {
        reach(user(GROUP), "example.com", PurchaseStage.PAID);

        assertThat(notices.claim(turn(me), List.of("example.com", "example.org")).sites()).containsExactly("example.org");
    }


    @Test
    @DisplayName("평가 전용 사용자의 기록은 다른 사용자에게 쓰지 않고, 평가 전용 사용자는 자기 기록만 읽는다")
    void separatesEvaluationUser() {
        AppUser evaluation = user(GROUP);
        jdbc.update("update app_user set evaluation = true where id = ?", evaluation.id());
        reach(evaluation, "example.com", PurchaseStage.PAID);
        reach(me, "example.org", PurchaseStage.PAID);

        assertThat(notices.claim(turn(me), List.of("example.com")).sites()).containsExactly("example.com");
        assertThat(notices.claim(turn(evaluation), List.of("example.com", "example.org")).sites()).containsExactly("example.org");
    }


    @Test
    @DisplayName("한 사용자의 기록이 깨져 있으면 그 사용자의 기록만 없는 것으로 보고 나머지로 알린다")
    void skipsUnreadableMember() {
        AppUser broken = user(GROUP);
        jdbc.update("update app_user set purchase_reach = '{' where id = ?", broken.id());
        reach(me, "example.com", PurchaseStage.PAY_CARD);

        assertThat(body(notices.claim(turn(me), List.of("example.com"))).path("sites").get(0).path("reached").asString()).isEqualTo("결제 직전");
    }


    @Test
    @DisplayName("같은 대화에서는 다른 실행이 물어도 사이트당 한 번만 주고, 새 대화에서는 다시 준다")
    void tellsOncePerConversation() {
        AgentExecution first = turn(me);
        AgentExecution second = McpCallSigner.running(executions, me.id(), first.conversationId(), PROFILE, McpCallSigner.newRoot());

        assertThat(notices.claim(first, List.of("example.com")).sites()).containsExactly("example.com");
        assertThat(notices.claim(second, List.of("example.com", "example.org")).sites()).containsExactly("example.org");
        assertThat(notices.claim(turn(me), List.of("example.com")).sites()).containsExactly("example.com");
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"CANCELLED", "FAILED"})
    @DisplayName("알릴 사이트를 받은 실행이 중지되거나 실패하면 같은 대화의 다음 실행이 다시 받고, 그 실행이 성공하면 되풀이하지 않는다")
    void tellsAgainAfterStoppedOrFailedRun(String ended) {
        AgentExecution first = turn(me);
        AgentExecution second = McpCallSigner.running(executions, me.id(), first.conversationId(), PROFILE, McpCallSigner.newRoot());
        AgentExecution third = McpCallSigner.running(executions, me.id(), first.conversationId(), PROFILE, McpCallSigner.newRoot());
        assertThat(notices.claim(first, List.of("example.com")).sites()).containsExactly("example.com");
        assertThat(notices.claim(second, List.of("example.com")).sites()).isEmpty();

        jdbc.update("update agent_execution set status = ? where id = ?", ended, first.id());

        assertThat(notices.claim(second, List.of("example.com")).sites()).containsExactly("example.com");
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where id = ?", second.id());
        assertThat(notices.claim(third, List.of("example.com")).sites()).isEmpty();
    }


    @Test
    @DisplayName("맡긴 뒤 결과를 만들다 예외로 끝나면 남긴 줄을 지워 다시 알리고, 결과를 만들었으면 그대로 둔다")
    void releasesWhenResultFails() {
        AgentExecution caller = turn(me);
        PurchaseReachNotice lost = notices.claim(caller, List.of("example.com"));
        assertThatThrownBy(() -> notices.keepUnlessFailed(lost, () -> {
            throw new IllegalStateException("기다리다 실패");
        })).isInstanceOf(IllegalStateException.class);

        PurchaseReachNotice again = notices.claim(caller, List.of("example.com"));
        assertThat(again.sites()).containsExactly("example.com");
        assertThat(notices.keepUnlessFailed(again, () -> "결과")).isEqualTo("결과");
        assertThat(notices.claim(caller, List.of("example.com")).sites()).isEmpty();
    }


    @Test
    @DisplayName("바로 맡긴 일을 기다린 뒤 결과를 만들다 실패하면 안내가 비서에게 가지 못했으므로 다시 알린다")
    void delegationThatCannotAnswerTellsAgain() {
        AgentExecution origin = turn(me);
        var works = mock(WorkDelegations.class);
        when(works.kindOf(origin)).thenReturn(WorkOrigin.WORK);
        when(works.create(any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.saved(1L, List.of(1L)));
        var waiter = mock(DelegationWaiter.class);
        when(waiter.awaitWork(origin, 1L)).thenReturn(new WorkWait(
            List.of(new WorkLine(1L, 1L, "컵 사기", null, SubtaskStatus.PAUSED, List.of(), null, null, null, false)), true, false, true, false));
        var waits = mock(SubtaskWaits.class);
        when(waits.of(any(), any())).thenThrow(new IllegalStateException("기다리는 일을 읽지 못했다"));
        var tools = DelegateToolBeans.builder().works(works).waiter(waiter).clock(Clock.systemUTC()).waits(waits).notices(notices).build().delegate();
        var caller = new McpCaller(new CurrentUser(me.id(), me.email(), me.displayName(), me.groupId(), me.role()), origin,
            new McpCallContext("root", "session", "call"));
        var buy = new AgentDelegateStepsArguments(JSON.readTree("""
            {"steps": [{"key": "shop", "name": "컵 사기", "agent_code": "shop", "task": "컵을 산다", "purchase_scope": "BUY", "purchase_sites": ["example.com"]}]}"""));

        assertThatThrownBy(() -> tools.delegateSteps(caller, buy)).hasMessage("기다리는 일을 읽지 못했다");

        assertThat(notices.claim(origin, List.of("example.com")).sites()).containsExactly("example.com");
    }


    @Test
    @DisplayName("같은 대화의 두 실행이 동시에 물으면 한쪽만 받는다")
    void onlyOneOfTwoConcurrentCallsIsTold() {
        AgentExecution first = turn(me);
        AgentExecution second = McpCallSigner.running(executions, me.id(), first.conversationId(), PROFILE, McpCallSigner.newRoot());

        var one = CompletableFuture.supplyAsync(() -> notices.claim(first, List.of("example.com")));
        var other = CompletableFuture.supplyAsync(() -> notices.claim(second, List.of("example.com")));

        assertThat(List.of(one.join(), other.join())).filteredOn(notice -> !notice.sites().isEmpty()).hasSize(1);
    }


    @Test
    @DisplayName("맡기기가 거절되거나 예외로 끝나면 이번에 남긴 줄만 지워 다시 맡길 때 알리고, 받아들여지면 그대로 둔다")
    void releasesOnlyWhenRefused() {
        AgentExecution caller = turn(me);
        notices.claim(caller, List.of("example.org"));

        notices.keepIfAccepted(notices.claim(caller, List.of("example.com")), () -> WorkCreated.refused(Refusal.INVALID_STEPS, "고친다"));
        assertThat(notices.claim(caller, List.of("example.org")).sites()).isEmpty();

        PurchaseReachNotice again = notices.claim(caller, List.of("example.com"));
        assertThat(again.sites()).containsExactly("example.com");
        assertThatThrownBy(() -> notices.keepIfAccepted(again, () -> {
            throw new IllegalStateException("저장 실패");
        })).isInstanceOf(IllegalStateException.class);

        PurchaseReachNotice last = notices.claim(caller, List.of("example.com"));
        assertThat(last.sites()).containsExactly("example.com");
        notices.keepIfAccepted(last, () -> WorkCreated.saved(1L, List.of(1L)));
        assertThat(notices.claim(caller, List.of("example.com")).sites()).isEmpty();
    }


    private AppUser user(long group) {
        AppUser saved = users.save(AppUser.of("purchase-notice-" + UUID.randomUUID() + "@example.com", "purchase-notice", group, UserRole.MEMBER));
        created.add(saved.id());
        return saved;
    }


    private AgentExecution turn(AppUser owner) {
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "구매", null, Instant.now()));
        return McpCallSigner.running(executions, owner.id(), conversation.id(), PROFILE, McpCallSigner.newRoot());
    }


    private void reach(AppUser owner, String site, PurchaseStage stage) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> reach.reach(owner.id(), site, stage));
    }


    private static JsonNode body(PurchaseReachNotice notice) {
        return JSON.readTree(JSON.writeValueAsString(notice.body()));
    }
}
