package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.taskcatalog.application.dto.BasisState;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Ask;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.RepeatTask;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Repeats;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.RestingCard;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.SuggestionBlock;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 지난 부탁과, 되풀이한 부탁의 예약 카드를 고를 재료를 모은다(docs/features/proactive/custom-suggestion/design.md 의 「입력」,
 * docs/features/proactive/repeat-schedule/design.md 의 「입력」, 「쉬는 기간」).
 *
 * <p>지난 부탁은 늘 준다. 반복 예약 작업과 쉬는 예약 제안은 함께 주거나 함께 뺀다. 사실이 빠진 채 고르면 이미 예약했거나 거절한 일을 권할 수 있다. 같은 부탁인지와 예약할 일인지는
 * 모델이 정하고 여기서는 글을 견주지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RepeatAskFacts {

    /** 부탁을 세는 기간이자 거절한 예약 카드가 쉬는 기간이다(스펙 DECISION2, DECISION16). */
    static final Duration WINDOW = Duration.ofDays(30);
    static final int ASKS_MAX = SuggestionBlock.ASKS_MAX;
    static final int ASK_TEXT_MAX = 80;

    private final ChatMessageRepository messages;
    private final TaskService tasks;
    private final TaskProperties taskProperties;
    private final TaskSuggestResults results;


    /** 본인이 최근 30일에 보낸 부탁이다. 예약 카드를 고르지 않는 날에도 준다. 읽지 못하면 읽지 못한 것으로 남긴다. */
    Facts<Ask> asks(CurrentUser user, Instant now) {
        try {
            return Facts.of(asks(user.id(), now));
        } catch (RuntimeException ex) {
            log.warn("비서 제안 입력의 지난 부탁 구역을 읽지 못했다 userId={} kind={}", user.id(), ex.getClass().getSimpleName());
            return Facts.unread();
        }
    }


    /**
     * 예약 카드의 재료다. 부탁을 읽지 못했거나 3개보다 적거나, 예약 작업 자리가 없거나, 하나라도 읽지 못하면 {@link Repeats#NONE} 이다.
     *
     * @param asks {@link #asks(CurrentUser, Instant)} 가 읽은 부탁
     * @param controls 근거 해시마다 지금 제어
     */
    Repeats of(CurrentUser user, Instant now, Facts<Ask> asks, Map<String, ReactionRecord> controls) {
        if (asks.items().size() < TaskSuggestResults.REPEAT_MIN) {
            return Repeats.NONE;
        }
        String section = "반복 예약 작업";
        try {
            List<TaskDetail> owned = tasks.list(user);
            if (owned.size() >= taskProperties.maxPerUser()) {
                return Repeats.NONE;
            }
            List<RepeatTask> scheduled = scheduled(owned, tasks.activeBriefing(user));
            section = "쉬는 예약 제안";
            return new Repeats(true, scheduled, resting(user.id(), now, controls));
        } catch (RuntimeException ex) {
            log.warn("예약 제안의 {} 구역을 읽지 못해 예약 제안을 뺀다 userId={} kind={}", section, user.id(), ex.getClass().getSimpleName());
            return Repeats.NONE;
        }
    }


    /** 최근 것부터 {@link #ASKS_MAX} 개다. 풀지 못한 메시지와 글이 없는 메시지는 뺀다. */
    private List<Ask> asks(Long userId, Instant now) {
        return messages.findAsksSince(userId, now.minus(WINDOW), PageRequest.of(0, ASKS_MAX)).stream()
            .filter(message -> !ChatMessage.UNREADABLE_CONTENT.equals(message.content()))
            .map(message -> new Ask(message.id(), message.createdAt(), brief(message.content())))
            .filter(ask -> !ask.text().isEmpty())
            .toList();
    }


    /** 한 줄로 줄이고 {@link #ASK_TEXT_MAX} 자에서 자른다. 비서의 제안으로 시작한 글은 근거에 밀려 부탁이 잘리지 않게 목표 글부터 쓴다. */
    static String brief(String content) {
        String line = SuggestionStartText.withoutHead(content.strip()).replaceAll("\\s+", " ");
        return line.codePointCount(0, line.length()) <= ASK_TEXT_MAX ? line : line.substring(0, line.offsetByCodePoints(0, ASK_TEXT_MAX));
    }


    /** 켜진 아침 브리핑도 이미 예약된 일로 넣는다. 한 번만 도는 예약과 종료일이 지난 예약은 뺀다. 제목을 풀지 못한 작업이 있으면 이미 예약된 일인지 알 수 없어 실패다. */
    private static List<RepeatTask> scheduled(List<TaskDetail> owned, Optional<Task> briefing) {
        List<Task> repeating = Stream.concat(owned.stream().filter(detail -> !detail.ended()).map(TaskDetail::task), briefing.stream())
            .filter(task -> task.type() == TriggerType.CRON).toList();
        if (repeating.stream().anyMatch(task -> Task.UNREADABLE_CONTENT.equals(task.title()))) {
            throw new IllegalStateException("a scheduled task title is unreadable");
        }
        return repeating.stream().map(task -> new RepeatTask(task.title(), task.cronExpr(), task.state() == TaskState.PAUSED)).toList();
    }


    /**
     * 숨긴 지 30일이 지나지 않은 예약 카드다. 시작한 카드는 만든 예약 작업이 보여 넣지 않는다. 카드가 있다고 적은 줄에서 카드를 읽지 못하면 거절한 제안을 놓칠 수 있어
     * 실패다.
     */
    private List<RestingCard> resting(Long userId, Instant now, Map<String, ReactionRecord> controls) {
        Map<String, RestingCard> resting = new LinkedHashMap<>();
        for (ProactiveCheck check : results.since(userId, now.minus(TaskSuggestResults.REPEAT_LOOKBACK))) {
            if (check.outcome() != CheckOutcome.FINDINGS) {
                continue;
            }
            List<SuggestedCard> cards = results.cardsOf(check);
            if (cards.isEmpty()) {
                throw new IllegalStateException("past suggestion cards are unreadable");
            }
            for (SuggestedCard card : cards) {
                ReactionRecord control = controls.get(card.id());
                if (card.repeat() && CatalogBasisLedger.state(control) == BasisState.HIDDEN && control.occurredAt().plus(WINDOW).isAfter(now)) {
                    resting.put(card.id(), new RestingCard(card.title(), control.occurredAt().plus(WINDOW)));
                }
            }
        }
        return List.copyOf(resting.values());
    }
}
