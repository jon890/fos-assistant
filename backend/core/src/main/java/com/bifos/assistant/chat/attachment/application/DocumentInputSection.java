package com.bifos.assistant.chat.attachment.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.DOCUMENT_INPUT;

import com.bifos.assistant.chat.attachment.domain.AttachmentDocuments;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.instruction.domain.InstructionSet;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 실행 입력의 「[이 대화의 문서 참조]」 구역이다(docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
 *
 * <p>문서는 이미지 파트로 싣지 않고 실행 공간의 파일 경로만 알린다. 에이전트는 셸이나 파일 도구로 읽는다. 순번은 사진과 따로 세어
 * 「N번째 사진」 의 번호가 문서 때문에 바뀌지 않는다(설계 DECISION6). 문서가 없으면 한 글자도 붙이지 않는다. 글은 {@code document-input} 지시문이 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DocumentInputSection {

    /**
     * @param set 지시문 한 벌. 문서가 있을 때만 읽는다
     * @param agentRoot Hermes 와 실행 공간에서 보이는 첨부 루트
     * @param all 그 대화의 첨부. 메시지와 메시지 안의 자리 순이다
     * @param now 보관이 끝났는지 볼 시각
     */
    static String of(Supplier<InstructionSet> set, String agentRoot, Long conversationId, List<ChatAttachment> all, Instant now) {
        List<ChatAttachment> documents = all.stream()
            .filter(it -> it.messageId() != null && !it.isPhoto())
            .toList();
        if (documents.isEmpty()) {
            return "";
        }
        String directory = AttachmentStore.agentConversationDirectory(
            agentRoot, documents.getFirst().uploadedByUserId(), conversationId);
        String lines = IntStream.range(0, documents.size())
            .mapToObj(index -> line(directory, index + 1, documents.get(index), now))
            .collect(Collectors.joining("\n"));
        return "[이 대화의 문서 참조]\n"
            + lines + "\n"
            + set.get().body(DOCUMENT_INPUT) + "\n\n";
    }


    private static String line(String directory, int ordinal, ChatAttachment document, Instant now) {
        String head = "- " + ordinal + "번째 문서";
        String name = "올린 이름: " + document.originalName() + ", 형식: " + AttachmentDocuments.label(document.contentType());
        if (!document.isVisible() || !document.expiresAt().isAfter(now)) {
            return head + " [보관 종료] (" + name + ")";
        }
        return head + ": attachment_id=" + document.id() + ", 파일=" + directory + "/" + document.storedName() + " (" + name + ")";
    }
}
