package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.VaultDocumentPlace;
import com.bifos.assistant.chat.artifact.application.dto.VaultFileText;
import com.bifos.assistant.chat.artifact.application.dto.VaultFileText.Status;
import com.bifos.assistant.chat.artifact.application.service.VaultDocumentCopies;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.chat.artifact.domain.VaultLabel;
import com.bifos.assistant.chat.artifact.domain.VaultTextDecoding;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.attachment.domain.AttachmentDocuments;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 「내 파일」 의 보관 뿌리 행 하나를 주인 확인 뒤 글로 푼다(docs/features/agent/file-space-read/design.md 의 「읽기의 흐름」).
 *
 * <p>형식은 본문을 풀기 전에 경로의 확장자로 본다. 문서는 글로 풀지 않고 {@link #place} 가 실행 공간에 놓는다. 글 형식이 아니거나 형식 표에 없는 옛 보관본은 본문을 풀지 않고 제목과 설명만 준다. HTML 은
 * 보이는 글만 남긴다(스펙 DECISION13). 본문은 호출마다 다시 푼다. 이어 읽기 사이에 지운 파일이 바로 찾지 못한 파일이 되도록 캐시를 두지 않는다.
 *
 * <p>정리한 글 전체를 만들지 않고 요청한 구간만 남긴다({@link VaultTextDecoding#window}). HTML 도 보이는 글을 글자 흐름으로 뽑아 같다.
 *
 * <p>맡긴 일 결과물 읽기({@link MessageFileTexts})와 합치지 않는다. 상한과 대화 폴더 원본을 읽는 동작이 다르다(스펙 DECISION8).
 */
@Service
@RequiredArgsConstructor
public class VaultFileTexts {
    /** 글로 읽는 확장자다(스펙 DECISION1). */
    static final Set<String> TEXT_FORMATS = Set.of("html", "md", "txt", "csv", "tsv", "css");
    /**
     * 동시에 읽는 자리다. 행을 조회하기 전에 얻어 25MiB 암호문과 푼 글이 한꺼번에 여럿 메모리에 오르지 않게 한다(설계 DECISION8). 보관의 자리와 나눈다. 같이 쓰면
     * 읽기와 자동 보관이 서로 기다린다.
     */
    private static final int READ_SLOTS = 2;
    private static final Duration SLOT_WAIT = Duration.ofSeconds(10);

    private final ChatArtifactRepository rows;
    private final ArtifactVaultBodies bodies;
    private final ArtifactVaultMeta metas;
    private final VaultDocumentCopies copies;
    private final Semaphore slots = new Semaphore(READ_SLOTS);


    /**
     * @param ownerUserId 요청자. 그 사용자의 살아 있는 뿌리 행만 읽는다
     * @param id 보관 뿌리 행 번호
     * @param offset 남길 구간의 첫 글자 자리(코드 포인트)
     * @param limit 남길 구간의 최대 글자 수(코드 포인트)
     * @throws RuntimeException 본문을 풀지 못했다. 부르는 쪽이 일시 장애로 다룬다
     */
    public VaultFileText text(Long ownerUserId, Long id, int offset, int limit) {
        // 조회한 행이 암호문 본문을 함께 가져오므로 자리를 먼저 얻는다. 기다리는 요청이 큰 본문을 쥐고 있지 않게 하려는 것이다
        if (!acquire()) {
            return VaultFileText.of(Status.BUSY);
        }
        try {
            return read(ownerUserId, id, offset, limit);
        } finally {
            slots.release();
        }
    }


    /**
     * 문서를 그 대화의 첨부 폴더에 놓는다. 주인 확인은 {@link #text} 와 같고, 본문을 푸는 자리도 함께 쓴다.
     *
     * @param conversationId 이 실행의 대화
     * @throws RuntimeException 본문을 풀거나 파일을 놓지 못했다. 부르는 쪽이 일시 장애로 다룬다
     */
    public VaultDocumentPlace place(Long ownerUserId, Long id, Long conversationId) {
        if (!acquire()) {
            return VaultDocumentPlace.of(VaultDocumentPlace.Status.BUSY);
        }
        try {
            ChatArtifact root = rows.findByIdAndVaultUserIdAndVaultBundleIdIsNullAndDeletedAtIsNull(id, ownerUserId).orElse(null);
            String type = root == null ? null : AttachmentDocuments.typeOf(root.path()).orElse(null);
            if (type == null) {
                return VaultDocumentPlace.of(VaultDocumentPlace.Status.NOT_FOUND);
            }
            if (!copies.fits(root)) {
                return VaultDocumentPlace.of(VaultDocumentPlace.Status.TOO_LARGE);
            }
            return new VaultDocumentPlace(VaultDocumentPlace.Status.PLACED, copies.place(root, conversationId, type));
        } finally {
            slots.release();
        }
    }


    private VaultFileText read(Long ownerUserId, Long id, int offset, int limit) {
        Optional<ChatArtifact> found = rows.findByIdAndVaultUserIdAndVaultBundleIdIsNullAndDeletedAtIsNull(id, ownerUserId);
        if (found.isEmpty()) {
            return VaultFileText.of(Status.NOT_FOUND);
        }
        ChatArtifact root = found.get();
        Optional<VaultLabel> label = metas.open(ownerUserId, root.conversationId(), root.path(), root.vaultMeta(), root.vaultMetaKeyId());
        String title = label.map(VaultLabel::title).orElse(null);
        String description = label.map(VaultLabel::description).orElse(null);
        String format = VaultFileType.of(root.path()).map(type -> extension(root.path())).orElse(null);
        if (format == null || !TEXT_FORMATS.contains(format)) {
            Status status = format != null && AttachmentDocuments.typeOf(root.path()).isPresent() ? Status.DOCUMENT : Status.UNSUPPORTED_FORMAT;
            return new VaultFileText(status, root.path(), title, description, format, null, 0);
        }
        byte[] body = bodies.open(root);
        return VaultTextDecoding.window(body, offset, limit, "html".equals(format))
            .map(part -> new VaultFileText(Status.READ, root.path(), title, description, format, part.text(), part.total()))
            .orElseGet(() -> new VaultFileText(Status.UNREADABLE_TEXT, root.path(), title, description, format, null, 0));
    }


    private boolean acquire() {
        try {
            return slots.tryAcquire(SLOT_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    private static String extension(String path) {
        return path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }
}
