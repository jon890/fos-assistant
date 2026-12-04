package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactBundle;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactBundleFile;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactFile;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactBundleRejectedException;
import com.bifos.assistant.chat.artifact.domain.ArtifactReferences;
import com.bifos.assistant.chat.artifact.domain.LinkImageRejectedException;
import com.bifos.assistant.chat.artifact.infra.LinkImage;
import com.bifos.assistant.chat.artifact.infra.LinkImageFetcher;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 보관할 파일과 그 파일이 부르는 파일을 대화 폴더에서 찾아 묶음으로 훑고, 저장할 때 다시 읽는다(#530 PR 2).
 *
 * <p>외부로 나가는 이미지 참조는 공개 주소에서 받은 파일로 바꾼다. 바꾼 본문과 받은 이미지는 보관할 때까지 둔다.
 */
@Service
@RequiredArgsConstructor
public class ArtifactBundleReader {

    private static final Duration DOWNLOAD_BUDGET = Duration.ofSeconds(15);
    private static final int MAX_EXTERNAL_IMAGES = 16;
    private static final String EXTERNAL_FOLDER = "_vault_external/";
    private static final Map<String, String> IMAGE_EXTENSION = Map.of(
        "image/png", ".png", "image/jpeg", ".jpg", "image/gif", ".gif", "image/webp", ".webp");

    private final ArtifactService artifacts;
    private final LinkImageFetcher images;


    /**
     * 대화 폴더의 파일 하나에서 시작해 묶음을 훑는다. 보관할 본문의 크기와 해시를 정한다.
     *
     * @param rootPath 고른 상대 경로({@link ArtifactReferences#normalize} 를 거친 것)
     */
    public ArtifactBundle scan(Long conversationId, String rootPath, ArtifactVaultProperties limits) {
        requireVaultable(rootPath);
        byte[] rootBytes = readRoot(conversationId, rootPath, limits.maxFileBytes());
        BundleScan scan = new BundleScan(limits);
        scan.addBytes(rootBytes.length, rootPath);
        ArtifactBundleFile root = scan.inspect(rootPath, rootBytes);
        String rootFingerprint = ArtifactVaultBodies.fingerprint(
            conversationId, rootPath, root.rewritten() == null ? rootBytes : root.rewritten());

        Set<String> seen = new HashSet<>();
        seen.add(rootPath);
        List<ArtifactBundleFile> parts = new ArrayList<>();
        while (!scan.queue.isEmpty()) {
            String path = scan.queue.removeFirst();
            if (!seen.add(path)) {
                continue;
            }
            scan.addFile(path);
            requireVaultable(path);
            byte[] bytes = readPart(conversationId, path, limits.maxFileBytes());
            scan.addBytes(bytes.length, path);
            parts.add(scan.inspect(path, bytes));
        }
        for (ArtifactBundleFile downloaded : scan.downloads.values()) {
            if (seen.contains(downloaded.path())) {
                throw new ArtifactBundleRejectedException("reserved_path", downloaded.path());
            }
            parts.add(downloaded);
        }
        parts.sort(Comparator.comparing(ArtifactBundleFile::path));
        List<String> entries = parts.stream().map(part -> part.path() + "\0" + part.sha256()).toList();
        return new ArtifactBundle(
            conversationId, root, List.copyOf(parts), ArtifactVaultBodies.bundleFingerprint(rootFingerprint, entries));
    }


    /**
     * 훑은 파일 하나를 저장하려고 다시 읽는다. 사이에 바뀌었거나 지워졌으면 묶음 전체를 거절한다.
     *
     * <p>원본 정리가 보관 도중에 파일을 지워도 일부만 남지 않는 근거다. 부르는 쪽은 이 거절로 트랜잭션을 되돌린다.
     */
    public byte[] reread(Long conversationId, ArtifactBundleFile file, long maxFileBytes) {
        if (file.rewritten() != null && file.originalSha256() == null) {
            return file.rewritten();
        }
        byte[] bytes = readPart(conversationId, file.path(), maxFileBytes);
        String expectedHash = file.originalSha256() == null ? file.sha256() : file.originalSha256();
        if (!ArtifactVaultBodies.sha256Hex(bytes).equals(expectedHash)) {
            throw new ArtifactBundleRejectedException("changed_file", file.path());
        }
        return file.rewritten() == null ? bytes : file.rewritten();
    }


    static String requireVaultableRoot(String path) {
        String normalized = ArtifactReferences.normalize(path);
        if (normalized == null) {
            throw new ArtifactBundleRejectedException("invalid_path", path);
        }
        requireVaultable(normalized);
        return normalized;
    }


    /** 보관할 수 있는 형식(HTML, CSS, 사진)인지 본다. 형식은 결과물을 내주는 형식과 같다. */
    private static void requireVaultable(String path) {
        if (path == null || ArtifactStore.contentTypeOf(path).isEmpty()) {
            throw new ArtifactBundleRejectedException("unsupported_file", path);
        }
    }


    /** 확장자로 정한 형식이다. 글자 집합은 뗀다. */
    static String contentTypeOf(String path) {
        String full = ArtifactStore.contentTypeOf(path).orElseThrow();
        int semicolon = full.indexOf(';');
        return (semicolon < 0 ? full : full.substring(0, semicolon)).strip();
    }


    private final class BundleScan {

        private final ArtifactVaultProperties limits;
        private final Deque<String> queue = new ArrayDeque<>();
        private final Map<String, ArtifactBundleFile> downloads = new HashMap<>();
        private int count = 1;
        private long total;
        private long downloadStarted;


        private BundleScan(ArtifactVaultProperties limits) {
            this.limits = limits;
        }


        private ArtifactBundleFile inspect(String path, byte[] bytes) {
            String type = contentTypeOf(path);
            String sha256 = ArtifactVaultBodies.sha256Hex(bytes);
            if (!type.startsWith("text/")) {
                return new ArtifactBundleFile(path, bytes.length, sha256);
            }
            String text = decode(path, bytes);
            String rewritten = type.equals("text/css")
                ? ArtifactReferences.rewriteCss(text, (address, image) -> reference(path, address, image))
                : ArtifactReferences.rewriteHtml(text, (address, image) -> reference(path, address, image));
            if (text.equals(rewritten)) {
                return new ArtifactBundleFile(path, bytes.length, sha256);
            }
            byte[] stored = rewritten.getBytes(StandardCharsets.UTF_8);
            checkFileSize(stored.length, path);
            addBytes(stored.length - bytes.length, path);
            return new ArtifactBundleFile(path, stored.length, ArtifactVaultBodies.sha256Hex(stored), stored, sha256);
        }


        private String reference(String path, String address, boolean image) {
            String source = address.strip();
            if (image && source.regionMatches(true, 0, "http:", 0, 5)) {
                throw new ArtifactBundleRejectedException("image_https_required", address);
            }
            if (!image || !(source.regionMatches(true, 0, "https://", 0, 8) || source.startsWith("//"))) {
                String local = ArtifactReferences.resolve(path, address);
                if (local != null) {
                    queue.addLast(local);
                }
                return null;
            }
            ArtifactBundleFile downloaded = downloads.computeIfAbsent(source, this::download);
            int depth = (int)path.chars().filter(character -> character == '/').count();
            return "../".repeat(depth) + downloaded.path();
        }


        private ArtifactBundleFile download(String address) {
            if (downloads.size() >= MAX_EXTERNAL_IMAGES) {
                throw new ArtifactBundleRejectedException("too_many_images", address);
            }
            addFile(address);
            if (downloadStarted == 0) {
                downloadStarted = System.nanoTime();
            }
            Duration remaining = DOWNLOAD_BUDGET.minusNanos(System.nanoTime() - downloadStarted);
            if (remaining.isNegative() || remaining.isZero()) {
                throw new ArtifactBundleRejectedException("download_timeout", address);
            }
            var uri = PublicAddresses.resolve(URI.create("https://example.invalid"), address)
                .orElseThrow(() -> new ArtifactBundleRejectedException("outside_address", address));
            LinkImage image;
            try {
                image = images.fetchDirect(uri, remaining);
            } catch (LinkImageRejectedException ex) {
                throw new ArtifactBundleRejectedException("image_" + ex.reason().name().toLowerCase(Locale.ROOT), address);
            }
            String extension = IMAGE_EXTENSION.get(image.contentType());
            if (extension == null) {
                throw new ArtifactBundleRejectedException("image_no_image", address);
            }
            byte[] bytes = image.bytes();
            checkFileSize(bytes.length, address);
            addBytes(bytes.length, address);
            String path = EXTERNAL_FOLDER + ArtifactVaultBodies.sha256Hex(address.getBytes(StandardCharsets.UTF_8)) + extension;
            return new ArtifactBundleFile(path, bytes.length, ArtifactVaultBodies.sha256Hex(bytes), bytes, null);
        }


        private void checkFileSize(long size, String reference) {
            if (size > limits.maxFileBytes()) {
                throw new ArtifactBundleRejectedException("file_too_large", reference);
            }
        }


        private void addFile(String reference) {
            if (++count > limits.maxBundleFiles()) {
                throw new ArtifactBundleRejectedException("too_many_files", reference);
            }
        }


        private void addBytes(long size, String reference) {
            total += size;
            if (total > limits.maxBundleBytes()) {
                throw new ArtifactBundleRejectedException("bundle_too_large", reference);
            }
        }
    }


    /** 뿌리는 PR 1 과 같이 없으면 없는 결과물로 답한다. */
    private byte[] readRoot(Long conversationId, String path, long limit) {
        ArtifactFile file = artifacts.find(conversationId, path);
        if (file.byteSize() > limit) {
            throw new ArtifactBundleRejectedException("file_too_large", path);
        }
        return read(file, path, limit);
    }


    /** 부르는 파일이 없거나 보관 기간이 지나 지워졌으면 묶음 전체를 거절한다. */
    private byte[] readPart(Long conversationId, String path, long limit) {
        ArtifactFile file;
        try {
            file = artifacts.find(conversationId, path);
        } catch (ApiException ex) {
            throw missingOr(ex, path);
        }
        if (file.byteSize() > limit) {
            throw new ArtifactBundleRejectedException("file_too_large", path);
        }
        try {
            return read(file, path, limit);
        } catch (ApiException ex) {
            throw missingOr(ex, path);
        }
    }


    private byte[] read(ArtifactFile file, String path, long limit) {
        try (InputStream in = artifacts.open(file)) {
            byte[] bytes = in.readNBytes((int)limit + 1);
            if (bytes.length > limit) {
                throw new ArtifactBundleRejectedException("file_too_large", path);
            }
            return bytes;
        } catch (IOException ex) {
            throw new UncheckedIOException("could not read an artifact to vault", ex);
        }
    }


    private static ApiException missingOr(ApiException ex, String path) {
        if (ex.code() == ErrorCode.ARTIFACT_NOT_FOUND || ex.code() == ErrorCode.ARTIFACT_GONE) {
            return new ArtifactBundleRejectedException("missing_file", path);
        }
        return ex;
    }


    private static String decode(String path, byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        } catch (CharacterCodingException ex) {
            throw new ArtifactBundleRejectedException("invalid_text", path);
        }
    }
}
