package com.bifos.assistant.mcp.browser.application.support;

import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 한 일이 로그인하며 지나온 사이트와 마지막으로 값을 넣은 사이트를 기억한다. 로그인을 마치면 다른 등록 도메인이나 제공자를 부른 사이트로 돌아가므로, 로그인된 화면의
 * 사이트만으로는 어느 값이 맞았는지 알 수 없다.
 *
 * <p>지나온 적 없는 사이트의 주소를 새로 열면 다른 일로 보고 잊는다. 그 화면이 로그인돼 있어도 앞에 넣은 값과 상관이 없다. 메모리에만 두므로 서버가 다시 뜨면 지금 화면의
 * 사이트에 넣은 값에만 결과를 적는다.
 */
@Component
public class LoginTrail {

    private static final int MAX_WORKS = 512;


    private static final class Trail {

        private final Set<String> sites = new HashSet<>();
        private String filled;
    }


    private final Map<String, Trail> trails = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Trail> eldest) {
            return size() > MAX_WORKS;
        }
    };


    /** 비서가 주소를 새로 연다. */
    public synchronized void opened(Long userId, String work, String site) {
        Trail trail = trails.get(key(userId, work));
        if (trail != null && !trail.sites.contains(LoginSites.key(site))) {
            trails.remove(key(userId, work));
        }
        seen(userId, work, site);
    }


    /** 그 사이트의 화면을 읽었다. */
    public synchronized void seen(Long userId, String work, String site) {
        trails.computeIfAbsent(key(userId, work), ignored -> new Trail()).sites.add(LoginSites.key(site));
    }


    /** 그 사이트의 화면에 저장한 값을 넣었다. */
    public synchronized void filled(Long userId, String work, String site) {
        seen(userId, work, site);
        trails.get(key(userId, work)).filled = site;
    }


    /** 지금 화면까지 이어 온 로그인에서 마지막으로 값을 넣은 사이트다. */
    public synchronized Optional<String> filled(Long userId, String work) {
        return Optional.ofNullable(trails.get(key(userId, work))).map(trail -> trail.filled);
    }


    private static String key(Long userId, String work) {
        return userId + "|" + work;
    }
}
