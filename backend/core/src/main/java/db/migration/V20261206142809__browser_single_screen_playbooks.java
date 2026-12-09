package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 앞 배포 그대로인 작업 지식은 새 안내로 바꾸고 관리자가 편집한 파일은 이동 도구 이름만 바꾼다. */
@Slf4j
public class V20261206142809__browser_single_screen_playbooks extends BaseJavaMigration {
    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-single-screen-20261206142809";
    private static final String FILES = """
        SELECT id, document_key, content, revision FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL AND task_proposal IS NULL
        """;
    private static final String KEEP_REVISION = """
        INSERT INTO memory_revision
            (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, document_key, status,
             title, content, summary, retrieval, data_key_id, changed_by_user_id, reason, changed_at)
        SELECT id, revision, 'UPDATED', scope, owner_user_id, group_id, collection, entry_type, document_key, status,
               title, content, summary, retrieval, data_key_id, NULL, NULL, CURRENT_TIMESTAMP
          FROM memory WHERE id = ? AND revision = ?
        """;
    private static final String REPLACE = """
        UPDATE memory SET content = ?, revision = revision + 1, failure_count = 0, updated_at = CURRENT_TIMESTAMP
         WHERE id = ? AND revision = ?
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        resources().forEach((key, content) -> {
            crc.update(key.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection(), resources());
    }


    /** 전체 사이트를 먼저 검사한 뒤 Flyway가 소유한 트랜잭션 안에서 본문과 이력을 함께 갱신한다. */
    public static void apply(Connection connection, Map<String, String> replacements) throws SQLException {
        Map<String, Map<String, String>> originals = new TreeMap<>(V20261206142748__SeedBrowserPlaybook.cleanups());
        originals.put(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, V20261206142748__SeedBrowserPlaybook.seed()));
        Map<String, Map<String, String>> sites = new TreeMap<>();
        Map<String, Stored> rowsByKey = new HashMap<>();
        try (var select = connection.prepareStatement(FILES); var rows = select.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString("document_key");
                String before = rows.getString("content");
                rowsByKey.put(key, new Stored(rows.getLong("id"), rows.getInt("revision")));
                sites.computeIfAbsent(PlaybookFormat.siteOf(key), unused -> new HashMap<>()).put(PlaybookFormat.pathOf(key), before);
            }
        }
        Map<String, String> changes = new TreeMap<>();
        int invalidSites = 0;
        long remaining = 0;
        for (var entry : sites.entrySet()) {
            String site = entry.getKey();
            Map<String, String> files = entry.getValue();
            if (!validBefore(site, files)) {
                invalidSites++;
                continue;
            }
            Map<String, String> after = new HashMap<>();
            for (var file : files.entrySet()) {
                String key = PlaybookFormat.documentKey(site, file.getKey());
                String before = file.getValue();
                String next = before.equals(originals.getOrDefault(site, Map.of()).get(file.getKey())) && replacements.containsKey(key)
                    ? replacements.get(key) : before.replace("browser_tab_open", "browser_page_open");
                after.put(file.getKey(), next);
                remaining += next.lines().filter(line -> line.contains("browser_tabs") || line.contains("browser_tab_close")).count();
                if (!before.equals(next)) {
                    changes.put(key, next);
                }
            }
            validate(site, after);
        }
        try (var keep = connection.prepareStatement(KEEP_REVISION); var update = connection.prepareStatement(REPLACE)) {
            for (var change : changes.entrySet()) {
                Stored row = rowsByKey.get(change.getKey());
                keep.setLong(1, row.id());
                keep.setInt(2, row.revision());
                update.setString(1, change.getValue());
                update.setLong(2, row.id());
                update.setInt(3, row.revision());
                if (keep.executeUpdate() != 1 || update.executeUpdate() != 1) {
                    throw new SQLException("작업 지식의 버전이 바뀌었습니다");
                }
            }
        }
        if (invalidSites > 0) {
            log.warn("기존 형식 오류로 보존한 작업 지식 사이트 수={}", invalidSites);
        }
        if (remaining > 0) {
            log.warn("없어진 브라우저 도구가 남은 작업 지식 줄 수={}", remaining);
        }
    }


    private static boolean validBefore(String site, Map<String, String> files) {
        if (files.containsKey(null) || files.containsValue(null)) {
            return false;
        }
        try {
            validate(site, files);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }


    private static void validate(String site, Map<String, String> files) {
        PlaybookFormat.parse(site, files);
        files.forEach((path, content) -> PlaybookFormat.validateContent(site + "/" + path, content));
    }


    private record Stored(long id, int revision) {
    }


    private static Map<String, String> resources() {
        Map<String, String> result = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142809__browser_single_screen_playbooks.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/*" + SUFFIX + "/**/*.md")) {
                String url = resource.getURL().toExternalForm();
                String file = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length());
                int end = file.indexOf(SUFFIX + "/");
                String key = PlaybookFormat.documentKey(file.substring(0, end), file.substring(end + SUFFIX.length() + 1));
                result.put(key, resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("화면 도구 작업 지식을 읽지 못했습니다", ex);
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("화면 도구 작업 지식이 없습니다");
        }
        return result;
    }
}
