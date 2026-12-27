package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.config.LiveProperties;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileBrowserProfileStoreTest {

    private static final String KEY = "0123456789abcdef".repeat(4);

    @TempDir
    Path temp;

    private Path root;
    private FileBrowserProfileStore store;


    @BeforeEach
    void setUp() {
        root = temp.resolve("profiles");
        store = new FileBrowserProfileStore(LiveProperties.fixed(
            BrowserProperties.class,
            new BrowserProperties(
                false,
                null,
                null,
                null,
                null,
                root.toString(),
                null,
                null,
                1024,
                null,
                null,
                null,
                2,
                Duration.ofMinutes(10),
                Duration.ofSeconds(30),
                Duration.ofMinutes(30),
                Duration.ofMinutes(30),
                null, Duration.ofSeconds(10), 4, null)));
    }


    @Test
    @DisplayName("만들면 키 이름의 디렉터리가 주인만 쓰는 권한으로 생기고 다시 만들어도 그대로다")
    void ensuresOwnerOnlyDirectory() throws Exception {
        store.ensure(KEY);
        Files.writeString(root.resolve(KEY).resolve("Cookies"), "x");

        store.ensure(KEY);

        Path dir = root.resolve(KEY);
        assertThat(dir).isDirectory();
        assertThat(dir.resolve("Cookies")).exists();
        if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)))
                .isEqualTo("rwx------");
        }
    }


    @Test
    @DisplayName("새 프로필에는 이전 세션을 이어서 여는 설정 파일을 주인만 읽는 권한으로 써 둔다")
    void writesSessionRestorePreferences() throws Exception {
        store.ensure(KEY);

        Path preferences = root.resolve(KEY).resolve("Default/Preferences");
        assertThat(preferences).hasContent("{\"session\":{\"restore_on_startup\":1}}");
        if (Files.getFileStore(preferences).supportsFileAttributeView("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(preferences)))
                .isEqualTo("rw-------");
        }
    }


    @Test
    @DisplayName("설정 파일이 이미 있으면 내용을 그대로 두고, 설정 파일이 없던 기존 프로필에는 써 둔다")
    void keepsExistingPreferences() throws Exception {
        Files.createDirectories(root.resolve(KEY).resolve("Default"));
        store.ensure(KEY);
        Path preferences = root.resolve(KEY).resolve("Default/Preferences");
        assertThat(preferences).exists();

        Files.writeString(preferences, "{\"chrome\":\"owned\"}");
        store.ensure(KEY);

        assertThat(preferences).hasContent("{\"chrome\":\"owned\"}");
    }


    @Test
    @DisplayName("설정 파일 자리의 링크를 따라가지 않아 링크가 가리키는 파일은 그대로다")
    void doesNotFollowPreferencesLink() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("target"), "keep");
        Files.createDirectories(root.resolve(KEY).resolve("Default"));
        Files.createSymbolicLink(root.resolve(KEY).resolve("Default/Preferences"), outside.resolve("target"));

        store.ensure(KEY);

        assertThat(outside.resolve("target")).hasContent("keep");
    }


    @Test
    @DisplayName("Default 자리가 링크면 만들기를 거절하고 링크가 가리키는 곳에 쓰지 않는다")
    void doesNotWriteThroughLinkedDefault() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.createDirectories(root.resolve(KEY));
        Files.createSymbolicLink(root.resolve(KEY).resolve("Default"), outside);

        assertThatThrownBy(() -> store.ensure(KEY)).isInstanceOf(IllegalStateException.class);

        assertThat(outside.resolve("Preferences")).doesNotExist();
    }


    @Test
    @DisplayName("같은 프로필을 동시에 만들어도 모두 성공하고 설정 파일은 하나다")
    void ensuresConcurrently() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier start = new CyclicBarrier(threads);
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    store.ensure(KEY);
                    return null;
                }));
            }
            for (Future<?> result : results) {
                result.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(root.resolve(KEY).resolve("Default/Preferences"))
            .hasContent("{\"session\":{\"restore_on_startup\":1}}");
    }


    @Test
    @DisplayName("지우면 디렉터리를 통째로 지우고 없는 디렉터리를 지워도 성공이다")
    void deletesWholeDirectory() throws Exception {
        store.ensure(KEY);
        Files.createDirectories(root.resolve(KEY).resolve("Default/Cache"));
        Files.writeString(root.resolve(KEY).resolve("Default/Cache/data"), "x");

        store.delete(KEY);
        store.delete(KEY);

        assertThat(root.resolve(KEY)).doesNotExist();
    }


    @Test
    @DisplayName("지울 때 디렉터리 안의 링크를 따라가지 않아 링크가 가리키는 곳은 남는다")
    void deletesWithoutFollowingLinks() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("keep.txt"), "keep");
        store.ensure(KEY);
        Files.createSymbolicLink(root.resolve(KEY).resolve("escape"), outside);

        store.delete(KEY);

        assertThat(root.resolve(KEY)).doesNotExist();
        assertThat(outside.resolve("keep.txt")).hasContent("keep");
    }


    @Test
    @DisplayName("키 자리에 링크가 있으면 링크만 지우고 만들기는 거절한다")
    void treatsLinkedProfileAsLinkOnly() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("keep.txt"), "keep");
        Files.createDirectories(root);
        Files.createSymbolicLink(root.resolve(KEY), outside);

        assertThatThrownBy(() -> store.ensure(KEY)).isInstanceOf(IllegalStateException.class);

        store.delete(KEY);
        assertThat(Files.exists(root.resolve(KEY), LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(outside.resolve("keep.txt")).hasContent("keep");
    }


    @Test
    @DisplayName("소문자 16진수 64자리가 아닌 키는 만들기와 지우기 모두 거절한다")
    void rejectsMalformedKeys() {
        for (String key : new String[] {"../" + KEY.substring(3), KEY.toUpperCase(), KEY.substring(1), "", null}) {
            assertThatThrownBy(() -> store.ensure(key)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.delete(key)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(root).doesNotExist();
    }


    @Test
    @DisplayName("켤 때마다 Chrome 이 저장한 비밀번호 파일을 지우고, 그 자리의 링크는 링크만 지워 가리키는 파일은 그대로 둔다")
    void removesSavedPasswordFiles() throws Exception {
        store.ensure(KEY);
        Path defaults = root.resolve(KEY).resolve("Default");
        Files.writeString(defaults.resolve("Login Data"), "synthetic");
        Files.writeString(defaults.resolve("Login Data-journal"), "synthetic");
        Files.writeString(defaults.resolve("Login Data For Account"), "synthetic");
        Files.writeString(defaults.resolve("Cookies"), "synthetic");
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path target = Files.writeString(outside.resolve("target"), "keep");
        Files.createSymbolicLink(defaults.resolve("Login Data For Account-journal"), target);

        store.ensure(KEY);

        for (String name : FileBrowserProfileStore.SAVED_PASSWORD_FILES) {
            assertThat(defaults.resolve(name)).doesNotExist();
            assertThat(Files.isSymbolicLink(defaults.resolve(name))).isFalse();
        }
        assertThat(defaults.resolve("Cookies")).exists();
        assertThat(target).hasContent("keep");
    }


    @Test
    @DisplayName("열쇠 파일을 주인만 읽는 권한으로 쓰고, 남아 있던 파일은 새 내용으로 바꾼다")
    void writesServiceKeyOwnerOnlyAndReplacesLeftover() throws Exception {
        store.ensure(KEY);

        store.writeServiceKey(KEY, "first\n");
        store.writeServiceKey(KEY, "second\n");

        Path service = root.resolve(KEY).resolve(".fos-service");
        Path key = service.resolve("key");
        assertThat(key).hasContent("second\n");
        if (Files.getFileStore(key).supportsFileAttributeView("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(key))).isEqualTo("rw-------");
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(service))).isEqualTo("rwx------");
        }
    }


    @Test
    @DisplayName("서비스 폴더가 링크면 열쇠 쓰기를 거절하고 링크가 가리키는 곳에 쓰지 않는다")
    void doesNotWriteServiceKeyThroughLinkedDirectory() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        store.ensure(KEY);
        Files.createSymbolicLink(root.resolve(KEY).resolve(".fos-service"), outside);

        assertThatThrownBy(() -> store.writeServiceKey(KEY, "secret\n"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageNotContaining("secret");

        assertThat(outside.resolve("key")).doesNotExist();
    }


    @Test
    @DisplayName("열쇠 파일 자리가 링크면 링크만 지우고 새로 써서 링크가 가리키는 파일은 그대로다")
    void replacesLinkedServiceKeyWithoutFollowing() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("target"), "keep");
        store.ensure(KEY);
        Files.createDirectories(root.resolve(KEY).resolve(".fos-service"));
        Files.createSymbolicLink(root.resolve(KEY).resolve(".fos-service/key"), outside.resolve("target"));

        store.writeServiceKey(KEY, "fresh\n");

        assertThat(outside.resolve("target")).hasContent("keep");
        assertThat(root.resolve(KEY).resolve(".fos-service/key")).isRegularFile().hasContent("fresh\n");
    }


    @Test
    @DisplayName("남은 열쇠 파일을 지우고, 없거나 프로필이 없어도 예외 없이 끝난다")
    void deletesServiceKey() throws Exception {
        store.deleteServiceKey(KEY);
        store.ensure(KEY);
        store.deleteServiceKey(KEY);
        store.writeServiceKey(KEY, "line\n");

        store.deleteServiceKey(KEY);
        store.deleteServiceKey(KEY);

        assertThat(root.resolve(KEY).resolve(".fos-service/key")).doesNotExist();
    }


    @Test
    @DisplayName("서비스 폴더가 링크면 열쇠 지우기가 링크가 가리키는 곳의 파일을 지우지 않는다")
    void doesNotDeleteServiceKeyThroughLinkedDirectory() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("key"), "keep");
        store.ensure(KEY);
        Files.createSymbolicLink(root.resolve(KEY).resolve(".fos-service"), outside);

        store.deleteServiceKey(KEY);

        assertThat(outside.resolve("key")).hasContent("keep");
    }


    @Test
    @DisplayName("기록 파일은 이름의 날짜가 8일 지난 것만 지우고 7일째와 모양이 다른 이름은 남긴다")
    void prunesServiceLogsOlderThanSevenDays() throws Exception {
        Path logs = Files.createDirectories(root.resolve(KEY).resolve(".fos-service/log"));
        for (String name : List.of(
            "actions-2026-12-01-001.jsonl", "actions-2026-12-01-002.jsonl", "actions-2026-12-02-001.jsonl",
            "actions-2026-12-09-001.jsonl", "actions-2026-11-01.jsonl", "notes-2026-11-01-001.jsonl",
            "actions-2026-13-40-001.jsonl")) {
            Files.writeString(logs.resolve(name), "{}");
        }

        int removed = store.pruneServiceLogs(KEY, LocalDate.parse("2026-12-09"));

        assertThat(removed).isEqualTo(2);
        try (var remaining = Files.list(logs)) {
            assertThat(remaining.map(file -> file.getFileName().toString())).containsExactlyInAnyOrder(
                "actions-2026-12-02-001.jsonl", "actions-2026-12-09-001.jsonl", "actions-2026-11-01.jsonl",
                "notes-2026-11-01-001.jsonl", "actions-2026-13-40-001.jsonl");
        }
    }


    @Test
    @DisplayName("기록 폴더나 서비스 폴더가 링크면 가리키는 곳의 기록 파일을 지우지 않고, 폴더가 없으면 0 이다")
    void doesNotPruneThroughLinks() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside/log"));
        Files.writeString(outside.resolve("actions-2026-01-01-001.jsonl"), "{}");
        LocalDate today = LocalDate.parse("2026-12-09");
        assertThat(store.pruneServiceLogs(KEY, today)).as("프로필 없음").isZero();
        store.ensure(KEY);
        assertThat(store.pruneServiceLogs(KEY, today)).as("서비스 폴더 없음").isZero();

        Path service = Files.createDirectories(root.resolve(KEY).resolve(".fos-service"));
        Files.createSymbolicLink(service.resolve("log"), outside);
        assertThat(store.pruneServiceLogs(KEY, today)).as("기록 폴더가 링크").isZero();

        Files.delete(service.resolve("log"));
        Files.delete(service);
        Files.createSymbolicLink(service, outside.getParent());
        assertThat(store.pruneServiceLogs(KEY, today)).as("서비스 폴더가 링크").isZero();

        assertThat(outside.resolve("actions-2026-01-01-001.jsonl")).exists();
    }


    @Test
    @DisplayName("프로필을 지우면 서비스의 동작 기록 파일과 열쇠 파일도 함께 사라진다")
    void deletesServiceFilesWithProfile() throws Exception {
        store.ensure(KEY);
        store.writeServiceKey(KEY, "secret\n");
        Path logs = Files.createDirectories(root.resolve(KEY).resolve(".fos-service/log"));
        Files.writeString(logs.resolve("actions-2026-12-09-001.jsonl"), "{}");

        store.delete(KEY);

        assertThat(root.resolve(KEY)).doesNotExist();
    }
}
