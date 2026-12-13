package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 영화 예매 요령의 빈 파일만 채운다. 관리자가 먼저 만든 파일과 그 이력은 그대로 둔다. */
@Slf4j
public class V20261206142828__movie_booking_playbooks extends BaseJavaMigration {

    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-seed-20261206142828";
    private static final String SELECT = """
        SELECT document_key, content FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL AND task_proposal IS NULL
        """;
    private static final String INSERT = """
        INSERT INTO memory
            (scope, collection, entry_type, document_key, title, content, summary, retrieval,
             always_inject, revision, status, accepted_at, created_at, updated_at)
        VALUES ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, ?, ?, '', 'SEARCH',
                FALSE, 1, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        originals().forEach((site, files) -> files.forEach((path, content) -> {
            crc.update((site + "/" + path).getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        }));
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        seed(context.getConnection());
    }


    /** 기존 본문을 합쳐도 절 이름이 겹치지 않는지 삽입 전에 검사한다. */
    public static void seed(Connection connection) throws SQLException {
        var missing = originals();
        Map<String, Map<String, String>> combined = new TreeMap<>();
        missing.forEach((site, files) -> combined.put(site, new TreeMap<>(files)));
        try (var select = connection.prepareStatement(SELECT); var rows = select.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(1);
                String site = PlaybookFormat.siteOf(key);
                String path = PlaybookFormat.pathOf(key);
                if (path != null && missing.containsKey(site)) {
                    combined.get(site).put(path, rows.getString(2));
                    missing.get(site).remove(path);
                }
            }
        }
        try (var insert = connection.prepareStatement(INSERT)) {
            for (var site : missing.entrySet()) {
                try {
                    PlaybookFormat.parse(site.getKey(), combined.get(site.getKey()));
                } catch (IllegalArgumentException ex) {
                    log.warn("기존 파일과 영화 예매 요령을 합칠 수 없어 이 사이트를 건너뛴다 site={} reason={}", site.getKey(), ex.getMessage());
                    continue;
                }
                for (var file : site.getValue().entrySet()) {
                    insert.setString(1, PlaybookFormat.documentKey(site.getKey(), file.getKey()));
                    insert.setString(2, file.getKey());
                    insert.setString(3, file.getValue());
                    insert.addBatch();
                }
            }
            insert.executeBatch();
        }
    }


    private static Map<String, Map<String, String>> originals() {
        Map<String, Map<String, String>> sites = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142828__movie_booking_playbooks.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/*" + SUFFIX + "/**/*.md")) {
                String url = resource.getURL().toExternalForm();
                String[] parts = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length()).split("/", 2);
                String site = parts[0].substring(0, parts[0].length() - SUFFIX.length());
                String content = resource.getContentAsString(StandardCharsets.UTF_8);
                PlaybookFormat.validateContent(site + "/" + parts[1], content);
                if (sites.computeIfAbsent(site, unused -> new TreeMap<>()).putIfAbsent(parts[1], content) != null) {
                    throw new IllegalStateException("영화 예매 요령 파일이 중복됐습니다: " + site + "/" + parts[1]);
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("영화 예매 요령을 읽지 못했습니다", ex);
        }
        if (sites.isEmpty()) {
            throw new IllegalStateException("영화 예매 요령이 없습니다");
        }
        sites.forEach(PlaybookFormat::parse);
        return sites;
    }
}
