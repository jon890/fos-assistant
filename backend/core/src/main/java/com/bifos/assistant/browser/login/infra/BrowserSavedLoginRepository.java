package com.bifos.assistant.browser.login.infra;

import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 저장한 로그인 줄이다. 줄은 늘 주인 번호로 고른다. 관리자 경로는 이 저장소를 쓰지 않는다(스펙 DECISION12). */
public interface BrowserSavedLoginRepository extends JpaRepository<BrowserSavedLogin, Long> {

    Optional<BrowserSavedLogin> findByUserIdAndSite(Long userId, String site);


    List<BrowserSavedLogin> findByUserIdOrderBySiteAsc(Long userId);


    List<BrowserSavedLogin> findByUserIdAndCookieClearPendingTrue(Long userId);


    boolean existsByUserIdAndCookieClearPendingTrue(Long userId);


    /** 주기 정리가 훑는다. 사용자마다 사이트 몇 개라 가족 규모에서는 작다. */
    List<BrowserSavedLogin> findAllByOrderByIdAsc();
}
