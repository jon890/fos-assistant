package com.bifos.assistant.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.feedback.application.DecisionFeedbackCleaner;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 보관 기간이 지난 반응 사건을 지우되 지금도 걸려 있는 숨김과 할 일 끝내기 확인 카드는 남기는지 실제 DB 로 본다. */
@BackendIntegrationTest
class DecisionFeedbackCleanerTest {

    private static final Instant NOW = Instant.parse("2026-10-04T09:00:00Z");
    private static final String CARD = "TASK_CATALOG";

    @Autowired
    ReactionLedger ledger;

    @Autowired
    DecisionFeedbackCleaner cleaner;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser dad;


    @BeforeEach
    void setUp() {
        String email = "feedback-cleaner-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("보관 기간이 지나 정리해도 마지막 숨김은 남는다")
    void keepsLastHideAfterRetention() {
        String stop = FeedbackSubjectType.TASK_CATALOG_STOP.key("stop-1");
        for (String eventKey : new String[] {"hide-1", "hide-2"}) {
            ledger.append(new ControlEntry(FeedbackEntry.ofKey(dad.id(), FeedbackSubjectType.TASK_CATALOG_STOP, stop,
                FeedbackEventType.DISMISSED, FeedbackActor.USER, NOW), CARD, null, eventKey));
        }

        int deleted = cleaner.clean(NOW.plus(Duration.ofDays(400)));

        assertThat(deleted).as("앞선 사건 같은 나머지는 지운다").isPositive();
        assertThat(ledger.byEventKey(dad.id(), "hide-1")).as("마지막이 아닌 숨김은 지운다").isEmpty();
        assertThat(ledger.currentControlsOfCard(dad.id(), CARD, FeedbackSubjectType.TASK_CATALOG_STOP))
            .extracting(record -> record.cardKey() + ":" + record.type())
            .as("마지막 숨김은 남는다")
            .containsExactly("TASK_CATALOG:DISMISSED");
        assertThat(ledger.byEventKey(dad.id(), "hide-2")).isPresent();
    }


    @Test
    @DisplayName("할 일 끝내기 확인 카드의 사건은 보관 기간이 지나도 지우지 않고, 같은 때의 할 일 제안 사건만 지운다")
    void keepsFollowUpConfirmCardsAfterRetention() {
        String card = "follow_up_confirm:1:" + UUID.randomUUID();
        String proposal = "follow_up:" + UUID.randomUUID();
        ledger.append(new ControlEntry(FeedbackEntry.ofKey(dad.id(), FeedbackSubjectType.FOLLOW_UP_CONFIRM, card,
            FeedbackEventType.SURFACED, FeedbackActor.AGENT, NOW), null, null, card));
        ledger.append(new ControlEntry(FeedbackEntry.ofKey(dad.id(), FeedbackSubjectType.FOLLOW_UP, proposal,
            FeedbackEventType.SURFACED, FeedbackActor.AGENT, NOW), null, null, null));

        cleaner.clean(NOW.plus(Duration.ofDays(400)));

        assertThat(jdbc.queryForList(
            "SELECT subject_key FROM decision_feedback_event WHERE user_id = ?", String.class, dad.id()))
                .as("카드 사건만 남는다")
                .containsExactly(card);
    }
}
