package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 전환 시점의 playbook 원문을 빈 공용 파일에 한 번 채운다. */
public class V20261206142728__SeedServicePlaybooks extends BaseJavaMigration {

    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-seed-20261206142728";
    private static final String RESOURCES = "classpath*:playbooks/*" + SUFFIX + "/**/*.md";
    private static final String EXISTING = """
        SELECT document_key, content FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL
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


    /** 테스트에서도 같은 입력과 삽입 규칙을 쓴다. 호출자가 트랜잭션을 마친다. */
    public static void seed(Connection connection) throws SQLException {
        Map<String, Map<String, String>> defaults = originals();
        validate(defaults);
        Map<String, Map<String, String>> combined = new TreeMap<>();
        defaults.forEach((site, files) -> combined.put(site, new LinkedHashMap<>(files)));
        try (var query = connection.prepareStatement(EXISTING); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(1);
                String path = PlaybookFormat.pathOf(key);
                if (path == null) {
                    throw new IllegalStateException("공용 작업 지식 문서 key 형식이 잘못됐습니다");
                }
                String site = PlaybookFormat.siteOf(key);
                combined.computeIfAbsent(site, unused -> new LinkedHashMap<>()).put(path, rows.getString(2));
                Map<String, String> missing = defaults.get(site);
                if (missing != null) {
                    missing.remove(path);
                }
            }
        }
        validate(combined);
        try (PreparedStatement insert = connection.prepareStatement(INSERT)) {
            for (var site : defaults.entrySet()) {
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


    private static void validate(Map<String, Map<String, String>> sites) {
        if (sites.isEmpty()) {
            throw new IllegalStateException("초기 공용 작업 지식 파일이 없습니다");
        }
        sites.forEach((site, files) -> {
            PlaybookFormat.parse(site, files);
            files.forEach((path, content) -> PlaybookFormat.validateContent(site + "/" + path, content));
        });
    }


    /** 이번 마이그레이션의 전용 폴더만 읽으므로 다음 배포에서 추가한 파일은 초기값에 들어가지 않는다. */
    public static Map<String, Map<String, String>> originals() {
        Map<String, Map<String, String>> sites = new TreeMap<>();
        var resources = new PathMatchingResourcePatternResolver(V20261206142728__SeedServicePlaybooks.class.getClassLoader());
        try {
            for (var resource : resources.getResources(RESOURCES)) {
                String url = resource.getURL().toExternalForm();
                String[] name = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length()).split("/", 2);
                String site = name[0].substring(0, name[0].length() - SUFFIX.length());
                String previous = sites.computeIfAbsent(site, unused -> new TreeMap<>())
                    .putIfAbsent(name[1], resource.getContentAsString(StandardCharsets.UTF_8));
                if (previous != null) {
                    throw new IllegalStateException("같은 초깃값 파일이 두 개 있습니다: " + site + "/" + name[1]);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("초기 공용 작업 지식 파일을 읽지 못했습니다", e);
        }
        return sites;
    }
}
