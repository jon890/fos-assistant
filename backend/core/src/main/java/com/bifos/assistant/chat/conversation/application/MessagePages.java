package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.application.dto.MessageSlice;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 기록을 단위 30개씩 고른다(chat-paging 설계 「인터페이스와 데이터」, ADR-20261201 / message-pages).
 *
 * <p>단위는 다른 줄이 대신하지 않은 줄이다. 버전 사슬의 마지막 버전, 알림 줄, steer 말풍선이 각각 하나다. 단위가 대신한 앞 버전은 같은 결과에
 * 담고 세지 않는다. 앞쪽으로 읽은 결과의 맨 앞 단위가 묶음 중간이면 그 묶음의 시작 줄까지 더 담고 세지 않는다(설계 DECISION5). 그래서 앞쪽으로 읽은
 * 범위는 질문 없는 답으로 시작하지 않는다.
 *
 * <p>대화 주인 확인은 부르는 쪽이 마친 번호로 부른다.
 */
@Component
@RequiredArgsConstructor
public class MessagePages {

    /** 한 번에 고르는 단위 수다. */
    public static final int SIZE = 30;

    /** {@code around} 가 그 단위 앞에 고르는 단위 수다. 그 단위와 뒤로 나머지를 고른다. */
    static final int AROUND_OLDER = 15;

    /** 시작 줄을 찾을 때 한 번에 더 읽는 단위 수다. 보통 한두 줄 안에 찾는다. */
    private static final int START_BATCH = 10;

    /** 버전 사슬을 따라가는 상한이다. 과거 다시 생성은 마지막 답에서만 가능했으므로 실제 사슬은 이보다 훨씬 짧다. */
    private static final int CHAIN_LIMIT = 1000;

    private final ChatMessageRepository messages;


    /**
     * 커서가 가리키는 범위를 읽는다.
     *
     * @throws ApiException {@code MESSAGE_NOT_FOUND} 커서 번호가 그 대화의 메시지가 아니거나 그 실행의 답 줄이 그 대화에 없을 때
     */
    @Transactional(readOnly = true)
    public MessageSlice read(Long conversationId, MessageCursor cursor) {
        return switch (cursor.kind()) {
            case ALL -> new MessageSlice(messages.findByConversationIdOrderByIdAsc(conversationId), false, false);
            case LATEST -> older(conversationId, Long.MAX_VALUE);
            case BEFORE -> older(conversationId, require(conversationId, cursor.id()).id());
            case AFTER -> newer(conversationId, require(conversationId, cursor.id()).id());
            case AROUND -> around(conversationId, lastVersion(conversationId, require(conversationId, cursor.id())));
            case AROUND_EXECUTION -> around(conversationId, lastVersion(conversationId, answerOf(conversationId, cursor.id())));
        };
    }


    /** 그 대화의 그 번호 줄들이다. 범위 밖 답장 원문의 상자를 만들 때 쓴다. 다른 대화의 번호는 빠진다. */
    @Transactional(readOnly = true)
    public List<ChatMessage> byIds(Long conversationId, Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : messages.findByConversationIdAndIdIn(conversationId, ids);
    }


    private MessageSlice older(Long conversationId, Long before) {
        List<ChatMessage> units = new ArrayList<>(messages.findUnitsBefore(conversationId, before, PageRequest.ofSize(SIZE)).reversed());
        if (units.isEmpty()) {
            return new MessageSlice(List.of(), false, before != Long.MAX_VALUE && hasUnitAfter(conversationId, before - 1));
        }
        return finish(conversationId, withStart(conversationId, units), hasUnitAfter(conversationId, units.getLast().id()));
    }


    /** 뒤로 읽은 결과는 받은 범위의 바로 뒤에 붙으므로 시작 줄을 더 찾지 않는다. */
    private MessageSlice newer(Long conversationId, Long after) {
        List<ChatMessage> units = messages.findUnitsAfter(conversationId, after, PageRequest.ofSize(SIZE + 1));
        boolean hasNewer = units.size() > SIZE;
        List<ChatMessage> picked = hasNewer ? units.subList(0, SIZE) : units;
        if (picked.isEmpty()) {
            return new MessageSlice(List.of(), hasUnitBefore(conversationId, after + 1), false);
        }
        return finish(conversationId, picked, hasNewer);
    }


    /** 그 단위와 앞 15개, 뒤 14개다. */
    private MessageSlice around(Long conversationId, ChatMessage anchor) {
        List<ChatMessage> units = new ArrayList<>(
            messages.findUnitsBefore(conversationId, anchor.id(), PageRequest.ofSize(AROUND_OLDER)).reversed());
        int newerSize = SIZE - AROUND_OLDER;
        List<ChatMessage> from = messages.findUnitsAfter(conversationId, anchor.id() - 1, PageRequest.ofSize(newerSize + 1));
        boolean hasNewer = from.size() > newerSize;
        units.addAll(hasNewer ? from.subList(0, newerSize) : from);
        return finish(conversationId, withStart(conversationId, units), hasNewer);
    }


    private MessageSlice finish(Long conversationId, List<ChatMessage> units, boolean hasNewer) {
        return new MessageSlice(
            withVersions(conversationId, units), hasUnitBefore(conversationId, units.getFirst().id()), hasNewer);
    }


    /**
     * 맨 앞 단위가 시작 줄이 아니면 시작 줄이 나올 때까지 앞 단위를 더 담는다. 찾은 시작 줄이 사용자 줄이고 바로 앞 단위가 끼어들지 않은
     * {@code SYSTEM} 줄이면 그 줄도 담는다. 예약 작업의 묶음(시작 알림 줄, 지시, 답)이 시작 알림 줄부터 오게 하려는 것이다. 서버는 그 문구를
     * 알아보지 않고 모양으로 정한다(설계 「경계 묶음의 시작 줄」).
     */
    private List<ChatMessage> withStart(Long conversationId, List<ChatMessage> units) {
        List<ChatMessage> extra = new ArrayList<>();
        ChatMessage first = units.getFirst();
        while (!isStart(first)) {
            List<ChatMessage> batch = messages.findUnitsBefore(conversationId, first.id(), PageRequest.ofSize(START_BATCH));
            if (batch.isEmpty()) {
                break;
            }
            for (ChatMessage unit : batch) {
                extra.add(unit);
                first = unit;
                if (isStart(unit)) {
                    break;
                }
            }
        }
        if (first.role() == MessageRole.USER && isStart(first)) {
            messages.findUnitsBefore(conversationId, first.id(), PageRequest.ofSize(1)).stream()
                .filter(previous -> previous.role() == MessageRole.SYSTEM && isStart(previous))
                .forEach(extra::add);
        }
        if (extra.isEmpty()) {
            return units;
        }
        List<ChatMessage> all = new ArrayList<>(extra.reversed());
        all.addAll(units);
        return all;
    }


    /** 묶음을 여는 줄인가. steer 가 아닌 사용자 줄이나 끼어들지 않은 {@code SYSTEM} 줄이다. */
    static boolean isStart(ChatMessage message) {
        return switch (message.role()) {
            case USER -> message.steerState() == null;
            case SYSTEM -> !RoomLines.interjected(message);
            default -> false;
        };
    }


    /** 단위가 대신한 앞 버전을 단계마다 한 번에 읽어 담고 번호 오름차순으로 낸다. */
    private List<ChatMessage> withVersions(Long conversationId, List<ChatMessage> units) {
        List<ChatMessage> all = new ArrayList<>(units);
        Set<Long> seen = new HashSet<>();
        units.forEach(unit -> seen.add(unit.id()));
        List<Long> next = replacedOf(units, seen);
        for (int step = 0; !next.isEmpty() && step < CHAIN_LIMIT; step++) {
            List<ChatMessage> found = messages.findByConversationIdAndIdIn(conversationId, next);
            found.forEach(message -> seen.add(message.id()));
            all.addAll(found);
            next = replacedOf(found, seen);
        }
        all.sort(Comparator.comparing(ChatMessage::id));
        return all;
    }


    private static List<Long> replacedOf(List<ChatMessage> rows, Set<Long> seen) {
        return rows.stream()
            .map(ChatMessage::replacesMessageId)
            .filter(Objects::nonNull)
            .filter(id -> !seen.contains(id))
            .distinct()
            .toList();
    }


    /** 앞 버전 줄이면 사슬의 마지막 버전을 낸다. */
    private ChatMessage lastVersion(Long conversationId, ChatMessage message) {
        ChatMessage last = message;
        for (int step = 0; step < CHAIN_LIMIT; step++) {
            Optional<ChatMessage> next = messages.findFirstByConversationIdAndReplacesMessageId(conversationId, last.id());
            if (next.isEmpty()) {
                return last;
            }
            last = next.get();
        }
        return last;
    }


    private ChatMessage require(Long conversationId, Long messageId) {
        return messages.findById(messageId)
            .filter(message -> conversationId.equals(message.conversationId()))
            .orElseThrow(MessagePages::notFound);
    }


    /** 그 실행의 답이다. 답이 없으면 그 실행이 남긴 결과 메시지(지켜보기)다. */
    private ChatMessage answerOf(Long conversationId, Long executionId) {
        return messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(conversationId, executionId, MessageRole.ASSISTANT)
            .or(() -> messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(conversationId, executionId, MessageRole.SYSTEM))
            .orElseThrow(MessagePages::notFound);
    }


    private boolean hasUnitBefore(Long conversationId, Long before) {
        return !messages.findUnitsBefore(conversationId, before, PageRequest.ofSize(1)).isEmpty();
    }


    private boolean hasUnitAfter(Long conversationId, Long after) {
        return !messages.findUnitsAfter(conversationId, after, PageRequest.ofSize(1)).isEmpty();
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.MESSAGE_NOT_FOUND, "the cursor message is not in this conversation");
    }
}
