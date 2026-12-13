package com.bifos.assistant.testsupport;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import db.migration.V20261206142728__SeedServicePlaybooks;
import db.migration.V20261206142748__SeedBrowserPlaybook;
import db.migration.V20261206142820__coupang_terms_playbook;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 엔티티로 스키마를 만든 검사에 운영과 같은 공용 원문을 채운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestPlaybookData {

    /** 배포 마이그레이션이 넣는 브라우저 공통 요령의 첫 본문을 넣는다. 이미 있으면 그대로 둔다. 사이트 파일 정리는 하지 않는다. */
    public static void seedCommon(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject("select count(*) from memory where document_key = ?", Integer.class,
            PlaybookFormat.documentKey(PlaybookFormat.COMMON, PlaybookFormat.MAIN));
        if (count != null && count == 0) {
            jdbc.execute((ConnectionCallback<Void>)connection -> {
                V20261206142748__SeedBrowserPlaybook.insertCommon(connection, V20261206142748__SeedBrowserPlaybook.seed());
                return null;
            });
        }
    }


    public static void seed(JdbcTemplate jdbc) {
        jdbc.execute((ConnectionCallback<Void>)connection -> {
            V20261206142728__SeedServicePlaybooks.seed(connection);
            return null;
        });
    }


    /** 공용 원문을 채운 뒤 배포 마이그레이션이 더하는 약관 절({@code terms})을 덧붙인다. 이미 있으면 그대로 둔다. */
    public static void seedTerms(JdbcTemplate jdbc) {
        seed(jdbc);
        jdbc.execute((ConnectionCallback<Void>)connection -> {
            V20261206142820__coupang_terms_playbook.apply(connection);
            return null;
        });
    }
}
