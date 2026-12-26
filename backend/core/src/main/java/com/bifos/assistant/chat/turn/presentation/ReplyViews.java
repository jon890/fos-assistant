package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ReplyImageView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ReplyView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 이력의 사용자 메시지마다 답장 상자를 만든다(스펙 chat-reference REQ6, REQ13, 설계 DECISION6).
 *
 * <p>원래 메시지와 그 사진, 그림은 이력이 이미 읽은 맵에서 찾는다. 같은 대화 안에서는 메시지를 하나씩 지우는 길이 없어 원래 줄은 늘
 * 있다. 그림과 사진은 보관 기간이 지나면 지운 표시가 된다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ReplyViews {

    /** 상자 글의 줄마다 상한(글자)이다. */
    static final int LINE_LIMIT = 200;

    private static final String ASK_OPEN = "<ask>";
    private static final String ASK_CLOSE = "</ask>";
    private static final String RESULT_CLOSE = "</result>";
    /** 웹의 {@code RESULT_OPEN} 과 같은 여는 줄이다. */
    private static final Pattern RESULT_OPEN = Pattern.compile("^<result((?:\\s+[a-z]+=\"[^\"]*\")*)\\s*>$");
    private static final Pattern QUESTION = Pattern.compile("^<question((?:\\s+[a-z]+=\"[^\"]*\")*)\\s*>(.*?)(?:</question>)?$");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-z]+)=\"([^\"]*)\"");


    /** 답장이 아닌 메시지는 null 이다. */
    static ReplyView of(
        ChatMessage message,
        Map<Long, ChatMessage> byId,
        Map<Long, List<ChatAttachment>> attached,
        Map<Long, List<ChatArtifact>> produced) {
        ReplyRef reply = message.reply();
        if (reply == null) {
            return null;
        }
        ChatMessage original = byId.get(reply.messageId());
        if (original == null) {
            return new ReplyView(reply.messageId(), null, "", false, List.of());
        }
        // 결과 메시지는 JSON 대신 사람이 읽는 글로 앞부분을 만들고, 비서의 제안으로 시작한 글은 목표 글부터 쓴다. 화면의 replyTargetOf 와 같다
        String text = switch (original.role()) {
            case ASSISTANT -> MediaPathMask.strip(original.content());
            case SYSTEM -> MediaPathMask.strip(RoomResults.readable(original.content()));
            case USER -> SuggestionStartText.withoutHead(original.content());
        };
        List<ReplyImageView> photos = reply.artifactId() != null
            ? List.of()
            : attached.getOrDefault(original.id(), List.of()).stream()
                .filter(it -> it.isPhoto() && (reply.attachmentId() == null || reply.attachmentId().equals(it.id())))
                .map(it -> new ReplyImageView("ATTACHMENT", null, it.id(), !it.isVisible()))
                .toList();
        List<ReplyImageView> images = reply.attachmentId() != null
            ? List.of()
            : produced.getOrDefault(original.id(), List.of()).stream()
                .filter(ChatArtifact::isGeneratedImage)
                .filter(it -> reply.artifactId() == null || reply.artifactId().equals(it.id()))
                .map(it -> new ReplyImageView("GENERATED", it.path(), null, it.isDeleted()))
                .toList();
        return new ReplyView(
            original.id(), original.role().name(), excerpt(text), true, Stream.concat(photos.stream(), images.stream()).toList());
    }


    /**
     * 빈 줄이 아닌 앞 두 줄이다. 줄마다 {@link #LINE_LIMIT} 자에서 자른다.
     *
     * <p>답 안의 {@code <ask>} 블록은 빼고 {@code <result>} 블록은 제목 한 줄로 바꾼다. 블록을 뺀 뒤 남는 글이 없으면 첫 질문의 이름표나 묻는 문장을
     * 쓴다(warm-companion 설계 「답장 인용과 복사」). 입력창 인용 상자를 만드는 웹의 {@code excerptOf} 와 같은 줄 단위 규칙이다.
     */
    static String excerpt(String text) {
        if (text == null) {
            return "";
        }
        return withoutBlocks(text.lines().map(String::strip).toList()).stream()
            .filter(line -> !line.isEmpty())
            .limit(2)
            .map(line -> line.length() > LINE_LIMIT ? line.substring(0, LINE_LIMIT) + "…" : line)
            .collect(Collectors.joining("\n"));
    }


    /** {@code <ask>} 블록을 빼고 {@code <result>} 블록을 제목 줄로 바꾼다. 남는 글이 없으면 첫 질문 한 줄이다. */
    private static List<String> withoutBlocks(List<String> lines) {
        List<String> kept = new ArrayList<>();
        String closing = null;
        String question = null;
        for (String line : lines) {
            if (closing != null) {
                if (line.equals(closing)) {
                    closing = null;
                } else if (question == null) {
                    question = questionOf(line);
                }
                continue;
            }
            if (line.equals(ASK_OPEN)) {
                closing = ASK_CLOSE;
                continue;
            }
            Matcher result = RESULT_OPEN.matcher(line);
            if (result.matches()) {
                closing = RESULT_CLOSE;
                String title = attribute(result.group(1), "title");
                if (title != null) {
                    kept.add(title);
                }
                continue;
            }
            kept.add(line);
        }
        if (question != null && kept.stream().allMatch(String::isEmpty)) {
            return List.of(question);
        }
        return kept;
    }


    private static String questionOf(String line) {
        Matcher question = QUESTION.matcher(line);
        if (!question.matches()) {
            return null;
        }
        String header = attribute(question.group(1), "header");
        if (header != null) {
            return header;
        }
        String text = unescape(question.group(2)).strip();
        return text.isEmpty() ? null : text;
    }


    /** 속성 값이다. 비었으면 null 이다. 같은 이름이 두 번이면 웹의 {@code readAttributes} 처럼 마지막 값을 쓴다. */
    private static String attribute(String source, String name) {
        Matcher attribute = ATTRIBUTE.matcher(source);
        String found = null;
        while (attribute.find()) {
            if (attribute.group(1).equals(name)) {
                found = attribute.group(2);
            }
        }
        if (found == null) {
            return null;
        }
        String value = unescape(found).strip();
        return value.isEmpty() ? null : value;
    }


    private static String unescape(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }
}
