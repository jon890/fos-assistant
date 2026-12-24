package com.bifos.assistant.browser.infra;

import java.util.Comparator;
import java.util.stream.Stream;
import java.util.Arrays;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.FileSystemLoopException;
import java.nio.file.NotDirectoryException;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 프로필 루트 아래에 프로필 키 이름의 디렉터리를 둔다.
 *
 * <p>디렉터리 이름은 키 하나뿐이라 루트 밖을 가리킬 수 없다. 지울 때는 링크를 따라가지 않는다. 디렉터리 안에 루트 밖을 가리키는 링크가
 * 있어도 링크만 지우고 가리키는 곳은 그대로 둔다.
 *
 * <p>새 프로필에는 Chrome 이 이전 세션을 이어서 열도록 {@code Default/Preferences} 를 써 둔다. 정상 종료한 뒤 다음 기동에서 세션
 * 쿠키가 돌아온다. 이미 있는 설정 파일은 Chrome 이 고쳐 쓰는 것이라 건드리지 않는다. 켤 때마다 Chrome 이 저장한 비밀번호 파일은 지운다.
 *
 * <p>브라우저 서비스의 열쇠 파일과 동작 기록은 프로필 디렉터리의 {@value #SERVICE_DIR} 아래에 있다
 * (docs/features/browser/browser-service/design.md 의 「열쇠」, 「동작 기록」). Chromium 이 같은 사용자로 돌아 브라우저를 벗어난 페이지가 그 폴더를
 * 링크로 바꿔 둘 수 있다. 열쇠는 컨테이너를 켜기 전에 쓰므로 쓰기 직전의 링크 검사로 충분하고, 브라우저가 도는 동안의 지우기는 링크를 따라가지
 * 않게 연 폴더({@link SecureDirectoryStream})를 기준으로만 한다. 그 스트림을 쓸 수 없는 파일 시스템에서는 지우지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileBrowserProfileStore implements BrowserProfileStore {

    private static final Pattern KEY = Pattern.compile("^[0-9a-f]{64}$");
    /** Chrome 의 「이전 세션 이어서 열기」 다. */
    private static final byte[] SESSION_RESTORE = "{\"session\":{\"restore_on_startup\":1}}".getBytes(StandardCharsets.UTF_8);

    /** Chrome 의 비밀번호 저장소 파일이다. 프로필 저장과 계정 저장, 그 journal 이다. */
    static final List<String> SAVED_PASSWORD_FILES = List.of(
        "Login Data", "Login Data-journal", "Login Data For Account", "Login Data For Account-journal");

    /** 이미지의 시작 스크립트가 읽는 자리다({@code browser-image/entrypoint.ts} 의 {@code SERVICE_DIR}, {@code SERVICE_KEY_FILE}). */
    static final String SERVICE_DIR = ".fos-service";
    static final String SERVICE_KEY_FILE = "key";
    static final String SERVICE_LOG_DIR = "log";
    /** 서비스 동작 기록의 보관 날수와 파일 이름이다. 이미지의 {@code browser-image/service/action-log.ts} 와 같은 경계다. */
    static final int SERVICE_LOG_KEEP_DAYS = 7;
    private static final Pattern SERVICE_LOG_FILE = Pattern.compile("^actions-(\\d{4}-\\d{2}-\\d{2})-\\d{3,}\\.jsonl$");

    private final LiveProperties<BrowserProperties> properties;


    @Override
    public void ensure(String profileKey) {
        Path dir = directory(profileKey);
        if (Files.isSymbolicLink(dir)) {
            throw new IllegalStateException("browser profile directory is a link");
        }
        try {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectories(dir.getParent());
                createOwnerOnlyDirectory(dir);
            }
            writeSessionRestore(dir);
            removeSavedPasswords(dir);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot create browser profile directory", ex);
        }
    }


    /** {@code Default/Preferences} 가 없을 때만 세션 이어가기 설정을 쓴다. 링크를 따라가지 않는다. */
    private static void writeSessionRestore(Path dir) throws IOException {
        Path defaults = dir.resolve("Default");
        if (Files.isSymbolicLink(defaults)) {
            throw new IllegalStateException("browser profile Default directory is a link");
        }
        if (!Files.isDirectory(defaults, LinkOption.NOFOLLOW_LINKS)) {
            createOwnerOnlyDirectory(defaults);
        }
        Path preferences = defaults.resolve("Preferences");
        if (Files.exists(preferences, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            writeNewOwnerOnlyFile(defaults, preferences, SESSION_RESTORE);
        } catch (FileAlreadyExistsException ex) {
            // 같은 프로필을 동시에 만든 다른 요청이 먼저 썼다
        }
    }


    /** 주인만 읽고 쓰는 파일을 새로 쓴다. {@code CREATE_NEW} 는 그 자리에 링크가 생겨 있어도 따라가지 않고 실패한다. 권한은 만들 때 함께 준다. */
    private static void writeNewOwnerOnlyFile(Path directory, Path file, byte[] bytes) throws IOException {
        Set<OpenOption> options = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = posix(directory)
            ? Files.newByteChannel(file, options, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            : Files.newByteChannel(file, options)) {
            ByteBuffer content = ByteBuffer.wrap(bytes);
            while (content.hasRemaining()) {
                channel.write(content);
            }
        }
    }


    /**
     * Chrome 이 저장한 비밀번호 파일을 지운다(docs/features/browser/in-chat-login/design.md 의 설계 DECISION17). 로그인 정보는 Control Plane 이
     * 암호문으로만 갖고 프로필에는 쿠키만 남긴다. 링크면 링크만 지우고 따라가지 않는다. Chrome 이 고쳐 쓰는 설정 파일은 건드리지 않는다.
     */
    private static void removeSavedPasswords(Path dir) throws IOException {
        Path defaults = dir.resolve("Default");
        for (String name : SAVED_PASSWORD_FILES) {
            Files.deleteIfExists(defaults.resolve(name));
        }
    }


    /** 권한을 만들 때 함께 준다. 같은 자리를 동시에 만든 다른 요청이 먼저 만들었으면 그 디렉터리를 그대로 쓴다. */
    private static void createOwnerOnlyDirectory(Path dir) throws IOException {
        try {
            if (posix(dir.getParent())) {
                Files.createDirectory(
                    dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } else {
                Files.createDirectory(dir);
            }
        } catch (FileAlreadyExistsException ex) {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("browser profile directory is not a directory", ex);
            }
        }
    }


    private static boolean posix(Path dir) throws IOException {
        return Files.getFileStore(dir).supportsFileAttributeView("posix");
    }


    @Override
    public void delete(String profileKey) {
        deleteTree(directory(profileKey));
    }


    private static void deleteTree(Path dir) {
        try {
            if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                // 링크나 파일이면 그것만 지운다. 가리키는 곳을 따라가지 않는다
                Files.delete(dir);
                return;
            }
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }


                @Override
                public FileVisitResult postVisitDirectory(Path visited, IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(visited);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot delete browser profile directory", ex);
        }
    }


    @Override
    public void writeServiceKey(String profileKey, String keyLine) {
        Path service = directory(profileKey).resolve(SERVICE_DIR);
        if (Files.isSymbolicLink(service)) {
            throw new IllegalStateException("browser service directory is a link");
        }
        try {
            if (!Files.isDirectory(service, LinkOption.NOFOLLOW_LINKS)) {
                createOwnerOnlyDirectory(service);
            }
            Path key = service.resolve(SERVICE_KEY_FILE);
            // 링크면 링크만 지운다. 옛 이미지는 열쇠 파일을 지우지 않아 앞 컨테이너의 것이 남아 있을 수 있다
            Files.deleteIfExists(key);
            writeNewOwnerOnlyFile(service, key, keyLine.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot write browser service key", ex);
        }
    }


    @Override
    public void deleteServiceKey(String profileKey) {
        try (DirectoryStream<Path> profile = Files.newDirectoryStream(directory(profileKey))) {
            Optional<SecureDirectoryStream<Path>> service = child(profile, SERVICE_DIR);
            if (service.isEmpty()) {
                return;
            }
            try (SecureDirectoryStream<Path> opened = service.get()) {
                opened.deleteFile(Path.of(SERVICE_KEY_FILE));
            }
        } catch (NoSuchFileException ex) {
            // 프로필이나 열쇠 파일이 이미 없다. 시작 스크립트가 읽고 지웠다
        } catch (IOException ex) {
            log.warn("browser service key removal failed error={}", ex.getClass().getSimpleName());
        }
    }


    @Override
    public int pruneServiceLogs(String profileKey, LocalDate todayUtc) {
        LocalDate oldestKept = todayUtc.minusDays(SERVICE_LOG_KEEP_DAYS);
        int removed = 0;
        try (DirectoryStream<Path> profile = Files.newDirectoryStream(directory(profileKey))) {
            Optional<SecureDirectoryStream<Path>> service = child(profile, SERVICE_DIR);
            if (service.isEmpty()) {
                return 0;
            }
            try (SecureDirectoryStream<Path> opened = service.get();
                SecureDirectoryStream<Path> logs = opened.newDirectoryStream(Path.of(SERVICE_LOG_DIR), LinkOption.NOFOLLOW_LINKS)) {
                for (Path entry : logs) {
                    Path name = entry.getFileName();
                    if (expired(name.toString(), oldestKept) && deleted(logs, name)) {
                        removed++;
                    }
                }
            }
        } catch (IOException ex) {
            // 폴더가 없거나 링크다. 링크를 따라가지 않고 그대로 둔다
            log.debug("browser service log pruning skipped kind={}", ex.getClass().getSimpleName());
        }
        return removed;
    }


    /** 기록의 전체 상한이다. 이미지의 {@code browser-image/service/action-log.ts} 와 같다. 이보다 큰 파일은 서비스가 쓴 것이 아니므로 옮기지 않고, 사용자별 보관 자리도 이만큼만 남긴다. */
    private static final long KEPT_LOG_MAX_BYTES = 16L * 1024 * 1024;
    /** 사용자별로 보관하는 동작 기록의 폴더다. 프로필 키와 모양이 달라 프로필로 읽히지 않는다. */
    static final String KEPT_LOG_DIR = "service-logs";


    @Override
    public void keepServiceLogs(String profileKey, Long userId) {
        try (DirectoryStream<Path> profile = Files.newDirectoryStream(directory(profileKey))) {
            Optional<SecureDirectoryStream<Path>> service = child(profile, SERVICE_DIR);
            if (service.isEmpty()) {
                return;
            }
            try (SecureDirectoryStream<Path> opened = service.get();
                SecureDirectoryStream<Path> logs = opened.newDirectoryStream(Path.of(SERVICE_LOG_DIR), LinkOption.NOFOLLOW_LINKS)) {
                Path kept = keptDirectory(userId);
                for (Path entry : logs) {
                    Path name = entry.getFileName();
                    if (SERVICE_LOG_FILE.matcher(name.toString()).matches()) {
                        keep(logs, name, kept.resolve(name + "." + profileKey));
                    }
                }
            }
        } catch (NoSuchFileException | NotDirectoryException ex) {
            // 켠 적이 없어 기록이 없거나 기록 폴더 자리가 폴더가 아니다
        } catch (FileSystemLoopException ex) {
            log.warn("browser service log folder is a link");
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot keep browser service logs", ex);
        }
    }


    /** 연 폴더를 기준으로 링크를 따라가지 않고 읽어 새 파일로 쓴다. 앞서 쓰다 만 파일은 지우고 다시 쓴다. */
    private static void keep(SecureDirectoryStream<Path> logs, Path name, Path target) throws IOException {
        BasicFileAttributes found = logs.getFileAttributeView(name, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).readAttributes();
        if (!found.isRegularFile() || found.size() > KEPT_LOG_MAX_BYTES) {
            return;
        }
        Files.deleteIfExists(target);
        try (SeekableByteChannel source = logs.newByteChannel(name, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            ByteBuffer content = ByteBuffer.allocate((int) found.size());
            while (content.hasRemaining() && source.read(content) >= 0) {
                // 파일 크기만큼만 읽는다
            }
            writeNewOwnerOnlyFile(target.getParent(), target, Arrays.copyOf(content.array(), content.position()));
        }
    }


    @Override
    public void pruneKeptLogs(LocalDate todayUtc) {
        Path root = root().resolve(KEPT_LOG_DIR);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        LocalDate oldestKept = todayUtc.minusDays(SERVICE_LOG_KEEP_DAYS);
        try (DirectoryStream<Path> users = Files.newDirectoryStream(root)) {
            for (Path user : users) {
                pruneKept(user, oldestKept);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot prune kept browser service logs", ex);
        }
    }


    /** 날짜가 지난 파일을 지우고, 최근 것부터 세어 상한을 넘긴 오래된 파일도 지운다. */
    private static void pruneKept(Path user, LocalDate oldestKept) throws IOException {
        List<Path> newestFirst;
        try (Stream<Path> files = Files.list(user)) {
            newestFirst = files.sorted(Comparator.comparing(Path::getFileName).reversed()).toList();
        }
        long total = 0;
        for (Path file : newestFirst) {
            String name = file.getFileName().toString();
            total += Files.size(file);
            if (total > KEPT_LOG_MAX_BYTES || expired(name.substring(0, Math.max(0, name.lastIndexOf('.'))), oldestKept)) {
                Files.deleteIfExists(file);
            }
        }
    }


    @Override
    public void deleteKeptLogs(Long userId) {
        deleteTree(root().resolve(KEPT_LOG_DIR).resolve(String.valueOf(userId)));
    }


    private Path keptDirectory(Long userId) throws IOException {
        Path root = root().resolve(KEPT_LOG_DIR);
        createOwnerOnlyDirectory(root);
        Path owned = root.resolve(String.valueOf(userId));
        createOwnerOnlyDirectory(owned);
        return owned;
    }


    /** 연 폴더 바로 아래의 폴더를 링크를 따라가지 않고 연다. 그렇게 열 수 없는 파일 시스템이면 비어 있다. */
    private static Optional<SecureDirectoryStream<Path>> child(DirectoryStream<Path> parent, String name) throws IOException {
        if (parent instanceof SecureDirectoryStream<Path> secure) {
            return Optional.of(secure.newDirectoryStream(Path.of(name), LinkOption.NOFOLLOW_LINKS));
        }
        return Optional.empty();
    }


    /** 이름의 날짜가 남길 가장 오래된 날보다 앞인가. 이름이 기록 파일 모양이 아니거나 날짜가 아니면 거짓이다. */
    private static boolean expired(String name, LocalDate oldestKept) {
        Matcher matcher = SERVICE_LOG_FILE.matcher(name);
        if (!matcher.matches()) {
            return false;
        }
        try {
            return LocalDate.parse(matcher.group(1)).isBefore(oldestKept);
        } catch (DateTimeParseException ex) {
            return false;
        }
    }


    private static boolean deleted(SecureDirectoryStream<Path> directory, Path name) {
        try {
            directory.deleteFile(name);
            return true;
        } catch (NoSuchFileException ex) {
            // 서비스가 같은 파일을 먼저 지웠다
            return false;
        } catch (IOException ex) {
            log.warn("browser service log removal failed error={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private Path directory(String profileKey) {
        if (profileKey == null || !KEY.matcher(profileKey).matches()) {
            throw new IllegalArgumentException("browser profile key is not valid");
        }
        return root().resolve(profileKey);
    }


    private Path root() {
        String root = properties.current().profileRoot();
        if (root == null || root.isBlank()) {
            throw new IllegalStateException("assistant.browser.profile-root is not configured");
        }
        return Path.of(root).toAbsolutePath().normalize();
    }
}
