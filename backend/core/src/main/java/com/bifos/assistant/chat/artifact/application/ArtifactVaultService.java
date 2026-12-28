package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactBundle;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactBundleFile;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultContent;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.chat.artifact.application.service.VaultDocumentCopies;
import com.bifos.assistant.chat.artifact.application.support.ArtifactMakers;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactReferences;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.VaultDownloadName;
import com.bifos.assistant.chat.artifact.domain.VaultLabel;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultMeta;
import com.bifos.assistant.chat.artifact.infra.projection.ArtifactVaultMetaRow;
import com.bifos.assistant.chat.artifact.infra.projection.ArtifactVaultPart;
import com.bifos.assistant.chat.artifact.infra.projection.ArtifactVaultRow;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultWriter;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.port.UserPurgeVault;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 고른 결과물을 대화와 독립된 보관본으로 암호화해 두고, 주인에게만 읽고 지우게 한다(#530).
 *
 * <p>HTML 이 사진이나 스타일을 부르면 부르는 파일까지 한 묶음으로 보관한다. 묶음은 뿌리 행 하나와 그 뿌리를 가리키는
 * 보관 사본 행들이다. 외부 주소, {@code data:} 주소, 빠진 파일, 상한 초과는 묶음 전체를 거절한다. 사진 하나도 보관한다.
 *
 * <p>보관 주인은 대화 요청자다. 호출하는 쪽이 대화 주인을 먼저 확인하고 이 서비스에는 사용자 번호를 넘긴다. 에이전트
 * 주인에게는 보이지 않는다. 대화를 지워도 보관본은 남는다. 용량을 넘으면 새 보관만 거절하고 지우지 않는다.
 *
 * <p>용량 확인과 저장은 사용자별 잠금 안의 한 트랜잭션이다. Control Plane 은 한 인스턴스로 돈다. 인스턴스가 늘면
 * 데이터베이스 잠금으로 바꾼다. 동시에 도는 보관은 두 개까지다. 넘으면 「보관」 단추와 자동 보관은 기다리지 않고 거절하고,
 * 에이전트의 넣기 길은 부르는 쪽이 준 시간만큼 자리를 기다린다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ArtifactVaultService implements UserPurgeVault {

    private static final int LOCK_COUNT = 64;
    private static final int VAULT_SLOTS = 2;

    private final ArtifactBundleReader reader;
    private final ChatArtifactRepository rows;
    private final ArtifactVaultWriter writer;
    private final ArtifactVaultBodies bodies;
    private final ArtifactVaultTitles titles;
    private final ArtifactVaultMeta metas;
    private final ArtifactMakers makers;
    private final VaultDocumentCopies documentCopies;
    private final AppUserRepository users;
    private final ArtifactVaultProperties properties;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final ReentrantLock[] userLocks = newLocks();

    /** 동시에 도는 보관의 자리다. 보관 하나는 파일 하나씩만 메모리에 올리므로 메모리 상한은 이 수에 비례한다. */
    private final Semaphore running = new Semaphore(VAULT_SLOTS);


    /**
     * 대화 폴더의 파일 하나를, 그 파일이 부르는 파일과 함께 사용자의 보관함에 암호화해 둔다.
     *
     * <p>같은 대화·경로·묶음 내용을 다시 보관하면 새로 만들지 않고 이미 있는 것을 돌려준다. 내용이 바뀌었으면 새 보관본이다.
     * 대화 주인 확인은 호출하는 쪽이 한다.
     */
    public ArtifactVaultItem vault(Long ownerUserId, Long conversationId, String relativePath) {
        return vault(ownerUserId, conversationId, null, relativePath, true, null, null, null, null).orElseThrow().item();
    }


    /**
     * turn 이 끝날 때 결과물을 자동으로 보관한다. 사용자가 같은 대화·경로·본문의 보관본을 지운 적이 있으면 다시 만들지 않고
     * 빈 값을 준다. 나머지는 {@link #vault(Long, Long, String)} 와 같다.
     */
    public Optional<ArtifactVaultItem> vaultAutomatically(Long ownerUserId, Long conversationId, String relativePath) {
        return vault(ownerUserId, conversationId, null, relativePath, false, null, null, null, null).map(ArtifactKept::item);
    }


    /**
     * 에이전트의 넣기 도구가 대화 폴더의 HTML, CSS, 사진을 부르는 파일과 함께 넣는다(ADR-20261119 / file-space-put).
     *
     * <p>사용자가 지운 같은 보관본도 다시 만든다. 넣어 달라는 말은 직접 「보관」 을 누른 것과 같은 뜻이다.
     *
     * @param agentId 도구를 부른 실행의 에이전트
     * @param wait 동시에 도는 보관이 꽉 찼을 때 자리를 기다릴 시간
     */
    public ArtifactKept keepBundle(
        Long ownerUserId, Long conversationId, Long agentId, String relativePath, String title, String description, Duration wait) {
        return vault(ownerUserId, conversationId, agentId, relativePath, true, VaultOrigin.PUT, title, description, wait)
            .orElseThrow();
    }


    /**
     * 바이트로 받은 파일 하나를 넣는다. 에이전트의 넣기 도구가 실행 공간의 파일과, 대화 폴더가 화면에 내주지 않는 형식을 이 길로 넣는다.
     *
     * <p>받는 형식은 {@link VaultFileType} 이 정한다. 한 번 읽은 바이트로 지문을 만들고 그대로 암호화하므로 다시 읽지 않는다.
     *
     * @param conversationId 나온 대화. {@link VaultOrigin#IMPORT_WORKSPACE} 만 null 이다
     * @param agentId 만든 에이전트. 모르면 null
     * @param origin 읽은 곳. {@link VaultOrigin#PUT_WORKSPACE} 와 {@link VaultOrigin#IMPORT_WORKSPACE} 면 경로는 실행 공간 안의 상대 경로다
     * @throws ApiException {@link ErrorCode#ARTIFACT_VAULT_UNSUPPORTED} 는 받지 않는 형식이거나 본문이 형식과 맞지 않거나 상한을 넘을 때,
     * {@link ErrorCode#ARTIFACT_VAULT_FULL} 은 용량을 넘을 때다
     */
    public ArtifactKept keep(
        Long ownerUserId, Long conversationId, Long agentId, VaultOrigin origin, String path, byte[] bytes, String title,
        String description, Duration wait) {
        String normalized = ArtifactReferences.normalize(path);
        VaultFileType type = VaultFileType.of(normalized).orElseThrow(() -> unsupported("this kind of file is not kept"));
        if (bytes.length == 0) {
            throw unsupported("this file is empty");
        }
        if (bytes.length > properties.maxFileBytes()) {
            throw unsupported("this file is larger than the vault limit");
        }
        if (!type.matches(bytes)) {
            throw unsupported("this file does not match its kind");
        }
        // 실행 공간과 대화 폴더, 브라우저의 같은 상대 경로가 한 건으로 묶이지 않게 지문의 경로를 나눈다. 가져온 행은 대화 번호가 null 이다.
        String fingerprint = ArtifactVaultBodies.fingerprint(
            conversationId, switch (origin) {
                case PUT -> normalized;
                case PUT_WORKSPACE, IMPORT_WORKSPACE -> "/workspace/" + normalized;
                case PUT_BROWSER -> "/browser/" + normalized;
            }, bytes);
        return withSlot(wait, () -> locked(ownerUserId, fingerprint, true, true, existing -> {
            if (rows.sumVaultBytes(ownerUserId) + bytes.length > properties.userQuotaBytes()) {
                throw new ApiException(ErrorCode.ARTIFACT_VAULT_FULL, "the vault of this user is full");
            }
            Optional<SealedText> meta = titles.sealFor(ownerUserId, conversationId, origin, normalized, title, description);
            SealedText sealed = bodies.seal(ownerUserId, conversationId, normalized, fingerprint, null, bytes);
            ChatArtifact root = ChatArtifact
                .vaulted(conversationId, normalized, bytes.length, ownerUserId, sealed.keyId(), sealed.content(), fingerprint)
                .withVaultMeta(origin, meta.map(SealedText::content).orElse(null), meta.map(SealedText::keyId).orElse(null))
                .madeBy(agentId);
            Long id = writer.insertDetached(root);
            log.info("artifact kept id={} origin={} bytes={}", id, origin, bytes.length);
            return item(id, normalized, bytes.length, 1, root.createdAt(), ownerUserId, conversationId, meta);
        }, existing -> item(
            existing.getId(), existing.getPath(), bytes.length, 1, existing.getCreatedAt(), ownerUserId, conversationId,
            existing)).orElseThrow());
    }


    /**
     * @param putBy 넣기 도구를 부른 실행의 에이전트. 자동 보관과 「보관」 단추는 null
     * @param revive 사용자가 지운 같은 보관본이 있을 때 다시 만든다. 사용자가 직접 보관하거나 에이전트에게 넣어 달라고 했을 때만 참이다
     * @param origin 넣기 도구가 넣으면 {@link VaultOrigin#PUT}, 자동 보관과 「보관」 단추는 null
     */
    private Optional<ArtifactKept> vault(
        Long ownerUserId, Long conversationId, Long putBy, String relativePath, boolean revive, VaultOrigin origin, String title,
        String description, Duration wait) {
        String rootPath = ArtifactBundleReader.requireVaultableRoot(relativePath);
        return withSlot(wait, () -> {
            ArtifactBundle bundle = reader.scan(conversationId, rootPath, properties);
            return locked(
                ownerUserId, bundle.fingerprint(), revive, origin != null,
                existing -> save(ownerUserId, bundle, makers.ofFile(conversationId, rootPath, putBy), origin, title, description),
                existing -> item(
                    existing.getId(), existing.getPath(), bundle.totalBytes(), bundle.fileCount(), existing.getCreatedAt(),
                    ownerUserId, conversationId, existing));
        });
    }


    /** 동시에 도는 보관의 자리를 잡고 돈다. {@code wait} 가 없으면 기다리지 않고 거절한다. */
    private <T> T withSlot(Duration wait, Supplier<T> action) {
        if (!acquire(wait)) {
            throw new ApiException(ErrorCode.ARTIFACT_VAULT_UNAVAILABLE, "too many files are being kept right now");
        }
        try {
            return action.get();
        } finally {
            running.release();
        }
    }


    private boolean acquire(Duration wait) {
        if (wait == null) {
            return running.tryAcquire();
        }
        try {
            return running.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    /**
     * 사용자별 잠금 안에서 같은 지문의 행을 보고 넣는다.
     *
     * <p>살아 있는 행이 있으면 새로 만들지 않는다. 넣기 도구가 다시 넣은 것이고({@code rebind}) 그 행도 넣기 도구로 넣은 것이면
     * 답 번호를 비워 이번 답에 다시 묶이게 한다. 「보관」 단추와 자동 보관은 답 아래 줄을 옮기지 않는다.
     * 지우기 이력이 있으면 {@code revive} 일 때만 이력을 지우고 같은 트랜잭션에서 새로 넣는다. 중간에 실패하면 이력이 되살아난다.
     *
     * @return 자동 보관이 사용자가 지운 보관본을 만나면 빈 값
     */
    private Optional<ArtifactKept> locked(
        Long ownerUserId, String fingerprint, boolean revive, boolean rebind,
        Function<ArtifactVaultMetaRow, ArtifactVaultItem> insert,
        Function<ArtifactVaultMetaRow, ArtifactVaultItem> found) {
        ReentrantLock lock = lockOf(ownerUserId);
        lock.lock();
        try {
            ArtifactVaultMetaRow existing = rows.findVaultByFingerprint(ownerUserId, fingerprint).orElse(null);
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            if (existing != null && existing.getDeletedAt() == null) {
                if (rebind) {
                    transaction.executeWithoutResult(status -> rows.unbindPutFile(existing.getId(), ownerUserId));
                }
                return Optional.of(new ArtifactKept(found.apply(existing), true));
            }
            if (existing != null && !revive) {
                return Optional.empty();
            }
            return Optional.of(new ArtifactKept(transaction.execute(status -> {
                if (existing != null) {
                    rows.deleteForgotten(existing.getId(), ownerUserId);
                }
                return insert.apply(existing);
            }), false));
        } finally {
            lock.unlock();
        }
    }


    /** 주인의 보관 목록이다. 새로 보관한 것이 먼저다. 묶음은 한 줄이다. 본문은 풀지 않는다. */
    public List<ArtifactVaultItem> list(Long ownerUserId) {
        return rows.listVaulted(ownerUserId).stream()
            .map(row -> toItem(ownerUserId, row))
            .toList();
    }


    /** 보관본 하나의 뿌리 파일을 푼다. 없거나 남의 것이면 같은 응답이다. 풀지 못하면 본문 일부도 주지 않는다. */
    public ArtifactVaultContent read(Long ownerUserId, Long id) {
        ChatArtifact root = root(ownerUserId, id);
        return content(root, VaultDownloadName.of(titleOf(ownerUserId, root), fileName(root.path()), null));
    }


    /**
     * 보관본 안의 파일 하나를 푼다. 미리보기의 HTML 이 상대 주소로 부르는 사진과 스타일이 이 길로 온다.
     *
     * <p>파일마다 주인을 다시 확인한다. 뿌리 행이 주인의 것이 아니거나 그 묶음에 없는 경로면 없는 것과 같은 응답이다.
     */
    public ArtifactVaultContent readFile(Long ownerUserId, Long id, String path) {
        ChatArtifact root = root(ownerUserId, id);
        String normalized = normalizedOrMissing(path);
        if (normalized.equals(root.path())) {
            return content(root, fileName(root.path()));
        }
        ChatArtifact part = rows.findByVaultBundleIdAndPathAndVaultUserId(root.id(), normalized, ownerUserId)
            .orElseThrow(ArtifactVaultService::missing);
        return content(part, fileName(part.path()));
    }


    /**
     * 묶음 전체를 zip 으로 내려받기 전에 확인한다. 모든 파일을 한 번 풀어 보고 하나라도 풀리지 않으면 거절한다.
     *
     * <p>내려받기가 쓰기 시작한 뒤에는 상태 코드를 바꿀 수 없어, 풀리지 않는 파일이 있으면 시작하기 전에 거절한다. 파일은
     * 하나씩 풀고 버린다.
     *
     * @return 내려받을 zip 이름
     */
    public String prepareArchive(Long ownerUserId, Long id) {
        ChatArtifact root = root(ownerUserId, id);
        bodies.open(root);
        for (ArtifactVaultPart part : rows.listParts(root.id(), ownerUserId)) {
            bodies.open(rows.findById(part.getId()).orElseThrow(ArtifactVaultService::missing));
        }
        return VaultDownloadName.of(titleOf(ownerUserId, root), baseName(fileName(root.path())) + ".zip", "zip");
    }


    /** 묶음 전체를 대화 폴더 안의 상대 경로 그대로 zip 에 쓴다. 파일은 하나씩 풀어 쓴다. */
    public void writeArchive(Long ownerUserId, Long id, OutputStream out) throws IOException {
        ChatArtifact root = root(ownerUserId, id);
        List<ArtifactVaultPart> parts = rows.listParts(root.id(), ownerUserId);
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            writeEntry(zip, root);
            for (ArtifactVaultPart part : parts) {
                writeEntry(zip, rows.findById(part.getId()).orElseThrow(ArtifactVaultService::missing));
            }
        }
    }


    /**
     * 보관본과 묶음 안의 파일을 지운다. 이미 없거나 남의 것이거나 묶음 안 파일의 번호면 없는 보관본으로 처리한다.
     *
     * <p>뿌리 행은 본문과 key 번호, 경로, 크기를 비운 지우기 이력으로 남는다. 자동 보관은 이 이력이 있으면 같은 보관본을 다시
     * 만들지 않는다. 대화를 지웠으면 이력도 지운다. 비서가 읽으려고 놓은 문서 사본도 함께 지운다.
     */
    public void delete(Long ownerUserId, Long id) {
        if (deleteOne(ownerUserId, id) == 0) {
            throw missing();
        }
    }


    int deleteOne(Long ownerUserId, Long id) {
        int deleted = new TransactionTemplate(transactionManager).execute(status -> {
            // 사본 놓기와 대화 정리처럼 사용자 행부터 잠근다. 보관 행을 먼저 잠그면 사본 놓기와 서로를 기다린다
            users.findByIdForUpdate(ownerUserId);
            int forgotten = rows.forgetVaulted(id, ownerUserId, clock.instant());
            if (forgotten == 1) {
                rows.deleteVaultParts(id, ownerUserId);
                rows.deleteForgottenOfGoneConversation(id, ownerUserId);
            }
            return forgotten;
        });
        if (deleted == 1) {
            documentCopies.deleteOf(ownerUserId, id);
        }
        return deleted;
    }


    /**
     * 사용자 정리 때 그 사용자의 보관 행을 모두 지운다(ADR-20261101 / user-purge). 부르는 쪽의 트랜잭션 안에서 지운다.
     *
     * <p>데이터 key 를 지우기 전에 부른다. key 가 없으면 남은 본문은 풀 수 없는 암호문이 된다. 없으면 0 이고 다시 불러도 같다.
     *
     * @return 지운 행 수
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int purgeUser(Long ownerUserId) {
        return rows.deleteAllVaultOf(ownerUserId);
    }


    /**
     * 묶음을 다시 읽어 암호화해 넣는다. 한 파일씩 읽고 넣은 행은 바로 떼어 메모리에 파일 하나만 남긴다.
     *
     * <p>훑은 뒤 파일이 바뀌거나 지워졌으면 거절하고, 트랜잭션이 되돌려 일부만 남지 않는다.
     */
    private ArtifactVaultItem save(
        Long ownerUserId, ArtifactBundle bundle, Long agentId, VaultOrigin origin, String title, String description) {
        if (rows.sumVaultBytes(ownerUserId) + bundle.totalBytes() > properties.userQuotaBytes()) {
            throw new ApiException(ErrorCode.ARTIFACT_VAULT_FULL, "the vault of this user is full");
        }
        Long conversationId = bundle.conversationId();
        ArtifactBundleFile rootFile = bundle.root();
        byte[] rootBytes = reader.reread(conversationId, rootFile, properties.maxFileBytes());
        SealedText sealedRoot = bodies.seal(ownerUserId, conversationId, rootFile.path(), bundle.fingerprint(), null, rootBytes);
        // 같은 지문의 동시 요청은 사용자별 잠금이 막고, 남는 경쟁은 유일 인덱스가 거절한다. 같은 트랜잭션에서 다시 찾지 않는다.
        Optional<SealedText> meta = titles.sealFor(ownerUserId, conversationId, origin, rootFile.path(), title, description);
        ChatArtifact root = ChatArtifact
            .vaulted(
                conversationId, rootFile.path(), rootFile.byteSize(), ownerUserId, sealedRoot.keyId(),
                sealedRoot.content(), bundle.fingerprint())
            .withVaultMeta(origin, meta.map(SealedText::content).orElse(null), meta.map(SealedText::keyId).orElse(null))
            .madeBy(agentId);
        Long rootId = writer.insertDetached(root);
        for (ArtifactBundleFile file : bundle.parts()) {
            byte[] bytes = reader.reread(conversationId, file, properties.maxFileBytes());
            String fingerprint = ArtifactVaultBodies.partFingerprint(bundle.fingerprint(), file.path());
            SealedText sealed = bodies.seal(ownerUserId, conversationId, file.path(), fingerprint, rootId, bytes);
            writer.insertDetached(ChatArtifact.vaultedPart(
                conversationId, file.path(), file.byteSize(), ownerUserId, sealed.keyId(), sealed.content(),
                fingerprint, rootId));
        }
        log.info("artifact vaulted id={} files={} bytes={}", rootId, bundle.fileCount(), bundle.totalBytes());
        return item(
            rootId, rootFile.path(), bundle.totalBytes(), bundle.fileCount(), root.createdAt(), ownerUserId,
            conversationId, meta);
    }


    private ChatArtifact root(Long ownerUserId, Long id) {
        return rows.findByIdAndVaultUserIdAndVaultBundleIdIsNullAndDeletedAtIsNull(id, ownerUserId)
            .orElseThrow(ArtifactVaultService::missing);
    }


    private ArtifactVaultContent content(ChatArtifact row, String name) {
        byte[] body = bodies.open(row);
        VaultFileType type = VaultFileType.of(row.path()).orElseThrow(ArtifactVaultService::missing);
        return new ArtifactVaultContent(name, type.contentType(), type.inline(), body);
    }


    /** 뿌리 행의 제목이다. 없거나 풀지 못하면 null 이고 내려받는 이름이 파일 이름이 된다. */
    private String titleOf(Long ownerUserId, ChatArtifact root) {
        return metas.open(ownerUserId, root.conversationId(), root.path(), root.vaultMeta(), root.vaultMetaKeyId())
            .map(VaultLabel::title)
            .orElse(null);
    }


    private void writeEntry(ZipOutputStream zip, ChatArtifact row) throws IOException {
        byte[] body = bodies.open(row);
        zip.putNextEntry(new ZipEntry(row.path()));
        zip.write(body);
        zip.closeEntry();
    }


    private static String normalizedOrMissing(String path) {
        try {
            String normalized = ArtifactReferences.normalize(path);
            if (normalized == null) {
                throw missing();
            }
            return normalized;
        } catch (ApiException ex) {
            throw missing();
        }
    }


    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }


    private static String baseName(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }


    private static ReentrantLock[] newLocks() {
        ReentrantLock[] locks = new ReentrantLock[LOCK_COUNT];
        for (int index = 0; index < LOCK_COUNT; index++) {
            locks[index] = new ReentrantLock();
        }
        return locks;
    }


    private ReentrantLock lockOf(Long userId) {
        return userLocks[Math.floorMod(Long.hashCode(userId), LOCK_COUNT)];
    }


    private ArtifactVaultItem toItem(Long ownerUserId, ArtifactVaultRow row) {
        return item(
            row.getId(),
            row.getPath(),
            row.getByteSize() + row.getPartBytes(),
            Math.toIntExact(row.getPartCount() + 1),
            row.getCreatedAt(),
            metas.open(ownerUserId, row.getConversationId(), row.getPath(), row.getVaultMeta(), row.getVaultMetaKeyId()));
    }


    /** 방금 넣은 보관본이다. 제목은 방금 암호화한 값을 다시 풀어 읽는다. */
    private ArtifactVaultItem item(
        Long id, String path, long byteSize, int fileCount, Instant vaultedAt, Long ownerUserId,
        Long conversationId, Optional<SealedText> meta) {
        return item(
            id, path, byteSize, fileCount, vaultedAt,
            meta.flatMap(sealed -> metas.open(ownerUserId, conversationId, path, sealed.content(), sealed.keyId())));
    }


    /** 이미 있던 보관본이다. */
    private ArtifactVaultItem item(
        Long id, String path, long byteSize, int fileCount, Instant vaultedAt, Long ownerUserId,
        Long conversationId, ArtifactVaultMetaRow existing) {
        return item(
            id, path, byteSize, fileCount, vaultedAt,
            metas.open(ownerUserId, conversationId, path, existing.getVaultMeta(), existing.getVaultMetaKeyId()));
    }


    private static ArtifactVaultItem item(
        Long id, String path, long byteSize, int fileCount, Instant vaultedAt, Optional<VaultLabel> meta) {
        return new ArtifactVaultItem(
            id, path, byteSize, fileCount, vaultedAt, meta.map(VaultLabel::title).orElse(null),
            meta.map(VaultLabel::description).orElse(null));
    }


    private static ApiException unsupported(String message) {
        return new ApiException(ErrorCode.ARTIFACT_VAULT_UNSUPPORTED, message);
    }


    /** 없는 번호와 남의 번호를 가르지 않는다. 가르면 번호를 훑어 남의 보관본이 있는지 알 수 있다. */
    private static ApiException missing() {
        return new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "this kept file does not exist");
    }
}
