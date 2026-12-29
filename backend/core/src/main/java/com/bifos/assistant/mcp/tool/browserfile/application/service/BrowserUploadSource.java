package com.bifos.assistant.mcp.tool.browserfile.application.service;

import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultContent;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.dto.AttachmentContent;
import com.bifos.assistant.chat.attachment.domain.AttachmentDocuments;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 비서가 적은 링크로 사이트에 올릴 파일을 읽는다. 주인과 대화는 origin 실행에서만 정한다.
 *
 * <p>요청자의 「내 파일」 과 이 대화에 올린 첨부만 읽는다. 남의 파일과 다른 대화의 첨부는 없는 파일과 같은 예외다.
 */
@Component
@RequiredArgsConstructor
public class BrowserUploadSource {

    private static final Pattern ATTACHMENT = Pattern.compile("attachment:([1-9]\\d{0,17})");

    private final ArtifactVaultService vault;
    private final AttachmentService attachments;


    /**
     * @return 링크 꼴이 아니면 빈 값
     * @throws com.bifos.assistant.shared.error.ApiException 그 사람의 파일이 아니거나 없거나 보관이 끝났다
     */
    Optional<UploadFile> open(McpCaller caller, Long conversationId, String link) {
        Matcher attachment = ATTACHMENT.matcher(link);
        if (attachment.matches()) {
            return Optional.of(attachment(caller, conversationId, Long.valueOf(attachment.group(1))));
        }
        OptionalLong item = McpFileSpaceRead.itemOf(link);
        if (item.isEmpty()) {
            return Optional.empty();
        }
        ArtifactVaultContent content = vault.read(caller.user().id(), item.getAsLong());
        // 보관본의 형식은 내려줄 때 쓰는 값이라 문서가 octet-stream 이다. 사이트의 파일 칸은 실제 형식으로 거른다
        String type = AttachmentDocuments.typeOf(content.name()).orElse(content.contentType());
        return Optional.of(UploadFile.of(content.name(), type, content.body()));
    }


    private UploadFile attachment(McpCaller caller, Long conversationId, Long id) {
        AttachmentContent content = attachments.read(caller.user(), conversationId, id);
        try (InputStream body = content.body()) {
            return UploadFile.of(content.originalName(), content.contentType(), body.readAllBytes());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
