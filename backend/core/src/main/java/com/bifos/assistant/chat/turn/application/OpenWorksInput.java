package com.bifos.assistant.chat.turn.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.OPEN_WORKS;

import java.util.Optional;
import java.util.function.BiConsumer;
import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.WaitingNotice;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 기능이 켜진 사용자의 대화 turn 입력 앞에 이 대화의 끝나지 않은 맡긴 일 목록을 넣는다(docs/features/chat/mid-turn-message/design.md 의 「맡긴 일 구역」,
 * 스펙 DECISION23).
 *
 * <p>지금 지침 끝에 넣는 "카드에서 답을 기다리는 질문" 구역({@link WaitingAsksInstructions})을 이 구역 하나로 넓힌다. 같은 맡긴 일이 두 구역에 들어가면 비서가
 * 어느 쪽을 따를지 헷갈린다. turn 마다 바뀌는 글이라 지침이 아니라 질문 앞에 둔다. 지침에 두면 대화 기록 전체가 prompt cache 를 벗어난다. 목록과 질문은 맡은
 * 에이전트와 모델이 쓴 글이라 감싼다. 먼저 살펴보기는 받지 않는다. 읽기에 실패하면 구역을 빼고 경고 로그만 남긴다. 기능이 꺼져 있으면 지금 구역 그대로다. 글은
 * {@code open-works} 지시문이 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class OpenWorksInput {

    /** 사용자 메시지 앞에 붙이는 머리다. {@code MentionInputs} 의 머리와 같은 글이다. */
    private static final String USER_MESSAGE_LABEL = MentionInputs.USER_MESSAGE_LABEL;

    private final MidTurnSwitch midTurn;
    private final ObjectProvider<OpenWorksSource> works;
    private final WaitingAsksSource asks;
    private final ObjectProvider<WaitingConnectionsSource> connections;
    private final ExecutionQuestions questions;


    /** 이 사용자의 turn 은 지침 끝의 기다리는 질문 구역 대신 이 구역을 받는다. */
    boolean replacesWaitingAsks(CurrentUser user) {
        return midTurn.enabledFor(user.id());
    }


    /** 대화방 요약과 맡김 단락 앞에 맡긴 일 구역을 둔다. 뒤에 붙일 단락이 없으면 사용자 메시지 머리를 붙인다. 넣을 것이 없으면 그대로다. */
    String prependTo(String lead, CurrentUser user, Long conversationId, TurnIntent intent, InstructionSet set) {
        if (intent instanceof TurnIntent.ProactiveCheck || !replacesWaitingAsks(user)) {
            return lead;
        }
        String section;
        try {
            OpenWorksSource source = works.getIfAvailable();
            List<OpenWork> open = source == null ? List.of() : source.openWorks(user, conversationId, null);
            section = section(set, open, asks.waiting(user.id(), conversationId));
        } catch (RuntimeException ex) {
            log.warn("open works skipped conversationId={} reason={}", conversationId, ex.getClass().getSimpleName());
            return lead;
        }
        if (section == null) {
            return lead;
        }
        return section + "\n\n" + (lead.isEmpty() ? USER_MESSAGE_LABEL : lead);
    }


    /**
     * 연결 준비를 기다리던 일이 있는 대화에서 사용자가 직접 쓴 글에 답할 때 비서에게 알릴 글이다. 답하지 못한 글의 다시 시도도 같다. 서버가 대신 남긴 글이나 카드 단추의 글에는
     * 알리지 않는다. 맡긴 일 구역과 달리 기능 스위치를 보지 않는다. 읽지 못하면 비어 있고 기다림은 그대로 남는다.
     */
    Optional<WaitingNotice> waitingConnections(CurrentUser user, Long conversationId, String text, TurnIntent intent) {
        if (!typed(intent, text)) {
            return Optional.empty();
        }
        try {
            WaitingConnectionsSource source = connections.getIfAvailable();
            return source == null ? Optional.empty() : source.notice(user, conversationId);
        } catch (RuntimeException ex) {
            log.warn("waiting connections skipped conversationId={} reason={}", conversationId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 알릴 글을 다른 단락 앞에 둔다. 뒤에 붙일 단락이 없으면 사용자 메시지 머리를 붙인다. */
    static String prepend(Optional<WaitingNotice> notice, String lead) {
        return notice.map(waiting -> waiting.text() + "\n\n" + (lead.isEmpty() ? USER_MESSAGE_LABEL : lead)).orElse(lead);
    }


    /** Hermes 가 알림이 든 입력을 받았다. 이 답을 늦게 멈춘 글을 {@link ContinuedRuns#stoppedLate} 가 알아보게 적어 둔다. 도는 답을 막지 않게 오류는 로그만 남긴다. */
    void told(Optional<WaitingNotice> notice, Long executionId) {
        quietly(notice, (source, waiting) -> source.told(waiting, executionId));
        try {
            notice.ifPresent(waiting -> questions.toldWaiting(executionId));
        } catch (RuntimeException ex) {
            log.warn("told waiting not recorded executionId={} reason={}", executionId, ex.getClass().getSimpleName());
        }
    }


    /** 알림을 받은 답이 실패했다. 원래 실패를 가리지 않게 오류는 로그만 남긴다. */
    void failedAfterTold(Optional<WaitingNotice> notice) {
        quietly(notice, WaitingConnectionsSource::failedAfterTold);
    }


    /** 알림을 받은 답이 끝났다. 저장한 답을 실패로 만들지 않게 오류는 로그만 남긴다. */
    void finished(Optional<WaitingNotice> notice, Long executionId, boolean answered) {
        quietly(notice, (source, waiting) -> source.finished(executionId, answered));
    }


    private void quietly(Optional<WaitingNotice> notice, BiConsumer<WaitingConnectionsSource, WaitingNotice> action) {
        try {
            notice.ifPresent(waiting -> action.accept(connections.getObject(), waiting));
        } catch (RuntimeException ex) {
            log.warn("waiting connections not updated reason={}", ex.getClass().getSimpleName());
        }
    }


    /** 이 turn 이 답하는 글에 사용자가 직접 쓴 글이 있는가. 먼저 저장해 둔 질문은 상품 고르기 카드가 대신 남긴 글이다. */
    private static boolean typed(TurnIntent intent, String text) {
        if (intent instanceof TurnIntent.RetryQuestion retry) {
            return retry.question() != null && !retry.question().typed().isEmpty();
        }
        if (!(intent instanceof TurnIntent.Fresh fresh) || fresh.savedQuestionId() != null) {
            return false;
        }
        if (!fresh.carriedMessageIds().isEmpty()) {
            return true;
        }
        String asked = fresh.questionText() != null ? fresh.questionText() : text;
        return asked != null && !asked.isBlank() && (fresh.parts() == null || fresh.parts().typed(asked).stream().anyMatch(part -> !part.isBlank()));
    }


    /** 카드마다 열쇠, 제목, 상태 한 줄과 하위 작업 줄, 그 일 카드에서 답을 기다리는 질문이다. 맡긴 일도 질문도 없으면 null 이다. */
    static String section(InstructionSet set, List<OpenWork> open, List<WaitingAsk> waiting) {
        if (open.isEmpty() && waiting.isEmpty()) {
            return null;
        }
        StringBuilder list = new StringBuilder();
        for (OpenWork work : open) {
            list.append("- 카드 ").append(work.key()).append(" / ").append(work.title() == null ? "제목 없음" : work.title())
                .append(" / ").append(work.state()).append('\n');
            work.lines().forEach(line -> list.append("  - ").append(line.name()).append(" / ").append(line.state()).append('\n'));
        }
        for (WaitingAsk ask : waiting) {
            list.append("- 질문 work_id ").append(ask.workId()).append(", ask_id ").append(ask.askId()).append(" / ").append(ask.lineName()).append(" / ").append(ask.agentName()).append('\n');
            for (WaitingAsk.Question question : ask.questions()) {
                list.append("  - ").append(question.line()).append('\n');
            }
        }
        return OPEN_WORKS.heading() + "\n\n" + set.part(OPEN_WORKS, "rules", Map.of("purchase", WaitingAsksInstructions.PURCHASE_CHANGE)) + "\n\n"
            + ExternalData.wrap(list.toString().stripTrailing());
    }
}
