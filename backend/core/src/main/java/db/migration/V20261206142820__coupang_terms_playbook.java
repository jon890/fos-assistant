package db.migration;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 약관으로 AI 접속을 금지한 사이트의 공용 playbook 에 {@code terms} 절을 한 번 덧붙인다(docs/features/browser/login-keep/design.md 「약관 안내」).
 * 절은 {@code playbooks/<사이트 key>-terms-20261206142820/PLAYBOOK.md} 리소스가 갖고 사이트 이름을 코드에 두지 않는다. 덧붙이는 규칙(이미 그 절이
 * 있거나 보관한 본 파일이면 건너뜀, 형식이 깨지면 로그만 남김, 덧붙이기 전 본문을 버전 기록에 남김)은
 * {@link V20261206142758__AppendPlaybookSections} 와 같다.
 */
public class V20261206142820__coupang_terms_playbook extends BaseJavaMigration {

    private static final String DIRECTORY = "/playbooks/";
    private static final String SUFFIX = "-terms-20261206142820";
    private static final String RESOURCES = "classpath*:playbooks/*" + SUFFIX + "/" + PlaybookFormat.MAIN;


    @Override
    public Integer getChecksum() {
        CRC32 crc = new CRC32();
        sections().forEach((site, section) -> {
            crc.update(site.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
            crc.update(section.getBytes(StandardCharsets.UTF_8));
            crc.update(0);
        });
        return (int)crc.getValue();
    }


    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection());
    }


    /** 리소스의 약관 절을 덧붙인다. 엔티티로 스키마를 만든 검사도 같은 길로 채운다. */
    public static void apply(Connection connection) throws SQLException {
        for (var section : sections().entrySet()) {
            V20261206142758__AppendPlaybookSections.append(connection, section.getKey(), section.getValue());
        }
    }


    /** 사이트 key 와 덧붙일 절이다. */
    private static Map<String, String> sections() {
        Map<String, String> sections = new TreeMap<>();
        var resources = new PathMatchingResourcePatternResolver(V20261206142820__coupang_terms_playbook.class.getClassLoader());
        try {
            for (var resource : resources.getResources(RESOURCES)) {
                String url = resource.getURL().toExternalForm();
                String folder = url.substring(url.lastIndexOf(DIRECTORY) + DIRECTORY.length()).split("/", 2)[0];
                sections.put(folder.substring(0, folder.length() - SUFFIX.length()), resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("약관 절을 읽지 못했습니다", ex);
        }
        if (sections.isEmpty()) {
            throw new IllegalStateException("약관 절이 없습니다");
        }
        return sections;
    }
}
