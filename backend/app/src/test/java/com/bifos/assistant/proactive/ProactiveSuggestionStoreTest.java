package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.purge.application.service.ConversationPurger;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.followup.application.dto.SuggestionOutcome;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 제안 저장 경로를 실제 DB 로 본다(ADR-20261101 / proactive-suggestion). 제안은 새 테이블이 아니라 할 일의
 * {@code PROPOSED} 줄이다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
class ProactiveSuggestionStoreTest extends ProactiveTestSupport {

    private static final ProposalText TEXT = new ProposalText("합성 근거라 지금 알려요.", "Gmail", "목요일 저녁에 다시 알려 드려요.", "목요일 저녁에 다시 알려 줘");
    private static final String TEXT_JSON = "\"reason\":\"합성 근거라 지금 알려요.\",\"source\":\"Gmail\",\"offer\":\"목요일 저녁에 다시 알려 드려요.\","
        + "\"startText\":\"목요일 저녁에 다시 알려 줘\"";

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpRepository followUpRows;

    @Autowired
    FollowUpSuggestions suggestions;

    @Autowired
    FollowUpStartDetails startDetails;

    @Autowired
    ConversationWriter conversationWriter;

    @Autowired
    ConversationPurger purger;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    TestPrimaryAgents primaries;


    @Test
    @DisplayName("깨우면 결과 블록의 제안이 점검 자리가 아니라 그 사용자의 기본 대화에 PROPOSED 줄로 저장되고 카드 글과 시작 글을 암호문으로 갖는다")
    void storesSuggestionsAsProposedRows() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);

        Long checkId = wake(user, agent, suggestionOutput());

        ProactiveCheck check = checks.findById(checkId).orElseThrow();
        List<FollowUp> rows = rowsOf(user);
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo(FollowUpStatus.PROPOSED);
            assertThat(row.userId()).isEqualTo(user.id());
            assertThat(row.conversationId()).as("점검 자리가 아니다").isNotEqualTo(check.conversationId());
            assertThat(conversations.findById(row.conversationId()).orElseThrow().purpose())
                .isEqualTo(ConversationPurpose.ROOM);
            assertThat(row.proposedByExecutionId()).isNotNull();
            assertThat(row.dedupeKey()).hasSize(64);
            assertThat(row.expiresAt()).isAfter(clock.instant());
        });
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.detailJson()).startsWith("v1.").doesNotContain("합성 근거");
            assertThat(startDetails.read(row)).contains(StartDetail.of(TEXT));
        });
        assertThat(followUps.list(user)).allSatisfy(each -> {
            assertThat(each.startText()).isEqualTo(TEXT.startText());
            assertThat(each.proposal().reason()).isEqualTo(TEXT.reason());
        });
    }


    @Test
    @DisplayName("결과 블록도 열린 제안 셋의 상한을 지키고 다른 에이전트와 만료·수락한 제안은 세지 않는다")
    void resultBlockSharesOpenProposalLimit() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        startManual(user, agent, suggestionOutput("첫 제안", "둘째 제안", "셋째 제안", "넷째 제안"));

        assertThat(rowsOf(user)).extracting(FollowUp::title).containsExactlyInAnyOrder("첫 제안", "둘째 제안", "셋째 제안");
        Long executionId = rowsOf(user).getFirst().proposedByExecutionId();
        assertThat(followUps.proposeSuggestion(executionId, List.of(new SuggestedItem("s4", "넷째 제안", TEXT))))
            .containsExactly(SuggestionOutcome.TOO_MANY_PROPOSALS);

        startManual(user, agent, singleSuggestionOutput("같은 에이전트의 다음 제안"));
        assertThat(rowsOf(user)).hasSize(3);
        startManual(user, newAgent(user), singleSuggestionOutput("다른 에이전트의 제안"));
        assertThat(rowsOf(user)).extracting(FollowUp::title).contains("다른 에이전트의 제안");

        followUps.accept(user, rowsOf(user).stream().filter(row -> row.title().equals("첫 제안")).findFirst().orElseThrow().publicId());
        assertThat(followUps.proposeSuggestion(executionId, List.of(new SuggestedItem("s4", "넷째 제안", TEXT))))
            .containsExactly(SuggestionOutcome.CREATED);
        clock.set(clock.instant().plus(Duration.ofDays(8)));
        assertThat(followUps.proposeSuggestion(executionId, List.of(new SuggestedItem("s5", "다섯째 제안", TEXT))))
            .containsExactly(SuggestionOutcome.CREATED);
        assertThat(followUps.proposeSuggestion(executionId, List.of(new SuggestedItem("s6", "여섯째 제안", TEXT))))
            .containsExactly(SuggestionOutcome.TOO_MANY_IN_RUN);
    }


    @Test
    @DisplayName("같은 실행의 같은 결과를 두 번 넘기면 제안이 하나이고 둘째는 DUPLICATE 다")
    void sameResponseTwiceKeepsOneSuggestion() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, suggestionOutput());
        Long executionId = rowsOf(user).getFirst().proposedByExecutionId();

        List<SuggestionOutcome> again = followUps.proposeSuggestion(
            executionId,
            List.of(
                new SuggestedItem("s1", "예시 제안 하나", TEXT),
                new SuggestedItem("s2", "예시 제안 둘", TEXT)));

        assertThat(again).containsExactly(SuggestionOutcome.DUPLICATE, SuggestionOutcome.DUPLICATE);
        assertThat(rowsOf(user)).hasSize(2);
    }


    @Test
    @DisplayName("제안은 실행 줄의 사용자에게만 생기고 다른 사용자의 줄과 섞이지 않는다")
    void suggestionBelongsToExecutionOwner() throws InterruptedException {
        CurrentUser first = owner();
        CurrentUser second = owner();
        wake(first, newAgent(first), suggestionOutput());
        wake(second, newAgent(second), singleSuggestionOutput("둘째 사용자의 제안"));

        assertThat(rowsOf(first)).hasSize(2);
        assertThat(rowsOf(second)).singleElement().satisfies(row -> assertThat(row.title()).isEqualTo("둘째 사용자의 제안"));
        Long foreign = jdbc.queryForObject(
            "SELECT COUNT(*) FROM follow_up f JOIN agent_execution e ON e.id = f.proposed_by_execution_id"
                + " WHERE f.user_id <> e.user_id AND f.user_id IN (?, ?)",
            Long.class,
            first.id(),
            second.id());
        assertThat(foreign).as("실행 주인과 다른 사용자의 제안 줄").isZero();
    }


    @Test
    @DisplayName("제안이 놓인 대화를 지우면 그 대화의 제안 줄과 본문이 지워지고 받아들인 할 일은 남기되 제안 본문만 비운다")
    void deletingConversationErasesSuggestions() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, suggestionOutput());
        FollowUp withDetail = rowsOf(user).stream().filter(row -> row.detailJson() != null).findFirst().orElseThrow();
        Long conversationId = withDetail.conversationId();
        followUps.accept(user, withDetail.publicId());

        conversationWriter.deleteIfActive(conversationId, user.id(), clock.instant().minusSeconds(60));
        assertThat(purger.purgeDue(clock.instant())).isGreaterThanOrEqualTo(1);

        List<FollowUp> left = rowsOf(user);
        assertThat(left).singleElement().satisfies(row -> {
            assertThat(row.publicId()).isEqualTo(withDetail.publicId());
            assertThat(row.status()).isEqualTo(FollowUpStatus.OPEN);
            assertThat(row.detailJson()).isNull();
            assertThat(row.detailKeyId()).isNull();
        });
    }


    @Test
    @DisplayName("대화 중 비서가 낸 제안도 대화를 지우면 줄과 까닭, 출처, 시작 글이 지워지고, 사용자가 시킨 할 일과 예약 작업의 시작 글은 그대로 남는다")
    void deletingConversationErasesProposalsOfChat() throws InterruptedException {
        CurrentUser user = owner();
        wake(user, newAgent(user), singleSuggestionOutput("살펴보기 제안"));
        Long conversationId = rowsOf(user).getFirst().conversationId();
        StartDetail proposal = StartDetail.of(TEXT);
        chatRow(user, conversationId, "기다리는 제안", proposal);
        FollowUp rejected = chatRow(user, conversationId, "거절한 제안", proposal);
        followUps.reject(user, rejected.publicId());
        FollowUp accepted = chatRow(user, conversationId, "받아들인 제안", proposal);
        followUps.accept(user, accepted.publicId());
        chatRow(user, conversationId, "바로 적지 못한 부탁", null);
        FollowUp scheduled = chatRow(user, conversationId, "예약한 할 일", null);
        followUps.accept(user, scheduled.publicId());
        FollowUp opened = followUpRows.findById(scheduled.id()).orElseThrow();
        startDetails.write(opened, new StartDetail("예약한 글", null, null, null));
        followUpRows.save(opened);

        conversationWriter.deleteIfActive(conversationId, user.id(), clock.instant().minusSeconds(60));
        assertThat(purger.purgeDue(clock.instant())).isGreaterThanOrEqualTo(1);

        List<FollowUp> left = rowsOf(user);
        assertThat(left).extracting(FollowUp::title).containsExactlyInAnyOrder("받아들인 제안", "바로 적지 못한 부탁", "예약한 할 일");
        assertThat(left).filteredOn(row -> row.detailJson() != null).singleElement()
            .satisfies(row -> assertThat(startDetails.read(row)).get().extracting(StartDetail::startText).isEqualTo("예약한 글"));
    }


    private FollowUp chatRow(CurrentUser user, Long conversationId, String title, StartDetail detail) {
        FollowUp row = FollowUp.proposed(user.id(), conversationId, null, title, "%064x".formatted(title.hashCode() & 0xffffffffL), null, false, clock.instant());
        followUpRows.saveAndFlush(row);
        if (detail != null) {
            startDetails.write(row, detail);
            followUpRows.saveAndFlush(row);
        }
        return row;
    }


    @Test
    @DisplayName("받아들이면 같은 줄이 OPEN 이 되고 할 일이 하나 더 생기지 않으며 만료 시각을 비운다")
    void acceptKeepsSameRow() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, singleSuggestionOutput("받아들일 제안"));
        FollowUp proposed = rowsOf(user).getFirst();

        FollowUpSnapshot accepted = followUps.accept(user, proposed.publicId());

        assertThat(accepted.status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(rowsOf(user)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(proposed.id());
            assertThat(row.status()).isEqualTo(FollowUpStatus.OPEN);
            assertThat(row.expiresAt()).isNull();
        });
    }


    @Test
    @DisplayName("만료 시각이 지난 제안은 할 일 목록에서 빠지고 받아들인 할 일은 만료되지 않는다")
    void expiredSuggestionLeavesList() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, suggestionOutput());
        FollowUp toAccept = rowsOf(user).getFirst();
        followUps.accept(user, toAccept.publicId());
        assertThat(followUps.list(user)).hasSize(2);

        clock.set(clock.instant().plus(Duration.ofDays(8)));

        assertThat(followUps.list(user)).extracting(FollowUpSnapshot::publicId).containsExactly(toAccept.publicId());
    }


    @Test
    @DisplayName("만료된 제안이 같은 제목의 새 제안을 막지 않고 만료된 줄은 받아들이지 못한다")
    void expiredSuggestionDoesNotBlockSameTitle() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, singleSuggestionOutput("매달 돌아오는 제안"));
        FollowUp old = rowsOf(user).getFirst();
        clock.set(clock.instant().plus(Duration.ofDays(8)));

        assertThatThrownBy(() -> followUps.accept(user, old.publicId())).isInstanceOf(ApiException.class);
        List<SuggestionOutcome> again = followUps.proposeSuggestion(
            old.proposedByExecutionId(), List.of(new SuggestedItem("next-month", "매달 돌아오는 제안", TEXT)));

        assertThat(again).containsExactly(SuggestionOutcome.CREATED);
        assertThat(rowsOf(user)).hasSize(2);
        assertThat(rowsOf(user).stream().filter(row -> row.id().equals(old.id())).findFirst().orElseThrow().openMarker())
            .as("만료된 줄은 열린 줄에서 빠진다")
            .isNull();
        assertThat(followUps.list(user)).singleElement().satisfies(each -> assertThat(each.title()).isEqualTo("매달 돌아오는 제안"));
    }


    @Test
    @DisplayName("제목이 없거나 카드 글이 빠지거나 시작 글이 상한을 넘는 항목은 INVALID 로 건너뛰고 나머지는 저장한다")
    void invalidItemIsSkipped() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, singleSuggestionOutput("기준 제안"));
        Long executionId = rowsOf(user).getFirst().proposedByExecutionId();
        ProposalText tooLong = new ProposalText(TEXT.reason(), TEXT.source(), TEXT.offer(), "가".repeat(ProposalText.START_TEXT_MAX + 1));
        ProposalText noReason = new ProposalText(null, TEXT.source(), TEXT.offer(), TEXT.startText());

        List<SuggestionOutcome> outcomes = followUps.proposeSuggestion(
            executionId,
            List.of(
                new SuggestedItem("a", "  ", TEXT),
                new SuggestedItem("b", "너무 긴 시작 글", tooLong),
                new SuggestedItem("c", "까닭 없는 제안", noReason),
                new SuggestedItem("d", "정상 제안", TEXT)));

        assertThat(outcomes)
            .containsExactly(SuggestionOutcome.INVALID, SuggestionOutcome.INVALID, SuggestionOutcome.INVALID, SuggestionOutcome.CREATED);
        assertThat(rowsOf(user)).hasSize(2);
    }


    @Test
    @DisplayName("실행 번호 묶음이 낸 제안 수는 아직 PROPOSED 인 줄만 세고 받아들인 줄과 다른 실행의 줄은 세지 않는다")
    void countsOnlyProposedRowsOfExecutions() throws InterruptedException {
        CurrentUser user = owner();
        Agent agent = newAgent(user);
        wake(user, agent, suggestionOutput());
        Long executionId = rowsOf(user).getFirst().proposedByExecutionId();
        assertThat(suggestions.countProposedBy(List.of(executionId))).isEqualTo(2);

        followUps.accept(user, rowsOf(user).getFirst().publicId());

        assertThat(suggestions.countProposedBy(List.of(executionId))).isEqualTo(1);
        assertThat(suggestions.countProposedBy(List.of(executionId + 1_000_000))).isZero();
        assertThat(suggestions.countProposedBy(List.of())).isZero();
    }


    /** 살펴보기 제안은 기본 대화에 놓이므로 기본 대화를 만들 수 있게 기본 비서를 둔다. */
    private CurrentUser owner() {
        CurrentUser user = newUser();
        primaries.make(user, newAgent(user));
        return user;
    }


    private List<FollowUp> rowsOf(CurrentUser user) {
        return followUpRows.findAll().stream()
            .filter(row -> row.userId().equals(user.id()))
            .toList();
    }


    /** 발견 하나와 제안 둘을 담은 결과 블록이다. */
    private String suggestionOutput() {
        return suggestionOutput("예시 제안 하나", "예시 제안 둘");
    }


    private String suggestionOutput(String... titles) {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < titles.length; i++) {
            items.append(i == 0 ? "" : ",").append("{\"id\":\"s").append(i + 1).append("\",\"title\":\"").append(titles[i])
                .append("\",").append(TEXT_JSON).append("}");
        }
        return candidateOutput().replace("\"report\":{", "\"suggestions\":[" + items + "],\"report\":{");
    }


    private String singleSuggestionOutput(String title) {
        return candidateOutput()
            .replace(
                "\"report\":{",
                "\"suggestions\":[{\"id\":\"only\",\"title\":\"" + title + "\"," + TEXT_JSON + "}],\"report\":{");
    }
}
