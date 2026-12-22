package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.ResultItem;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.NotificationRepository;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.TaskDispatcher;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 아침 브리핑이 어제 멈춘 일을 입력에 넣고 답 맨 앞에 두며, 짚은 일은 다음 날 다시 넣지 않는다(resume-yesterday 스펙 REQ1, REQ3, REQ4, REQ5).
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class BriefingResumeRunTest extends BriefingResumeTestSupport {

    /** Asia/Seoul 2026-11-02 15:00 이다. */
    private static final Instant YESTERDAY = Instant.parse("2026-11-02T06:00:00Z");
    private static final Duration DAY = Duration.ofDays(1);

    @Autowired
    NotificationRepository notifications;

    @Autowired
    TaskDispatcher dispatcher;


    @Test
    @DisplayName("어제 로그인 넘기기에서 멈춘 일이 입력에 들고 모델이 빠뜨려도 답의 첫 항목이며, 짚은 일은 다음 날 입력에 없고 8일 된 일은 들지 않는다")
    void briefsYesterdayStopOnce() throws InterruptedException {
        UUID login = loginStop("두유 주문해 줘\n저번 거랑 같은 걸로", YESTERDAY);
        loginStop("오래된 일", SEVEN.minus(Duration.ofDays(8)));
        answerWith("좋은 아침이에요. 오늘은 일정이 없어요.");

        TaskRun first = fire(SEVEN);

        assertThat(first.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(stub().received().getLast().input())
            .contains("멈춘 일", "- r1 | 이름 후보: 두유 주문해 줘", "멈춘 자리: naver-shopping 로그인", "멈춘 때: 2026-11-02 15:00")
            .doesNotContain("오래된 일", "- r2 |");
        assertThat(firstItem(latestAnswer()).attributes()).containsEntry("resume", "r1");
        ResumeItems recorded = checks.findById(first.proactiveCheckId()).orElseThrow().resumeItems();
        assertThat(recorded.keys()).containsExactly("action:" + login);

        fire(SEVEN.plus(DAY));

        assertThat(stub().received().getLast().input()).doesNotContain("- r1 |");
    }


    @Test
    @DisplayName("[SILENT] 로 답해도 멈춘 일 줄이 든 답이 남는다")
    void silentStillLeavesStop() throws InterruptedException {
        loginStop("두유 주문해 줘", YESTERDAY);
        answerWith("[SILENT]");

        fire(SEVEN);

        assertThat(firstItem(latestAnswer()).attributes()).containsEntry("resume", "r1");
    }


    @Test
    @DisplayName("Hermes가 실패한 날 답하지 않은 선택 카드는 다음 날 브리핑 입력에 다시 들어간다")
    void failedDayKeepsStop() throws InterruptedException {
        // 로그인 대기는 두 브리핑 사이에 만료될 수 있어 답하지 않은 선택 카드로 확인한다.
        askStop("장 볼 곳 골라 줘", YESTERDAY);
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        fire(SEVEN);
        answerWith("좋은 아침이에요.");
        fire(SEVEN.plus(DAY));

        assertThat(stub().received().getLast().input()).contains("- r1 | 이름 후보: 장 볼 곳 골라 줘", "멈춘 자리: 가게");
    }


    @Test
    @DisplayName("연결한 서비스의 브리핑을 모두 꺼도 멈춘 일이 있으면 그 서비스를 보지 않는 서비스로 적고 멈춘 일을 짚는다")
    void keepsExcludedWithStopsOnly() throws InterruptedException {
        briefings.updateConnector(user.id(), CONNECTOR, false);
        askStop("장 볼 곳 골라 줘", YESTERDAY);
        answerWith("좋은 아침이에요.");

        fire(SEVEN);

        assertThat(stub().received().getLast().input()).contains("- r1 | 이름 후보: 장 볼 곳 골라 줘", "브리핑에서 보지 않는 서비스: 메모");
    }


    @Test
    @DisplayName("연결과 맡길 에이전트가 없어도 선택 카드에서 멈춘 일이 있으면 답 하나와 MORNING_BRIEFING 알림 하나를 남긴다")
    void briefsWithoutConnections() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        askStop("장 볼 곳 골라 줘", YESTERDAY);
        answerWith("좋은 아침이에요.");

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(stub().received().getLast().input()).contains("- r1 | 이름 후보: 장 볼 곳 골라 줘", "멈춘 자리: 가게");
        assertThat(firstItem(latestAnswer()).attributes()).containsEntry("resume", "r1");
        assertThat(notifications.findAll())
            .filteredOn(notification -> notification.userId().equals(user.id()))
            .singleElement()
            .satisfies(notification -> assertThat(notification.kind()).isEqualTo(NotificationKind.MORNING_BRIEFING));
    }


    @Test
    @DisplayName("브리핑을 끈 날 7시에는 아무것도 돌지 않고, 다시 켠 다음 날 그사이 멈춘 일이 입력에 있다")
    void stopWhileOffAppearsAfterReenable() throws InterruptedException {
        clock.set(SEVEN.minus(Duration.ofHours(1)));
        briefings.update(user, false, "07:00");
        loginStop("두유 주문해 줘", YESTERDAY);
        answerWith("좋은 아침이에요.");

        tick(SEVEN);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task_run WHERE owner_user_id = ?", Long.class, user.id())).isZero();
        assertThat(stub().received()).isEmpty();

        clock.set(SEVEN.plus(Duration.ofHours(1)));
        briefings.update(user, true, "07:00");
        tick(SEVEN.plus(DAY));

        assertThat(stub().received()).isNotEmpty();
        assertThat(stub().received().getLast().input()).contains("- r1 | 이름 후보: 두유 주문해 줘", "멈춘 때: 2026-11-02 15:00");
    }


    /** 그 시각에 발화기와 시작 단계를 돌리고 끝나기를 기다린다. */
    private void tick(Instant at) throws InterruptedException {
        clock.set(at);
        dispatcher.tick(at);
        awaitIdle();
        dispatcher.tick(at.plusSeconds(1));
    }


    private ChatMessage latestAnswer() {
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id());
        return history.stream().filter(message -> message.role() == MessageRole.ASSISTANT).reduce((first, second) -> second).orElseThrow();
    }


    private static ResultItem firstItem(ChatMessage answer) {
        return AnswerBlocks.blocks(answer.content()).stream()
            .filter(block -> block.kind() == Kind.RESULT)
            .findFirst()
            .orElseThrow()
            .result()
            .items()
            .getFirst();
    }
}
