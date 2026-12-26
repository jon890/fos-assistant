package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.chat.artifact.application.dto.PutFileDetail;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.VaultLabel;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 답 메시지마다 묶인 결과물 파일을 읽는다. 그 답의 HTML 과 그림 결과물(답 아래 결과물 줄과 같은 행)과 넣기 도구가 넣은 파일이다
 * (docs/features/agent/work-tree/design.md 의 「결과물 파일」). 본문은 읽지 않는다. 부르는 쪽이 메시지의 주인을 확인했다.
 */
@Service
@RequiredArgsConstructor
public class MessageFiles {
    private final ArtifactService artifacts;
    private final ArtifactPutFiles putFiles;
    private final ArtifactVaultMeta metas;


    /**
     * @param ownerUserId 대화 주인. {@code artifact_write} 가 받은 제목을 주인의 데이터 key 로 푼다
     * @return 메시지 번호마다 결과물 행 순서의 파일. 지운 것도 담는다. 파일이 없는 메시지는 맵에 없다
     */
    @Transactional(readOnly = true)
    public Map<Long, List<MessageFile>> of(Long ownerUserId, Collection<Long> messageIds) {
        List<Long> present = messageIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, List<MessageFile>> found = new HashMap<>();
        if (present.isEmpty()) {
            return found;
        }
        artifacts.byMessage(present).forEach((messageId, rows) -> rows.forEach(row -> found
            .computeIfAbsent(messageId, ignored -> new ArrayList<>())
            .add(new MessageFile(row.id(), titleOf(ownerUserId, row), row.path(), row.isGeneratedImage() ? MessageFileType.IMAGE : MessageFileType.HTML,
                row.isDeleted()))));
        putFiles.byMessage(present).forEach((messageId, files) -> files.forEach(file -> found
            .computeIfAbsent(messageId, ignored -> new ArrayList<>())
            .add(new MessageFile(file.vaultItemId(), titleOf(file), file.path(), MessageFileType.FILE, file.deleted()))));
        return found;
    }


    private String titleOf(Long ownerUserId, ChatArtifact row) {
        return metas.open(ownerUserId, row.conversationId(), row.path(), row.vaultMeta(), row.vaultMetaKeyId())
            .map(VaultLabel::title)
            .orElseGet(() -> fileName(row.path()));
    }


    private static String titleOf(PutFileDetail file) {
        return file.title() != null ? file.title() : fileName(file.path());
    }


    private static String fileName(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
