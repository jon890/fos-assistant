package com.bifos.assistant.finishedwork.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.finishedwork.application.dto.WriteTurn;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedLine;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.worklog.application.dto.SettledWorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 원고 저장 승인은 묶이지 않고, 결과 모름이면 원고 저장 카드의 안내 종류를 준다(todo-screen 스펙 DECISION11, 설계 「펼친 내용(PR1)」). */
class FinishedItemsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");
    private static final Long ROOM = 1L;
    private static final Long ANSWER = 10L;


    @Test
    @DisplayName("같은 답의 같은 도구라도 원고 저장 승인은 한 줄씩이고, 결과 모름 원고 저장은 CONTENT_DRAFT 안내를 갖는다")
    void contentDraftApprovals() {
        FinishedApproval saved = draft(ActionStatus.SUCCEEDED, FROM.plusSeconds(10));
        FinishedApproval unknown = draft(ActionStatus.UNKNOWN, FROM.plusSeconds(20));
        FinishedItems items = new FinishedItems(ZoneId.of("Asia/Seoul"), FROM, FROM.plusSeconds(7 * 86400), Map.of(ANSWER, ANSWER), Set.of(ANSWER),
            Map.of(ROOM, new ConversationFact(ROOM, UUID.randomUUID(), ConversationPurpose.ROOM, false)), Map.of(), Map.of(), Map.of(), Map.of());

        List<FinishedItem> found = items.build(List.of(), List.of(), List.of(saved, unknown), List.of());

        assertThat(found).extracting(FinishedItem::key)
            .containsExactly("approval:" + unknown.publicId(), "approval:" + saved.publicId());
        assertThat(found.getFirst().state()).isEqualTo(FinishedStateView.UNKNOWN);
        assertThat(found.getFirst().detail().acknowledgeNotice()).isEqualTo("CONTENT_DRAFT");
        assertThat(found.getLast().detail().acknowledgeNotice()).isNull();
    }


    @Test
    @DisplayName("같은 질문 재시도는 한 카드로 모으고 문구가 같은 별개 질문은 나눈다. 개별 화면 조작은 펼친 줄에만 있다")
    void groupsRetriesOfSameQuestion() {
        UUID room = UUID.randomUUID();
        ConversationFact fact = new ConversationFact(ROOM, room, ConversationPurpose.ROOM, false);
        String ask = "메일 제목 확인해 줘";
        FinishedItems items = new FinishedItems(ZoneId.of("Asia/Seoul"), FROM, FROM.plusSeconds(7 * 86400),
            Map.of(10L, 10L, 11L, 11L, 12L, 12L), Set.of(10L, 11L, 12L), Map.of(ROOM, fact), Map.of(room, fact),
            Map.of(), Map.of(), Map.of(10L, new WriteTurn(null, ask, 1L, false), 11L, new WriteTurn("메일을 확인했어요.", ask, 1L, true),
                12L, new WriteTurn(null, ask, 2L, false)));
        SettledWorkLog first = write(room, 10L, 10, WorkLogResult.FAILED);
        SettledWorkLog retry = write(room, 11L, 20, WorkLogResult.DONE);
        SettledWorkLog other = write(room, 12L, 30, WorkLogResult.DONE);

        List<FinishedItem> found = items.build(List.of(), List.of(), List.of(), List.of(first, retry, other));

        assertThat(found).extracting(FinishedItem::key, FinishedItem::title)
            .containsExactly(tuple("log:" + other.publicId(), ask),
                tuple("logs:" + first.publicId(), ask));
        FinishedItem grouped = found.getLast();
        assertThat(grouped.state()).isEqualTo(FinishedStateView.FAILED);
        assertThat(grouped.chat().executionId()).isEqualTo(11L);
        assertThat(grouped.detail().ask()).isEqualTo(ask);
        assertThat(grouped.detail().lines()).extracting(FinishedLine::state)
            .containsExactly(FinishedStateView.FAILED, FinishedStateView.DONE);
    }


    @Test
    @DisplayName("나중 시도가 성공으로 답했어도 앞 시도의 결과 모름은 남고 부탁이 제목이다")
    void retryKeepsUnknown() {
        UUID room = UUID.randomUUID();
        FinishedItems items = retries(room, true);
        SettledWorkLog unknown = write(room, 10L, 10, WorkLogResult.UNKNOWN);
        SettledWorkLog retry = write(room, 11L, 20, WorkLogResult.DONE);

        assertThat(items.build(List.of(), List.of(), List.of(), List.of(unknown, retry))).singleElement().satisfies(item -> {
            assertThat(item.state()).isEqualTo(FinishedStateView.UNKNOWN);
            assertThat(item.title()).isEqualTo("메일 제목 확인해 줘");
            assertThat(item.detail().lines()).extracting(FinishedLine::state)
                .containsExactly(FinishedStateView.UNKNOWN, FinishedStateView.DONE);
        });
    }


    @Test
    @DisplayName("같은 부탁의 재시도가 성공해도 다른 대상이나 성공 수보다 많은 옛 실패는 실패 상태에 남는다")
    void retryKeepsUncoveredFailures() {
        UUID room = UUID.randomUUID();
        FinishedItems items = retries(room, true);
        SettledWorkLog other = new SettledWorkLog(UUID.randomUUID(), 10L, room, WorkLogKind.BROWSER, "another.example.com",
            "another.example.com에서 누르기를 했다", "click:10", WorkLogResult.FAILED, FROM.plusSeconds(10));
        SettledWorkLog first = write(room, 10L, 11, WorkLogResult.FAILED);
        SettledWorkLog repeated = write(room, 10L, 12, WorkLogResult.FAILED);
        SettledWorkLog retry = write(room, 11L, 20, WorkLogResult.DONE);

        assertThat(items.build(List.of(), List.of(), List.of(), List.of(other, retry))).singleElement()
            .satisfies(item -> {
                assertThat(item.state()).isEqualTo(FinishedStateView.FAILED);
                assertThat(item.title()).isEqualTo("메일 제목 확인해 줘");
            });
        assertThat(items.build(List.of(), List.of(), List.of(), List.of(first, repeated, retry))).singleElement()
            .satisfies(item -> {
                assertThat(item.state()).isEqualTo(FinishedStateView.FAILED);
                assertThat(item.detail().lines()).extracting(FinishedLine::state)
                    .containsExactly(FinishedStateView.FAILED, FinishedStateView.FAILED, FinishedStateView.DONE);
            });
    }


    @Test
    @DisplayName("같은 사이트의 서로 다른 화면 동작이나 같은 서비스의 별개 기록 수정 성공으로 앞 실패를 덮지 않는다")
    void retryCannotProveSameEffectFromSummary() {
        UUID room = UUID.randomUUID();
        FinishedItems items = retries(room, true);
        for (WorkLogKind kind : List.of(WorkLogKind.BROWSER, WorkLogKind.WRITE, WorkLogKind.SEND)) {
            // 같은 서비스에서 다른 항목 A와 B를 처리했다. 작업 기록의 요약에는 항목 번호가 없다.
            SettledWorkLog failed = new SettledWorkLog(UUID.randomUUID(), 10L, room, kind, "대상 서비스", "대상 서비스에서 항목을 처리했다",
                "synthetic-A:" + kind, WorkLogResult.FAILED, FROM.plusSeconds(10));
            SettledWorkLog done = new SettledWorkLog(UUID.randomUUID(), 11L, room, kind, "대상 서비스", "대상 서비스에서 항목을 처리했다",
                "synthetic-B:" + kind, WorkLogResult.DONE, FROM.plusSeconds(20));

            assertThat(items.build(List.of(), List.of(), List.of(), List.of(failed, done))).singleElement().satisfies(item -> {
                assertThat(item.state()).isEqualTo(FinishedStateView.FAILED);
                assertThat(item.title()).isEqualTo("메일 제목 확인해 줘");
                assertThat(item.chat().executionId()).isEqualTo(11L);
                assertThat(item.detail().lines()).extracting(FinishedLine::state)
                    .containsExactly(FinishedStateView.FAILED, FinishedStateView.DONE);
            });
        }
    }


    @Test
    @DisplayName("같은 부탁의 모든 쓰기와 최신 답이 성공했으면 끝남으로 보이고 모든 시도를 안 줄에 남긴다")
    void retryKeepsSuccessWhenAllWritesDone() {
        UUID room = UUID.randomUUID();
        FinishedItems items = retries(room, true);
        SettledWorkLog first = write(room, 10L, 10, WorkLogResult.DONE);
        SettledWorkLog retry = write(room, 11L, 20, WorkLogResult.DONE);

        assertThat(items.build(List.of(), List.of(), List.of(), List.of(first, retry))).singleElement().satisfies(item -> {
            assertThat(item.state()).isEqualTo(FinishedStateView.DONE);
            assertThat(item.title()).isEqualTo("메일을 확인했어요.");
            assertThat(item.chat().executionId()).isEqualTo(11L);
            assertThat(item.detail().lines()).extracting(FinishedLine::state)
                .containsExactly(FinishedStateView.DONE, FinishedStateView.DONE);
        });
    }


    @Test
    @DisplayName("앞 시도의 결과가 늦게 차도 최신 시도의 대화로 가고 실패는 보존한다. 모든 기록이 끝남이어도 성공 답이 없으면 결과 모름이다")
    void latestAttemptNotLatestReceipt() {
        UUID room = UUID.randomUUID();
        SettledWorkLog late = write(room, 10L, 30, WorkLogResult.FAILED);
        SettledWorkLog retry = write(room, 11L, 20, WorkLogResult.DONE);

        assertThat(retries(room, true).build(List.of(), List.of(), List.of(), List.of(late, retry))).singleElement().satisfies(item -> {
            assertThat(item.finishedAt()).isEqualTo(late.resultAt());
            assertThat(item.state()).isEqualTo(FinishedStateView.FAILED);
            assertThat(item.title()).isEqualTo("메일 제목 확인해 줘");
            assertThat(item.chat().executionId()).isEqualTo(11L);
            assertThat(item.detail().lines()).extracting(FinishedLine::state)
                .containsExactly(FinishedStateView.DONE, FinishedStateView.FAILED);
        });
        SettledWorkLog earlierDone = write(room, 10L, 10, WorkLogResult.DONE);
        assertThat(retries(room, false).build(List.of(), List.of(), List.of(), List.of(earlierDone, retry))).singleElement()
            .satisfies(item -> assertThat(item.state()).isEqualTo(FinishedStateView.UNKNOWN));
    }


    private static FinishedItems retries(UUID room, boolean succeeded) {
        ConversationFact fact = new ConversationFact(ROOM, room, ConversationPurpose.ROOM, false);
        String ask = "메일 제목 확인해 줘";
        return new FinishedItems(ZoneId.of("Asia/Seoul"), FROM, FROM.plusSeconds(7 * 86400), Map.of(10L, 10L, 11L, 11L),
            Set.of(10L, 11L), Map.of(ROOM, fact), Map.of(room, fact), Map.of(), Map.of(),
            Map.of(10L, new WriteTurn(null, ask, 1L, false), 11L, new WriteTurn(succeeded ? "메일을 확인했어요." : null, ask, 1L, succeeded)));
    }


    private static SettledWorkLog write(UUID room, long execution, long second, WorkLogResult result) {
        return new SettledWorkLog(UUID.randomUUID(), execution, room, WorkLogKind.BROWSER, "example.com", "example.com에서 누르기를 했다",
            "click:" + second, result, FROM.plusSeconds(second));
    }


    private static FinishedApproval draft(ActionStatus status, Instant executedAt) {
        return new FinishedApproval(executedAt.toEpochMilli(), UUID.randomUUID(), ANSWER, ROOM, "naver-blog", "네이버 블로그", "save_draft",
            "원고 저장", ToolRisk.WRITE, status, null, executedAt, true, null);
    }
}
