package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용자 메시지에 든 글마다 경계다({@code chat_message.sent_parts}, instant-bubble 설계). 대기 줄에서 합쳐 저장한 메시지와, 바로 보냈어도 단추가 만들었거나 서버가 남긴 글,
 * 서버가 확인한 질문 카드의 답에 있다. 입력창에서 쓴 글 하나를 바로 보낸 메시지에는 없다.
 *
 * <p>본문은 글을 {@link PendingMessages#SEPARATOR} 로 이은 것이라 길이로 다시 자를 수 있다. 글 내용은 담지 않는다. 화면이
 * 보낸 대로 말풍선을 나누고, 대기 말풍선과 행 말풍선을 대기 번호로 같은 글로 알아본다.
 *
 * <p>JSON 은 {@code {"version":1,"parts":[{"pendingId":1,"length":3,"sentAt":"ISO-8601"}]}} 이다. 글이 메시지를 가리키면 그 칸에
 * {@code replyMessageId} 가 더 있다(open-ask-cards 설계). 답 중 글 판단을 거친 글은 {@code line} 이 더 있다(mid-turn-message 설계). 앞 이미지는 모르는 칸을 버리고 읽는다. 모르는 버전이나 깨진 값은
 * 칸이 없는 것으로 읽는다. 본문이 따로 있어 오류로 올려 이력을 못 읽게 하지 않는다.
 *
 * <p>제출하지 않고 멈춘 앞 질문을 잇는 후속 요청이면 {@code parts} 옆에 {@code stoppedQuestion} 이 더 있다. 다시 시도의 실행 입력에만 쓰고 화면에는
 * 보내지 않는다. 서버가 사용자 대신 남긴 메시지면 {@code byServer} 가, 그 가운데 예약 작업의 지시면 {@code scheduled} 가 더 있다.
 *
 * @param parts 대기 줄 순서다. 비지 않는다
 * @param stoppedQuestion 이 메시지가 잇는 멈춘 앞 질문. 없으면 null 이다
 * @param byServer 예약 작업의 지시나 상품 고르기 카드의 글처럼 서버가 사용자 대신 남긴 메시지인가. 화면에는 보내지 않는다
 * @param scheduled 예약 작업의 지시인가. 사용자가 다시 시도해도 바깥 서비스를 보기만 하게 하는 데 쓴다. 화면에는 보내지 않는다
 * @param newRequest 이 메시지에 없는 사용자의 다른 말풍선과 함께 보낸 글인가. 참이면 카드 글만 있어도 새 부탁으로 본다. 화면에는 보내지 않는다
 */
public record SentParts(List<Part> parts, StoppedQuestionRef stoppedQuestion, boolean byServer, boolean scheduled, boolean newRequest) {


    static final int VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public SentParts {
        parts = List.copyOf(parts);
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("sent parts must not be empty");
        }
    }


    public SentParts(List<Part> parts, StoppedQuestionRef stoppedQuestion) {
        this(parts, stoppedQuestion, false, false, false);
    }


    public SentParts(List<Part> parts) {
        this(parts, null);
    }


    public SentParts withStoppedQuestion(StoppedQuestionRef value) {
        return new SentParts(parts, value, byServer, scheduled, newRequest);
    }


    /** 사용자의 다른 말풍선과 함께 보내는 글로 적은 새 값이다. */
    public SentParts asNewRequest() {
        return new SentParts(parts, stoppedQuestion, byServer, scheduled, true);
    }


    /**
     * 글 하나의 경계다.
     *
     * @param pendingId 그 글의 대기 번호({@link PendingMessage#id()})
     * @param length 그 글의 UTF-16 길이({@code String.length()})
     * @param sentAt 서버가 그 글을 받은 시각
     * @param replyMessageId 그 글이 가리킨 메시지 번호. 지난 선택 카드에 한 답이면 그 카드가 든 답이다. 아니면 null 이다
     * @param resume 아침 브리핑의 [이어 하기] 로 보낸 글이면 그 브리핑 답과 항목이다. 아니면 null 이다(resume-yesterday 설계)
     * @param line 답 중 글 판단을 거쳐 이 차례로 온 글의 한 줄이다. {@code CARRIED_OVER} 나 {@code STOPPED}, 아니면 null 이다(mid-turn-message 설계
     * 「다음 차례의 질문 행 조각」)
     * @param card 카드 단추가 만든 이어 가기 글이면 참, 아니면 null 이다. 지금은 새로 만들지 않고 이미 저장한 글에만 있다. 화면이 이 조각을 그리지 않는다. 실행 입력과 저장한 본문은 다른 글과 같다
     * @param button 제안의 「시작하기」 나 승인 카드의 「다시 시도」 처럼 단추가 대신 넣은 글이면 참, 아니면 null 이다. 화면은 다른 글처럼 그린다. 사용자가 직접 쓴 글로 세지
     * 않고, {@code originExecutionId} 를 어떻게 확인할지 정하는 데 쓴다
     * @param originExecutionId 카드 글이면 그 카드를, 승인 카드의 「다시 시도」 면 그 승인을 띄운 실행이다. 모르거나 다른 글이면 null 이다. 저장한 카드 글에는 화면이 보낸 값이 있어 읽는 쪽이 확인한다.
     * 카드 글은 주인과 대화를 본다. 「다시 시도」 는 다른 대화의 실행일 수 있어 주인만 본다. 번호가 있는데 저장된 실행이 없거나 남의
     * 실행이면 이어 간 답은 바깥 서비스를 보기만 한다. 번호가 없으면 카드 글은 보기만 하고, 단추 글은 새 일로 보아 쓸 수 있다. 화면에는 보내지 않는다
     * @param askMessageId 서버가 열린 질문 카드의 답으로 확인한 글이면 그 카드가 든 답의 번호, 아니면 null 이다. 답장이 아닌 답에도 있다. 화면이 그 답을 카드가 있던 부탁에 잇는다
     * @param cardAnswer 화면이 질문 카드의 답으로 보낸 글이면 참, 아니면 null 이다. 열린 카드의 답으로 확인하지 못했어도 적는다. 스킬을 글 중간에서 찾지 않는 데 쓴다. 화면도 이 값으로 스킬 표시를 붙일 자리를 찾는다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Part(long pendingId, int length, Instant sentAt, Long replyMessageId, ResumeRef resume, SteerState line, Boolean card,
        Boolean button, @JsonIgnore Long originExecutionId, Long askMessageId, Boolean cardAnswer) {

        public Part(long pendingId, int length, Instant sentAt, Long replyMessageId, ResumeRef resume, SteerState line, Boolean card, Boolean button,
            Long originExecutionId, Long askMessageId) {
            this(pendingId, length, sentAt, replyMessageId, resume, line, card, button, originExecutionId, askMessageId, null);
        }


        public Part(long pendingId, int length, Instant sentAt, Long replyMessageId, ResumeRef resume, SteerState line) {
            this(pendingId, length, sentAt, replyMessageId, resume, line, null, null, null, null);
        }


        public Part(long pendingId, int length, Instant sentAt, Long replyMessageId, ResumeRef resume) {
            this(pendingId, length, sentAt, replyMessageId, resume, null);
        }


        public Part(long pendingId, int length, Instant sentAt, Long replyMessageId) {
            this(pendingId, length, sentAt, replyMessageId, null);
        }


        public Part(long pendingId, int length, Instant sentAt) {
            this(pendingId, length, sentAt, null, null);
        }


        /** 이 글을 누가 만들었는가다. 이어 하기 참조가 있는 글은 {@link #resume} 으로 따로 안다. */
        public TextSource source() {
            return TextSource.of(card, button);
        }


        /** 사용자가 쓴 글이 아니라 단추가 대신 넣은 글인가. 할 일의 「다르게 하기」 에 적은 글은 사용자가 쓴 글이다. */
        public boolean pressed() {
            return resume != null && !resume.writtenByUser() || Boolean.TRUE.equals(card) || Boolean.TRUE.equals(button);
        }
    }


    /** 카드 글이 잇는 실행들이다. 카드를 모르는 글이나 사용자가 쓴 글이 하나라도 함께 있으면 새 부탁이라 비어 있다. */
    public Set<Long> continuedExecutionIds() {
        return !newRequest && parts.stream().allMatch(part -> Boolean.TRUE.equals(part.card()) && part.originExecutionId() != null)
            ? parts.stream().map(Part::originExecutionId).collect(Collectors.toUnmodifiableSet()) : Set.of();
    }


    /** 대기 줄을 거치지 않고 바로 보낸 글의 경계다. 대기 번호가 없어 0 이다. 사용자가 쓴 글이면 표시할 것이 없어 null 이다. */
    public static SentParts of(TextSource source, String content, Instant sentAt) {
        return source == TextSource.PERSON ? null
            : new SentParts(List.of(new Part(0L, content.length(), sentAt, null, null, null, source.card(), source.button(), null, null)));
    }


    /**
     * 대기 줄을 거치지 않고 바로 보낸 질문 카드의 답의 경계다.
     *
     * @param askMessageId 답한 카드가 든 답. 열린 카드의 답으로 확인하지 못했으면 null 이다
     * @param pointed 그 카드를 가리킨 글로도 남기는가. 카드와 이 글 사이에 다른 글이 먼저 저장됐을 때다
     */
    public static SentParts ofCardAnswer(Long askMessageId, boolean pointed, String content, Instant sentAt) {
        return new SentParts(List.of(new Part(0L, content.length(), sentAt, pointed ? askMessageId : null, null, null, null, null, null, askMessageId, true)));
    }


    /** 서버가 사용자 대신 남긴 메시지의 경계다. 화면은 지금처럼 그 글을 그린다. */
    public static SentParts ofServer(String content, Instant sentAt) {
        return new SentParts(List.of(new Part(0L, content.length(), sentAt)), null, true, false, false);
    }


    /** 예약 작업의 지시로 서버가 남긴 메시지의 경계다. */
    public static SentParts ofSchedule(String content, Instant sentAt) {
        return new SentParts(List.of(new Part(0L, content.length(), sentAt)), null, true, true, false);
    }


    /** 사용자가 직접 쓴 글이다. 단추가 대신 넣은 조각과 서버가 남긴 글은 뺀다. 그런 조각이 있는데 본문과 경계가 맞지 않으면 빈 목록이다. */
    public List<String> typed(String content) {
        if (byServer) {
            return List.of();
        }
        if (parts.stream().noneMatch(Part::pressed)) {
            return List.of(content);
        }
        List<PartReply> bubbles = bubbles(content);
        return IntStream.range(0, bubbles.size()).filter(index -> !parts.get(index).pressed()).mapToObj(index -> bubbles.get(index).text()).toList();
    }


    /** 모든 조각을 사용자가 직접 썼는가. 단추가 대신 넣은 조각이 하나라도 섞였거나 서버가 남긴 글이면 거짓이다. */
    boolean typedOnly() {
        return !byServer && parts.stream().noneMatch(Part::pressed);
    }


    /**
     * 비서가 쓴 제안의 시작 글을 뺀 본문이다. {@link #typed} 와 달리 사용자가 정해 둔 글로 시작한 조각은 남긴다. 그런 조각이 있는데 본문과 경계가 맞지 않으면 어느 글이 비서의 것인지
     * 알 수 없어 빈 글이다.
     */
    String withoutAssistantText(String content) {
        if (parts.stream().noneMatch(SentParts::writtenByAssistant)) {
            return content;
        }
        List<PartReply> bubbles = bubbles(content);
        return IntStream.range(0, bubbles.size()).filter(index -> !writtenByAssistant(parts.get(index)))
            .mapToObj(index -> bubbles.get(index).text()).collect(Collectors.joining(PendingMessages.SEPARATOR));
    }


    private static boolean writtenByAssistant(Part part) {
        return part.resume() != null && part.resume().writtenByAssistant();
    }


    /**
     * 모델이 쓴 글이 든 조각을 다른 글로 바꾼 본문이다. 지켜보기의 「이어서 하기」 에는 모델이 지은 작업 이름이, 제안의 「지금 바로 진행하기」 에는 비서가 쓴 시작 글이 들어 있어 사용자의 말로
     * 전하면 안 되는 곳에서 쓴다. 본문과 경계가 맞지 않으면 어느 글이 단추의 것인지 알 수 없어 바꿀 글만 준다.
     *
     * @param replaced 조각의 참조와 글을 받아 대신할 글을 준다. 경계가 맞지 않으면 빈 글을 받는다
     */
    public String replacingModelText(String content, BiFunction<ResumeRef, String, String> replaced) {
        if (parts.stream().noneMatch(SentParts::modelText)) {
            return content;
        }
        List<PartReply> bubbles = bubbles(content);
        return IntStream.range(0, parts.size()).filter(index -> !bubbles.isEmpty() || modelText(parts.get(index)))
            .mapToObj(index -> {
                String text = bubbles.isEmpty() ? "" : bubbles.get(index).text();
                return modelText(parts.get(index)) ? replaced.apply(parts.get(index).resume(), text) : text;
            })
            .collect(Collectors.joining(PendingMessages.SEPARATOR));
    }


    private static boolean modelText(Part part) {
        return writtenByAssistant(part) || part.resume() != null && part.resume().watch();
    }


    /** 가리킨 메시지가 있는 글과 그 글이다. */
    public record PartReply(Long replyMessageId, String text) {
    }


    /**
     * 가리킨 메시지가 있는 글마다 그 번호와 글이다. 줄 순서다.
     *
     * <p>글은 {@code content} 를 경계 길이로 자른 것이다. 본문과 경계가 맞지 않으면 글 대신 빈 글을 둔다. 번호는 실행 입력에 꼭 들어가야 한다.
     */
    public List<PartReply> replies(String content) {
        List<PartReply> replies = new ArrayList<>();
        int offset = 0;
        boolean aligned = content != null;
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            if (index > 0) {
                offset += PendingMessages.SEPARATOR.length();
            }
            String text = aligned && offset + part.length() <= content.length()
                ? content.substring(offset, offset + part.length())
                : "";
            offset += part.length();
            if (part.replyMessageId() != null) {
                replies.add(new PartReply(part.replyMessageId(), text));
            }
        }
        return replies;
    }


    /**
     * 글마다 그 글과 가리킨 번호(없으면 null)다. 화면 {@code sentBubbles} 와 같게 본문과 경계가 하나라도 맞지 않으면 빈 목록이고, 부르는
     * 쪽은 본문 하나로 본다.
     */
    public List<PartReply> bubbles(String content) {
        List<PartReply> bubbles = new ArrayList<>();
        if (content == null) {
            return List.of();
        }
        int offset = 0;
        for (int index = 0; index < parts.size(); index++) {
            Part part = parts.get(index);
            if (index > 0) {
                if (!content.startsWith(PendingMessages.SEPARATOR, offset)) {
                    return List.of();
                }
                offset += PendingMessages.SEPARATOR.length();
            }
            if (offset + part.length() > content.length()) {
                return List.of();
            }
            bubbles.add(new PartReply(part.replyMessageId(), content.substring(offset, offset + part.length())));
            offset += part.length();
        }
        return offset == content.length() ? bubbles : List.of();
    }


    /**
     * 여러 글을 합친 메시지에서 그 참조로 보낸 글이다. 글이 하나뿐이면 본문이 곧 그 글이라 비어 있다. 그 참조가 없거나 본문과 경계가 맞지 않아도 비어 있다.
     */
    public Optional<String> mergedTextOf(ResumeRef resume, String content) {
        List<PartReply> bubbles = bubbles(content);
        return bubbles.size() < 2 ? Optional.empty()
            : IntStream.range(0, bubbles.size()).filter(index -> resume.equals(parts.get(index).resume()))
                .mapToObj(index -> bubbles.get(index).text()).findFirst();
    }


    /** [이어 하기] 로 보낸 글의 브리핑 답과 항목이다. 줄 순서다. */
    public List<ResumeRef> resumes() {
        return parts.stream().map(Part::resume).filter(Objects::nonNull).toList();
    }


    public String encode() {
        List<StoredPart> stored = parts.stream()
            .map(part -> new StoredPart(part.pendingId(), part.length(), part.sentAt().toString(), part.replyMessageId(), part.resume(),
                part.line() == null ? null : part.line().name(), part.card(), part.button(), part.originExecutionId(), part.askMessageId(), part.cardAnswer()))
            .toList();
        return JSON.writeValueAsString(new Stored(VERSION, stored, stoppedQuestion, byServer ? true : null, scheduled ? true : null,
            newRequest ? true : null));
    }


    /** 저장된 값을 읽는다. 비었거나 읽지 못하면 null 이다. */
    public static SentParts decode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            Stored stored = JSON.readValue(value, Stored.class);
            if (stored == null || stored.version() == null || stored.version() != VERSION || stored.parts() == null
                || stored.parts().isEmpty() || stored.parts().stream().anyMatch(StoredPart::incomplete)) {
                return null;
            }
            return new SentParts(stored.parts().stream()
                .map(part -> new Part(part.pendingId(), part.length(), Instant.parse(part.sentAt()), part.replyMessageId(),
                    ResumeRef.readable(part.resume()), lineOf(part.line()), part.card(), part.button(), part.originExecutionId(), part.askMessageId(),
                    part.cardAnswer()))
                .toList(), StoppedQuestionRef.readable(stored.stoppedQuestion()), Boolean.TRUE.equals(stored.byServer()),
                Boolean.TRUE.equals(stored.scheduled()), Boolean.TRUE.equals(stored.newRequest()));
        } catch (JacksonException | DateTimeParseException ex) {
            return null;
        }
    }


    /** 모르는 한 줄 값은 없는 것으로 읽는다. 표시에만 쓰는 칸이다. */
    private static SteerState lineOf(String value) {
        if (value == null) {
            return null;
        }
        try {
            return SteerState.valueOf(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸려면 버전을 올린다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Stored(Integer version, List<StoredPart> parts, StoppedQuestionRef stoppedQuestion, Boolean byServer, Boolean scheduled,
        Boolean newRequest) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record StoredPart(Long pendingId, Integer length, String sentAt, Long replyMessageId, ResumeRef resume, String line, Boolean card,
        Boolean button, Long originExecutionId, Long askMessageId, Boolean cardAnswer) {

        boolean incomplete() {
            return pendingId == null || length == null || length < 0 || sentAt == null;
        }
    }
}
