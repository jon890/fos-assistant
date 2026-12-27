package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactFile;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultContent;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.HtmlText;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.error.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 답 메시지에 묶인 결과물 파일 하나의 글을 앞에서부터 상한까지 읽는다. 비서의 작업 조회 도구가 결과물 링크를 열 때 쓴다
 * (docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」).
 *
 * <p>HTML 은 태그를 뺀 글이다. 그림과 글이 아닌 파일(엑셀, PDF 같은)은 글이 없다. 지운 파일과 주인이 아닌 파일도 글이 없다.
 */
@Service
@RequiredArgsConstructor
public class MessageFileTexts {
    /** 글로 바꾸기 전에 읽는 최대 바이트다. HTML 은 태그가 글보다 길어 돌려줄 글의 상한보다 넉넉히 읽는다. */
    private static final int READ_BYTES = 512 * 1024;

    private final ArtifactService artifacts;
    private final ArtifactVaultService vault;
    private final ChatArtifactRepository rows;
    private final ConversationRepository conversations;


    /**
     * @param ownerUserId 파일 주인. HTML 은 그 대화의 주인, 넣은 파일은 보관본의 주인이어야 한다
     * @param limit 돌려줄 글의 최대 글자 수(코드 포인트)
     * @return 글. 그림, 글이 아닌 파일, 지운 파일, 찾지 못한 파일은 빈 값이다
     */
    @Transactional(readOnly = true)
    public Optional<String> text(Long ownerUserId, MessageFile file, int limit) {
        if (file.deleted()) {
            return Optional.empty();
        }
        try {
            String text = switch (file.type()) {
                case HTML -> html(ownerUserId, file.id());
                case FILE -> put(ownerUserId, file);
                case IMAGE -> null;
            };
            return Optional.ofNullable(text).filter(found -> !found.isBlank()).map(found -> cut(found, limit));
        } catch (ApiException ex) {
            // 판정과 읽는 사이에 정리 작업이 지웠거나 보관본을 풀지 못했다
            return Optional.empty();
        }
    }


    private String html(Long ownerUserId, Long artifactId) {
        ChatArtifact row = rows.findById(artifactId).orElse(null);
        if (row == null || row.isDeleted() || row.isGeneratedImage() || !ownedBy(row.conversationId(), ownerUserId)) {
            return null;
        }
        ArtifactFile found = artifacts.find(row.conversationId(), row.path());
        try (InputStream in = artifacts.open(found)) {
            return HtmlText.of(new String(in.readNBytes(READ_BYTES), StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new UncheckedIOException("could not read an artifact of conversation " + row.conversationId(), ex);
        }
    }


    /** 넣은 파일은 확장자가 글 형식(HTML, 마크다운, 글, CSV 같은)일 때만 풀어 읽는다. 엑셀과 PDF 는 풀지 않는다. */
    private String put(Long ownerUserId, MessageFile file) {
        String type = VaultFileType.of(file.path()).map(VaultFileType::contentType).orElse(null);
        if (type == null || !type.startsWith("text/")) {
            return null;
        }
        ArtifactVaultContent content = vault.read(ownerUserId, file.id());
        byte[] body = content.body();
        String text = new String(body, 0, Math.min(body.length, READ_BYTES), StandardCharsets.UTF_8);
        return "text/html".equals(type) ? HtmlText.of(text) : text;
    }


    private boolean ownedBy(Long conversationId, Long ownerUserId) {
        return conversations.findById(conversationId).map(Conversation::userId).filter(owner -> Objects.equals(owner, ownerUserId)).isPresent();
    }


    private static String cut(String text, int limit) {
        return text.codePointCount(0, text.length()) <= limit ? text : text.substring(0, text.offsetByCodePoints(0, limit));
    }
}
