package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 만료된 결제 화면의 카드가 열려 있는 동안 비서가 그 탭에서 연 주문 내역을 언제 읽을 수 있는지 본다. */
class PaymentLookupTabTest extends ProductOfferTestBase {
    private static final String TAB = "TAB7";
    private static final String SHEET = "https://shop.example/order/1";
    private static final String ORDERS = "https://shop.example/orders";

    @Autowired
    BrowserKeptTabs keptTabs;
    @Autowired
    BrowserScreens browserScreens;
    @Autowired
    PaymentPopupGrant popups;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    PaymentFlows flows;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    AgentExecutionRepository executions;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(paymentScreens).judge(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("만료를 확인한 뒤 비서가 넘긴 탭에 주문 내역을 열면 카드가 열려 있어도 읽을 수 있고, 구매 조작과 탭 닫기는 계속 막는다")
    void readsOrdersOpenedInHandedTab() {
        expired();

        open(SHEET, ORDERS);

        assertThat(kept(own())).as("비서가 연 주문 내역").isFalse();
        assertThat(kept(own().forActs())).as("주문 상세 링크와 일반 조작").isFalse();
        assertThat(keptTabs.protection(user.id(), TAB, now.minus(Duration.ofHours(1)), own())).as("구매 조작").isEqualTo(BrowserTabProtection.KEPT);
        assertThat(keptTabs.kept(user.id(), TAB, now.minus(Duration.ofHours(1)))).as("탭 닫기").isTrue();
    }


    @Test
    @DisplayName("만료를 확인했어도 넘긴 결제 화면이 그대로 떠 있거나 같은 주소를 다시 열었거나 앞 주소를 모르면 읽지 못한다")
    void keepsHandedScreenUntilLeft() {
        expired();
        assertThat(kept(own())).as("아직 넘긴 화면").isTrue();

        open(SHEET, SHEET + "#pay");
        assertThat(kept(own())).as("같은 주소").isTrue();
        open(SHEET, ORDERS);
        open(ORDERS, SHEET);
        assertThat(kept(own())).as("내역을 봤다가 넘긴 주소로 돌아왔다").isTrue();
    }


    @Test
    @DisplayName("떠나기 전 화면의 주소를 모르면 주문 내역을 열었어도 읽지 못한다")
    void keepsTabWhenHandedAddressUnknown() {
        expired();

        open(null, ORDERS);

        assertThat(kept(own())).isTrue();
    }


    @Test
    @DisplayName("만료를 확인하기 전에는 그 탭에 다른 주소가 열렸어도 읽지 못한다")
    void keepsTabWhileHanded() {
        ConnectorAction sheet = handSheet();

        open(SHEET, ORDERS);

        assertThat(codec.open(sheet).orElseThrow().phase()).isEqualTo(PaymentPhase.HANDED);
        assertThat(kept(own())).isTrue();
    }


    @Test
    @DisplayName("다른 대화와 다른 하위 작업은 비서가 연 주문 내역도 읽지 못한다")
    void otherWorkCannotRead() {
        expired();
        open(SHEET, ORDERS);

        assertThat(kept(new BrowserTabScope(conversationId() + 1000, null))).as("다른 대화").isTrue();
        assertThat(kept(new BrowserTabScope(conversationId(), 1_000_000L))).as("같은 대화의 다른 하위 작업").isTrue();
        assertThat(kept(null)).as("범위를 모르는 호출").isTrue();
        assertThat(kept(new BrowserTabScope(conversationId() + 1000, null).forActs())).as("다른 대화의 조작").isTrue();
        assertThat(kept(new BrowserTabScope(conversationId(), 1_000_000L).forActs())).as("다른 하위 작업의 조작").isTrue();
    }


    @Test
    @DisplayName("사람이 만료된 화면을 다시 열면 바로 다시 지키고, 닫은 뒤에도 비서가 내역을 새로 열어야 읽는다")
    void protectsAgainWhenViewed() {
        ConnectorAction sheet = expired();
        open(SHEET, ORDERS);

        try (var screen = CardScreen.open(browserScreens, user.id(), sheet.publicId())) {
            assertThat(kept(own())).as("사람이 보는 동안").isTrue();
            assertThat(kept(own().forActs())).as("사람이 보는 동안의 조작").isTrue();
        }
        assertThat(kept(own())).as("닫은 뒤 비서가 아직 열지 않았다").isTrue();

        open("https://shop.example/pay/2", "https://shop.example/pay/2");
        open("https://shop.example/pay/2", "https://shop.example/pay/2");
        assertThat(kept(own())).as("사람이 옮겨 둔 화면을 그대로 두 번 다시 열었다").isTrue();
        open("https://shop.example/pay/2", ORDERS);
        assertThat(kept(own())).as("비서가 내역을 다시 열었다").isFalse();
    }


    @Test
    @DisplayName("비서가 연 주문 내역을 사람이 잠깐 보고 닫았으면, 비서가 같은 내역 주소를 다시 열어 읽을 수 있다")
    void readsSameOrdersAfterGlance() {
        ConnectorAction sheet = expired();
        open(SHEET, ORDERS);
        try (var screen = CardScreen.open(browserScreens, user.id(), sheet.publicId())) {
            assertThat(kept(own())).isTrue();
        }

        open(ORDERS, ORDERS);

        assertThat(kept(own())).isFalse();
    }


    @Test
    @DisplayName("내역에 주문이 없어 주문서를 다시 여는 중에는 비서가 연 새 주문서를 읽고, 그 주문서를 사람에게 넘기면 다시 읽지 못한다")
    void readsNewSheetWhileReopening() {
        ConnectorAction sheet = expired();
        open(SHEET, ORDERS);
        paymentHandoffs.report(user.id(), origin(), codec.open(reload(sheet)).orElseThrow().lookup().lookupId(), PaymentReports.handed(true, List.of()));
        assertThat(codec.open(reload(sheet)).orElseThrow().phase()).isEqualTo(PaymentPhase.REOPENING);

        open(ORDERS, SHEET);
        assertThat(kept(own())).as("새로 연 주문서").isFalse();

        hand();
        assertThat(kept(own())).as("다시 넘긴 주문서").isTrue();
        assertThat(kept(own().forActs())).as("다시 넘긴 주문서의 조작").isTrue();

        flows.view(user.id(), conversationId(), reload(latest()).publicId(), true);
        assertThat(codec.open(reload(sheet)).orElseThrow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        open(SHEET, ORDERS);
        assertThat(kept(own())).as("다시 만료된 뒤 연 주문 내역").isFalse();
    }


    @Test
    @DisplayName("앞 결제의 내역을 확인하는 동안 다른 상품의 주문서를 같은 탭으로 넘기면, 앞 결제 때문에 새 카드의 화면이 풀리지 않는다")
    void otherCardKeepsSameTab() {
        ConnectorAction first = expired();
        open(SHEET, ORDERS);
        assertThat(kept(own())).isFalse();

        assertThat(paymentHandoffs.open(user.id(), origin(), TAB, PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "유리컵", List.of("파랑"), 1, 9900L, true)).opened()).isTrue();

        assertThat(codec.open(reload(first)).orElseThrow().phase()).as("앞 결제는 아직 확인 중").isEqualTo(PaymentPhase.LOOKUP);
        assertThat(latest().paymentRootId()).as("새 묶음").isNotEqualTo(reload(first).paymentRootId());
        assertThat(kept(own())).as("새 카드의 화면 읽기").isTrue();
        assertThat(kept(own().forActs())).as("새 카드의 화면 조작").isTrue();
    }


    private boolean kept(BrowserTabScope scope) {
        return keptTabs.keptTabs(user.id(), now.minus(Duration.ofHours(1)), scope).contains(TAB);
    }


    private BrowserTabScope own() {
        return new BrowserTabScope(conversationId(), null);
    }


    /** 비서가 넘긴 탭에 주소를 열었다. */
    private void open(String before, String address) {
        popups.opened(executions.findById(origin()).orElseThrow(), TAB, before, address, address);
    }


    /** 사람이 넘겨받은 화면을 여니 만료였고, 비서가 주문 내역을 읽을 차례다. */
    private ConnectorAction expired() {
        ConnectorAction sheet = handSheet();
        flows.view(user.id(), conversationId(), sheet.publicId(), true);
        ConnectorAction row = reload(sheet);
        assertThat(codec.open(row).orElseThrow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(row.handoff().closedAt()).as("카드는 열려 있다").isNull();
        return row;
    }


    private ConnectorAction handSheet() {
        hand();
        return actions.findAll().stream().filter(row -> row.handoff() != null && TAB.equals(row.handoff().tab())).findFirst().orElseThrow();
    }


    private void hand() {
        assertThat(paymentHandoffs.open(user.id(), origin(), TAB, PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 18900L)).opened()).isTrue();
    }


    /** 이 탭으로 마지막에 넘긴 줄이다. */
    private ConnectorAction latest() {
        return actions.findAll().stream().filter(row -> row.handoff() != null && TAB.equals(row.handoff().tab()))
            .max(Comparator.comparing(ConnectorAction::id)).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction row) {
        return actions.findByPublicId(row.publicId()).orElseThrow();
    }


    private Long origin() {
        return jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
    }
}
