package com.bifos.assistant.browser.login.infra.repository;

import com.bifos.assistant.browser.login.domain.entity.BrowserLoginSiteDisplay;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 공개 이름과 그림은 각 항목이 확인된 시각으로만 갱신한다. */
public interface BrowserLoginSiteDisplayRepository extends Repository<BrowserLoginSiteDisplay, String> {

    Optional<BrowserLoginSiteDisplay> findById(String site);


    @Query("select d.displayName from BrowserLoginSiteDisplay d where d.site = :site and d.nameHost = :host")
    Optional<String> findName(@Param("site") String site, @Param("host") String host);


    @Modifying
    // 네이티브: ON DUPLICATE KEY UPDATE 로 첫 저장과 더 늦게 읽은 값만 고치는 저장을 한 문장에 합친다.
    @Query(value = """
        INSERT INTO browser_login_site_display (site, display_name, name_host, name_read_at)
        VALUES (:site, :name, :host, :readAt)
        ON DUPLICATE KEY UPDATE
            display_name = CASE WHEN name_read_at IS NULL OR name_read_at < :readAt THEN :name ELSE display_name END,
            name_host = CASE WHEN name_read_at IS NULL OR name_read_at < :readAt THEN :host ELSE name_host END,
            name_read_at = CASE WHEN name_read_at IS NULL OR name_read_at < :readAt THEN :readAt ELSE name_read_at END
        """, nativeQuery = true)
    int rememberName(@Param("site") String site, @Param("host") String host, @Param("name") String name, @Param("readAt") Instant readAt);


    @Modifying
    // 네이티브: ON DUPLICATE KEY UPDATE 로 첫 저장과 더 늦게 읽은 값만 고치는 저장을 한 문장에 합친다.
    @Query(value = """
        INSERT INTO browser_login_site_display (site, icon_png, icon_host, icon_read_at)
        VALUES (:site, :png, :host, :readAt)
        ON DUPLICATE KEY UPDATE
            icon_png = CASE WHEN icon_read_at IS NULL OR icon_read_at < :readAt THEN :png ELSE icon_png END,
            icon_host = CASE WHEN icon_read_at IS NULL OR icon_read_at < :readAt THEN :host ELSE icon_host END,
            icon_read_at = CASE WHEN icon_read_at IS NULL OR icon_read_at < :readAt THEN :readAt ELSE icon_read_at END
        """, nativeQuery = true)
    int rememberIcon(@Param("site") String site, @Param("host") String host, @Param("png") byte[] png, @Param("readAt") Instant readAt);
}
