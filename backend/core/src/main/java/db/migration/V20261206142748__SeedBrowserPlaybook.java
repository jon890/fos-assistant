package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브라우저 공통 요령을 넣고, 관리자가 고치지 않은 공용 사이트 파일에서 공통 요령과 겹친 줄을 한 번 뺀다
 * ({@code docs/features/browser/browser-playbook/design.md} 의 「배포가 사이트 파일을 한 번 정리하기」).
 *
 * <p>정리할 사이트와 파일은 저장소 리소스 폴더가 정하고 이 코드에는 사이트 이름이 없다. 관리자가 한 번이라도 저장하거나 되돌린 파일은 본문을 그대로 두고,
 * 겹친 채 남은 줄만 {@code task_common_overlap} 에 남긴다. 한 트랜잭션이라 검사에 걸리면 모두 되돌리고 배포가 멈춘다.
 */
public class V20261206142748__SeedBrowserPlaybook extends BaseJavaMigration {

    private static final String VERSION = "20261206142748";
    private static final String DIRECTORY = "/playbooks/";
    private static final String SEED = "browser-seed-" + VERSION;
    private static final String CLEANUP_SUFFIX = "-cleanup-" + VERSION;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LIST_MARKER = Pattern.compile("^(?:[-*+]|[0-9]+\\.)\\s+");
    private static final String FILES = """
        SELECT id, document_key, content, revision FROM memory
         WHERE scope = 'SERVICE' AND collection = 'task-knowledge' AND document_key IS NOT NULL AND task_proposal IS NULL
        """;
    private static final String INSERT = """
        INSERT INTO memory
            (scope, collection, entry_type, document_key, title, content, summary, retrieval,
             always_inject, revision, status, accepted_at, created_at, updated_at)
        VALUES ('SERVICE', 'task-knowledge', 'DOCUMENT', ?, ?, ?, '', 'SEARCH',
                FALSE, 1, 'ACCEPTED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
        """;
    private static final String KEEP_REVISION = """
        INSERT INTO memory_revision
            (memory_id, revision, change_type, scope, owner_user_id, group_id, collection, entry_type, document_key, status,
             title, content, summary, retrieval, data_key_id, changed_by_user_id, reason, changed_at)
        SELECT id, revision, 'UPDATED', scope, owner_user_id, group_id, collection, entry_type, document_key, status,
               title, content, summary, retrieval, data_key_id, NULL, NULL, CURRENT_TIMESTAMP
          FROM memory WHERE id = ? AND revision = 1
        """;
    private static final String REPLACE = """
        UPDATE memory SET content = ?, revision = 2, failure_count = 0, updated_at = CURRENT_TIMESTAMP
         WHERE id = ? AND revision = 1
        """;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        update(crc, SEED, Map.of(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, seed())));
        update(crc, CLEANUP_SUFFIX, cleanups());
        update(crc, "originals", V20261206142728__SeedServicePlaybooks.originals());
        return (int)crc.getValue();
    }


    private static void update(CRC32 crc, String group, Map<String, Map<String, String>> sites) {
        new TreeMap<>(sites).forEach((site, files) -> new TreeMap<>(files).forEach((path, content) -> {
            crc.update((group + "/" + site + "/" + path).getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(content.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        }));
    }


    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection());
    }


    /** 테스트에서도 같은 입력과 규칙을 쓴다. 호출자가 트랜잭션을 마친다. */
    public static void apply(Connection connection) throws SQLException {
        String seed = seed();
        Map<String, Map<String, String>> originals = V20261206142728__SeedServicePlaybooks.originals();
        Map<String, Map<String, String>> cleaned = cleanups();
        validateResources(seed, originals, cleaned);
        Set<String> overlap = overlapLines(originals, cleaned);

        Map<String, StoredFile> files = new LinkedHashMap<>();
        try (var query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                files.put(rows.getString(2), new StoredFile(rows.getLong(1), rows.getString(3), rows.getInt(4)));
            }
        }
        if (!files.containsKey(PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN))) {
            insertCommon(connection, seed);
        }

        Set<String> replaced = replaceUntouched(connection, files, originals, cleaned);
        markOverlap(connection, files, replaced, overlap);
        validateStored(connection);
    }


    /** 공통 요령의 첫 본문을 {@code revision = 1} 로 넣는다. 엔티티로 스키마를 만든 테스트도 운영과 같은 줄을 넣으려고 쓴다. */
    public static void insertCommon(Connection connection, String content) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(INSERT)) {
            insert.setString(1, PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN));
            insert.setString(2, PlaybookFormat.MAIN);
            insert.setString(3, content);
            insert.executeUpdate();
        }
    }


    /** 전환 뒤 한 번도 저장하거나 되돌리지 않은 파일만 정리본으로 바꾼다. 바꾸기 전 본문은 수정자 없이 이력에 남긴다. */
    private static Set<String> replaceUntouched(Connection connection, Map<String, StoredFile> files,
        Map<String, Map<String, String>> originals, Map<String, Map<String, String>> cleaned) throws SQLException {
        Set<String> replaced = new LinkedHashSet<>();
        try (PreparedStatement keep = connection.prepareStatement(KEEP_REVISION);
            PreparedStatement replace = connection.prepareStatement(REPLACE)) {
            for (var site : cleaned.entrySet()) {
                for (var file : site.getValue().entrySet()) {
                    String key = PlaybookFormat.documentKey(site.getKey(), file.getKey());
                    StoredFile stored = files.get(key);
                    String original = originals.get(site.getKey()).get(file.getKey());
                    if (stored == null || stored.revision() != 1 || !original.equals(stored.content())) {
                        continue;
                    }
                    keep.setLong(1, stored.id());
                    replace.setString(1, file.getValue());
                    replace.setLong(2, stored.id());
                    if (keep.executeUpdate() != 1 || replace.executeUpdate() != 1) {
                        throw new IllegalStateException("공용 작업 지식 파일을 정리하지 못했습니다: " + key);
                    }
                    replaced.add(key);
                }
            }
        }
        return replaced;
    }


    /** 바꾸지 않은 사이트 파일에 겹친 채 남은 줄을 표시한다. 관리자가 만든 사이트의 파일도 같은 줄 목록으로 본다. */
    private static void markOverlap(Connection connection, Map<String, StoredFile> files, Set<String> replaced, Set<String> overlap)
        throws SQLException {
        boolean mysql = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("mysql");
        String update = "UPDATE memory SET task_common_overlap = ?" + (mysql ? "" : " FORMAT JSON") + " WHERE id = ?";
        try (PreparedStatement mark = connection.prepareStatement(update)) {
            for (var file : files.entrySet()) {
                if (replaced.contains(file.getKey()) || PlaybookFormat.common(PlaybookFormat.siteOf(file.getKey()))) {
                    continue;
                }
                List<String> remaining = remainingOverlap(file.getValue().content(), overlap);
                if (!remaining.isEmpty()) {
                    mark.setString(1, JSON.writeValueAsString(remaining));
                    mark.setLong(2, file.getValue().id());
                    mark.executeUpdate();
                }
            }
        }
    }


    /** 본문 줄 가운데 겹친 줄 목록과 같은 줄이다. 앞뒤 공백과 목록 기호를 뺀 글로 비교하고, 보이는 글은 앞뒤 공백만 뺀 원래 줄이다. */
    public static List<String> remainingOverlap(String content, Set<String> overlap) {
        Set<String> found = new LinkedHashSet<>();
        for (String line : content.replace("\r\n", "\n").split("\n", -1)) {
            if (overlap.contains(normalize(line))) {
                found.add(line.strip());
            }
        }
        return List.copyOf(found);
    }


    /** 원래 본문에는 있고 정리본에는 없는 줄을 모든 사이트에서 모은다. 빈 줄과 제목 줄은 넣지 않는다. */
    public static Set<String> overlapLines(Map<String, Map<String, String>> originals, Map<String, Map<String, String>> cleaned) {
        Set<String> lines = new LinkedHashSet<>();
        cleaned.forEach((site, files) -> files.forEach((path, content) -> {
            Set<String> kept = new LinkedHashSet<>();
            content.replace("\r\n", "\n").lines().map(V20261206142748__SeedBrowserPlaybook::normalize).forEach(kept::add);
            originals.get(site).get(path).replace("\r\n", "\n").lines().map(V20261206142748__SeedBrowserPlaybook::normalize)
                .filter(line -> !line.isEmpty() && !line.startsWith("#") && !kept.contains(line))
                .forEach(lines::add);
        }));
        return lines;
    }


    private static String normalize(String line) {
        return LIST_MARKER.matcher(line.strip()).replaceFirst("").strip();
    }


    /**
     * 정리본은 줄을 빼거나 고쳐 쓰기만 한다. 같은 사이트의 나머지 초기값 파일과 합쳐 형식 검사를 통과하고 절 key 목록이 초기값과 같아야 한다. 지금 실행 기록과
     * 제안이 가리키는 절이 그대로 남게 하려는 것이다.
     */
    public static void validateResources(String seed, Map<String, Map<String, String>> originals, Map<String, Map<String, String>> cleaned) {
        var common = PlaybookFormat.parse(PlaybookFormat.COMMON, Map.of(PlaybookFormat.MAIN, seed));
        PlaybookFormat.validateContent(PlaybookFormat.COMMON + "/" + PlaybookFormat.MAIN, seed);
        if (common.sections().isEmpty()) {
            throw new IllegalStateException("브라우저 공통 요령의 절이 없습니다");
        }
        cleaned.forEach((site, files) -> {
            Map<String, String> before = originals.get(site);
            if (before == null || !before.keySet().containsAll(files.keySet())) {
                throw new IllegalStateException("초기값에 없는 정리 파일입니다: " + site);
            }
            Map<String, String> after = new LinkedHashMap<>(before);
            after.putAll(files);
            List<String> beforeKeys = new ArrayList<>();
            PlaybookFormat.parse(site, before).sections().forEach(section -> beforeKeys.add(section.file() + "#" + section.key()));
            List<String> afterKeys = new ArrayList<>();
            PlaybookFormat.parse(site, after).sections().forEach(section -> afterKeys.add(section.file() + "#" + section.key()));
            if (!beforeKeys.equals(afterKeys)) {
                throw new IllegalStateException("정리 파일이 절을 더하거나 옮겼습니다: " + site);
            }
            files.forEach((path, content) -> PlaybookFormat.validateContent(site + "/" + path, content));
        });
    }


    /** 마이그레이션이 끝난 공용 파일 전체를 지금 형식 검사로 확인한다. 걸리면 마이그레이션이 실패해 배포가 멈춘다. */
    private static void validateStored(Connection connection) throws SQLException {
        Map<String, Map<String, String>> sites = new TreeMap<>();
        try (var query = connection.prepareStatement(FILES); var rows = query.executeQuery()) {
            while (rows.next()) {
                String key = rows.getString(2);
                String path = PlaybookFormat.pathOf(key);
                if (path == null) {
                    throw new IllegalStateException("공용 작업 지식 문서 key 형식이 잘못됐습니다");
                }
                sites.computeIfAbsent(PlaybookFormat.siteOf(key), unused -> new LinkedHashMap<>()).put(path, rows.getString(3));
            }
        }
        sites.forEach((site, files) -> {
            PlaybookFormat.parse(site, files);
            files.forEach((path, content) -> PlaybookFormat.validateContent(site + "/" + path, content));
        });
    }


    /** 공통 요령의 첫 본문이다. */
    public static String seed() {
        Map<String, String> files = resources(SEED);
        String main = SEED + "/" + PlaybookFormat.MAIN;
        if (!files.keySet().equals(Set.of(main))) {
            throw new IllegalStateException("브라우저 공통 요령의 첫 본문이 하나여야 합니다");
        }
        return files.get(main);
    }


    /** 사이트 key 에서 파일 경로와 정리본으로의 표다. 이번 마이그레이션의 전용 폴더({@code <사이트 key>-cleanup-<버전>})만 읽는다. */
    public static Map<String, Map<String, String>> cleanups() {
        Map<String, Map<String, String>> sites = new TreeMap<>();
        resources("*" + CLEANUP_SUFFIX).forEach((name, content) -> {
            String[] parts = name.split("/", 2);
            String site = parts[0].substring(0, parts[0].length() - CLEANUP_SUFFIX.length());
            sites.computeIfAbsent(site, unused -> new TreeMap<>()).put(parts[1], content);
        });
        return sites;
    }


    /** 그 폴더 무늬에 맞는 폴더 아래 파일을 {@code <폴더>/<경로>} 이름으로 읽는다. */
    private static Map<String, String> resources(String folders) {
        Map<String, String> files = new TreeMap<>();
        var resolver = new PathMatchingResourcePatternResolver(V20261206142748__SeedBrowserPlaybook.class.getClassLoader());
        try {
            for (var resource : resolver.getResources("classpath*:playbooks/" + folders + "/**/*.md")) {
                String url = resource.getURL().toExternalForm();
                String name = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length());
                if (files.putIfAbsent(name, resource.getContentAsString(StandardCharsets.UTF_8)) != null) {
                    throw new IllegalStateException("같은 파일이 두 개 있습니다: " + name);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("브라우저 공통 요령 리소스를 읽지 못했습니다", e);
        }
        return files;
    }


    private record StoredFile(long id, String content, int revision) {
    }
}
