package com.bifos.assistant.chat.reply.application;

import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.GeneratedImageTitle;
import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.dto.ExtraImage;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.application.dto.ReplySection;
import com.bifos.assistant.chat.reply.application.port.ResumeRecords;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 답장으로 집은 것을 실행 입력의 「사용자가 집은 메시지」 구역과 함께 넣을 이미지로 만든다(스펙 chat-reference REQ7, REQ8, REQ15).
 *
 * <p>보낼 때와 다시 시도할 때 모두 질문 줄의 칸으로 만든다. 다시 시도할 때는 검사하지 않으므로 쓸 수 없게 된 사진과 그림은 빼고 그
 * 사실을 구역에 적는다. 답 글은 이력처럼 그림 경로를 가린다. 경로가 남으면 모델이 그 경로를 그림 도구에 적고 fos-ctx 가 막는다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class ReplyInput {

    /** 집은 글을 넣는 상한(글자)이다. Hermes 요청 본문 10MB 안에 이미지 예산 7MB 와 함께 든다(설계 chat-reference DECISION7). */
    static final int QUOTE_LIMIT = 20_000;

    private final ChatMessageRepository messages;
    private final AttachmentService attachments;
    private final GeneratedImageService generatedImages;
    /** 구현이 위층({@code task})에 있고 그 구현이 다시 대화 서비스를 거쳐 이 빈에 닿으므로 쓸 때 꺼낸다. */
    private final ObjectProvider<ResumeRecords> resumeRecords;


    /** 답장이 아니면 빈 구역이다. */
    public ReplySection section(Long conversationId, ReplyRef reply) {
        return section(conversationId, reply, List.of());
    }


    /**
     * 질문 줄의 답장 구역 뒤에, 합친 질문의 글마다 가리킨 메시지의 구역을 줄 순서로 붙인다(open-ask-cards 설계 「실행 입력」).
     *
     * <p>글마다 구역은 그 글을 적어 어느 글이 어느 메시지를 가리키는지 알게 한다. 그림과 사진은 넣지 않는다(설계 DECISION4).
     *
     * @param partReplies 가리킨 메시지가 있는 글. 없으면 빈 목록
     */
    public ReplySection section(Long conversationId, ReplyRef reply, List<SentParts.PartReply> partReplies) {
        ReplySection whole = reply == null ? ReplySection.EMPTY : wholeSection(conversationId, reply);
        if (partReplies.isEmpty()) {
            return whole;
        }
        // 같은 메시지를 가리킨 글이 여럿이면 원래 글은 한 번만 넣고 그 글들을 함께 적는다.
        Map<Long, List<String>> textsById = new LinkedHashMap<>();
        for (SentParts.PartReply part : partReplies) {
            textsById.computeIfAbsent(part.replyMessageId(), id -> new ArrayList<>()).add("\"" + part.text() + "\"");
        }
        StringBuilder text = new StringBuilder();
        textsById.forEach((messageId, texts) -> {
            text.append("[사용자가 집은 메시지]\n")
                .append("사용자가 이 메시지를 가리키며 아래 글 가운데 ").append(String.join(", ", texts)).append(" 를 보냈다. ")
                .append("이 메시지 안의 질문에 한 답이면 그 질문을 낸 일을 이어 가고, 그 일이 이미 끝났거나 필요 없어졌으면 그렇다고 알린다.\n");
            Optional<ChatMessage> found = find(conversationId, messageId);
            if (found.isEmpty()) {
                text.append("원래 메시지를 찾을 수 없다. 집은 메시지를 보았다고 하지 않는다.\n\n");
                return;
            }
            appendQuote(text, found.get());
            text.append('\n');
        });
        return whole.append(text.toString());
    }


    /**
     * 답장 구역 뒤에 [이어 하기] 로 보낸 글의 「멈춘 일 기록」 구역을 붙인다(resume-yesterday 설계 「다시 시키기(PR2)」 5번).
     *
     * @param resumes [이어 하기] 로 보낸 글의 브리핑 답과 항목. 없으면 빈 목록
     */
    public ReplySection section(CurrentUser user, Long conversationId, ReplyRef reply, List<SentParts.PartReply> partReplies,
        List<ResumeRef> resumes) {
        ReplySection section = section(conversationId, reply, partReplies);
        if (resumes.isEmpty()) {
            return section;
        }
        ResumeRecords records = resumeRecords.getIfAvailable();
        String text = records == null ? "" : records.sectionOf(user, conversationId, resumes);
        return section.append(text);
    }


    /** 단추로 이어 가는 글의 답이 바깥 서비스를 보기만 하는가({@link ResumeRecords#viewOnly}). 물을 곳이 없으면 참이다. */
    public boolean resumeViewOnly(CurrentUser user, Long conversationId, ResumeRef resume) {
        ResumeRecords records = resumeRecords.getIfAvailable();
        return records == null || records.viewOnly(user, conversationId, resume);
    }


    /** [이어 하기] 로 보낸 글이 든 turn 의 루트 실행이 생겼다고 알린다({@link ResumeRecords#started}). 던지지 않는다. */
    public void resumeStarted(CurrentUser user, Long conversationId, List<ResumeRef> resumes, Long rootExecutionId) {
        if (resumes.isEmpty()) {
            return;
        }
        try {
            ResumeRecords records = resumeRecords.getIfAvailable();
            if (records != null) {
                records.started(user, conversationId, resumes, rootExecutionId);
            }
        } catch (RuntimeException ex) {
            log.warn("이어 하기 turn 의 실행을 알리지 못했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
        }
    }


    private ReplySection wholeSection(Long conversationId, ReplyRef reply) {
        Optional<ChatMessage> found = find(conversationId, reply.messageId());
        StringBuilder text = new StringBuilder("[사용자가 집은 메시지]\n")
            .append("사용자가 이 메시지를 가리키며 아래 글을 보냈다. 「이것」, 「이 그림」, 「이 글」 은 이 메시지다.\n");
        if (found.isEmpty()) {
            return ReplySection.of(text.append("원래 메시지를 찾을 수 없다. 집은 메시지를 보았다고 하지 않는다.\n\n").toString());
        }
        ChatMessage message = found.get();
        appendQuote(text, message);
        List<ExtraImage> extras = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<PickedLine> lines = new ArrayList<>();
        Map<Long, Integer> order = attachments.orderInConversation(conversationId);
        for (ChatAttachment photo : pickedPhotos(conversationId, message, reply)) {
            String name = order.getOrDefault(photo.id(), 0) + "번째 사진(attachment:" + photo.id() + ")";
            if (attachments.inspectable(photo)) {
                labels.add("집은 그림 " + (extras.size() + 1));
                extras.add(ExtraImage.ofAttachment(photo));
                lines.add(new PickedLine(name, labels.getLast(), "아직 보이지 않는다. attachment_inspect로 연다"));
            } else {
                lines.add(PickedLine.unavailable(name));
            }
        }
        for (ChatArtifact image : pickedImages(message, reply)) {
            String name = "그림 「" + GeneratedImageTitle.ofPath(image.path()) + "」(generated:" + GeneratedImageTitle.ofPath(image.path()) + ")";
            if (generatedImages.isLive(image)) {
                labels.add("집은 그림 " + (extras.size() + 1));
                // 원본은 줄일 차례가 올 때 한 장씩 읽는다
                extras.add(ExtraImage.ofOriginal(() -> generatedImages.readLive(image)));
                lines.add(new PickedLine(name, labels.getLast(), "볼 수 없으니 보았다고 하지 않는다"));
            } else {
                lines.add(PickedLine.unavailable(name));
            }
        }
        if (lines.isEmpty()) {
            return ReplySection.of(text.append('\n').toString());
        }
        String quoted = text.append(reply.wholeMessage() ? "이 메시지의 사진과 그림:\n" : "집은 사진이나 그림:\n").toString();
        String guide = "그림을 고치거나 참고할 때는 괄호 안의 가리킴을 쓴다.\n"
            + (lines.size() > 1 ? "사진이나 그림이 여럿인데 사용자 글이 어느 것인지 말하지 않으면 먼저 되묻는다.\n" : "") + "\n";
        return new ReplySection(
            embedded -> quoted + lines.stream().map(line -> line.of(embedded) + "\n").collect(Collectors.joining()) + guide, extras, labels);
    }


    /**
     * 집은 사진이나 그림 한 줄이다.
     *
     * @param label 함께 넣으려는 이미지의 이름표. 쓸 수 없는 것이면 null
     * @param missing 입력에 넣지 못했을 때 비서가 할 일
     */
    private record PickedLine(String name, String label, String missing) {

        static PickedLine unavailable(String name) {
            return new PickedLine(name, null, null);
        }


        String of(Set<String> embedded) {
            if (label == null) {
                return "- " + name + ": 보관 기간이 지났거나 지워져 쓸 수 없다";
            }
            return "- " + name + (embedded.contains(label) ? ": 입력 이미지 「" + label + "」" : ": 입력에 넣지 못했다. " + missing);
        }
    }


    private Optional<ChatMessage> find(Long conversationId, Long messageId) {
        return messages.findById(messageId).filter(it -> conversationId.equals(it.conversationId()));
    }


    /** 쓴 사람과 원래 글 전문을 붙인다. 답 글은 그림 경로를 가리고 상한에서 자른다. */
    private static void appendQuote(StringBuilder text, ChatMessage message) {
        // 옮긴 줄은 다른 대화에서 사람 없이 돈 실행의 답이다. 메일 같은 바깥 글이 섞일 수 있어 사용자의 말로 넣지 않는다(설계 DECISION3)
        boolean transfer = RoomLines.isTransfer(message);
        boolean answer = message.role() == MessageRole.ASSISTANT || transfer;
        // 결과 메시지는 JSON 대신 사람이 읽는 글을 넣는다(check-result-message 설계 「결과 메시지의 저장 모양」)
        String content = RoomLines.isResult(message) ? RoomResults.readable(message.content()) : message.content();
        String quoted = answer ? MediaPathMask.strip(content) : content;
        if (quoted.length() > QUOTE_LIMIT) {
            quoted = quoted.substring(0, QUOTE_LIMIT) + "\n(뒤를 잘랐다)";
        }
        text.append("쓴 사람: ").append(transfer ? "다른 대화에서 사람 없이 돈 실행. 기본 대화로 옮겨 온 결과다" : answer ? "비서" : "사용자").append('\n')
            .append("<quoted-message>\n").append(transfer ? ExternalData.wrap(quoted) : quoted).append("\n</quoted-message>\n");
    }


    private List<ChatAttachment> pickedPhotos(Long conversationId, ChatMessage message, ReplyRef reply) {
        if (reply.artifactId() != null) {
            return List.of();
        }
        return attachments.allOf(conversationId).stream()
            .filter(it -> message.id().equals(it.messageId()) && it.isPhoto())
            .filter(it -> reply.attachmentId() == null || reply.attachmentId().equals(it.id()))
            .toList();
    }


    private List<ChatArtifact> pickedImages(ChatMessage message, ReplyRef reply) {
        if (reply.attachmentId() != null) {
            return List.of();
        }
        return generatedImages.imagesOfMessage(message.id()).stream()
            .filter(it -> reply.artifactId() == null || reply.artifactId().equals(it.id()))
            .toList();
    }
}
