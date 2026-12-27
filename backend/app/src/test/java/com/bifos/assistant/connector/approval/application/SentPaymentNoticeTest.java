package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.payment.application.PaymentHandoffReminders;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;

/** 비서가 결제를 보낸 뒤의 휴대폰 알림과 비서가 읽는 기다림 글이 다시 결제하라고 하지 않는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class SentPaymentNoticeTest extends ChoiceSubmissionTest {
    @Autowired
    private PaymentHandoffs handedPayments;
    @Autowired
    private PaymentHandoffReminders paymentReminders;
    @Autowired
    private NotificationRepository sentNotices;
    @Autowired
    private UserBrowserRepository browserRows;


    @AfterEach
    void removeBrowser() {
        jdbc.update("delete from user_browser where user_id = ?", user.id());
    }


    @Test
    @DisplayName("비서가 결제를 보내고 인증 화면을 넘기면 처음 알림과 다시 알림 모두 인증을 마쳐 달라고 한다")
    void sentPaymentAsksForVerification() {
        // 브라우저가 꺼져 있으면 다시 알리지 않고 바로 할 일로 내린다
        Instant started = clock.instant().minusSeconds(60);
        var browser = UserBrowser.create(user.id(), UserBrowserService.profileKey(user.id()), started);
        browser.beginStart(started);
        browser.markRunning("container-" + user.id(), started);
        browserRows.saveAndFlush(browser);
        paymentSent();
        paymentReminders.remind(clock.instant().plus(Duration.ofMinutes(3)));

        assertThat(notices()).hasSize(2).allSatisfy(notice -> {
            assertThat(notice.title()).isEqualTo("결제 인증 화면이 떴어요");
            assertThat(notice.body()).doesNotContain("결제를 마쳐");
        });
        assertThat(notices().getLast().body()).isEqualTo("결제 인증이 아직 끝나지 않았어요. 화면을 열어 인증을 마쳐 주세요.");
    }


    @Test
    @DisplayName("사람이 직접 결제하는 주문서를 넘기면 알림은 전과 같이 결제를 마쳐 달라고 한다")
    void orderSheetAsksForPayment() {
        sheetHanded();
        paymentReminders.remind(clock.instant().plus(Duration.ofMinutes(3)));

        assertThat(notices()).hasSize(2).allSatisfy(notice -> assertThat(notice.title()).isEqualTo("결제 차례예요"));
        assertThat(notices().getLast().body()).isEqualTo("결제 화면이 아직 기다리고 있어요. 열어서 결제를 마쳐 주세요.");
    }


    @Test
    @DisplayName("비서가 결제를 보내고 인증을 기다리면, 진행 상황을 읽는 비서에게 결제 차례라고 하지 않고 결제를 보냈다고 알린다")
    void sentPaymentWaitsForVerification() {
        paymentSent();

        assertThat(waitingOn()).singleElement().satisfies(text -> assertThat(text).startsWith("결제를 보냈어요").contains("인증", "다시 결제하지 마세요").doesNotContain("결제 차례"));
    }


    @Test
    @DisplayName("사람이 직접 결제하는 주문서를 넘기면, 진행 상황을 읽는 비서에게 전과 같이 결제 차례라고 알린다")
    void orderSheetWaitsForPayment() {
        sheetHanded();

        assertThat(waitingOn()).singleElement().satisfies(text -> assertThat(text).startsWith("결제 차례예요").doesNotContain("보냈"));
    }


    private void paymentSent() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
    }


    private void sheetHanded() {
        Long run = jdbc.queryForObject("select current_execution_id from delegated_subtask where user_id = ?", Long.class, user.id());
        assertThat(handedPayments.open(user.id(), run, "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 18900L)).opened()).isTrue();
    }


    private List<String> waitingOn() {
        return waits.waitingOn(jdbc.queryForObject("select id from delegated_subtask where user_id = ?", Long.class, user.id()));
    }


    private List<Notification> notices() {
        return sentNotices.findAll(Sort.by("id")).stream()
            .filter(row -> user.id().equals(row.userId()) && row.kind() == NotificationKind.HANDOFF_REQUESTED).toList();
    }
}
