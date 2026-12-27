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
 * <p>값을 넣은 뒤 지나온 다른 사이트의 주소를 새로 열면, 그 화면이 처음부터 로그인돼 있었는지 가릴 수 없어 어느 값이 맞았는지만 잊는다. 값을 넣고 결과를 기다리는
 * 것은 남겨 로그인을 기다리는 곳에 알린다. 지나온 적 없는 사이트를 열면 다른 일로 보고 모두 잊는다. 메모리에만 두므로 서버가 다시 뜨면 지금 화면의 사이트에 넣은 값에만
 * 결과를 적는다.
 */
@Component
public class LoginTrail {

    private static final int MAX_WORKS = 512;


    private static final class Trail {

        private final Set<String> sites = new HashSet<>();
        /** 지금 화면의 로그인이 이 사이트에 넣은 값 때문인 것이 확실한 동안만 있다. */
        private String filled;
        /** 값을 넣고 로그인됐는지 기다리는 사이트다. 원래 사이트에서 들으면 비운다. */
        private String awaiting;
        /** 값을 넣기 전에 본 사이트다. */
        private Set<String> before = Set.of();
        /** 값을 넣은 사이트에서 로그인됐다고 들었다. */
        private boolean told;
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
        } else if (trail != null && trail.filled != null && !LoginSites.key(trail.filled).equals(LoginSites.key(site))) {
            trail.filled = null;
        }
        seen(userId, work, site);
    }


    /** 그 사이트의 화면을 읽었다. */
    public synchronized void seen(Long userId, String work, String site) {
        trails.computeIfAbsent(key(userId, work), ignored -> new Trail()).sites.add(LoginSites.key(site));
    }


    /** 그 사이트의 화면에 저장한 값을 넣었다. */
    public synchronized void filled(Long userId, String work, String site) {
        Trail earlier = trails.get(key(userId, work));
        Set<String> before = earlier == null ? Set.of() : Set.copyOf(earlier.sites);
        seen(userId, work, site);
        Trail trail = trails.get(key(userId, work));
        trail.filled = site;
        trail.awaiting = LoginSites.key(site);
        trail.before = before;
        trail.told = false;
    }


    /** 지금 화면까지 이어 온 로그인에서 마지막으로 값을 넣은 사이트다. */
    public synchronized Optional<String> filled(Long userId, String work) {
        return Optional.ofNullable(trails.get(key(userId, work))).map(trail -> trail.filled);
    }


    /**
     * 그 사이트에서 로그인된 화면을 읽었다. 그 일이 값을 넣고 결과를 기다리던 중이었는가. 사이트마다 한 번만 참이다. 제공자 창에 넣은 값은 제공자 화면에서 먼저
     * 들을 수 있으므로, 넣은 사이트에서 들은 뒤에도 값을 넣기 전에 본 원래 사이트의 결과를 한 번 더 받는다.
     */
    public synchronized boolean settled(Long userId, String work, String site) {
        Trail trail = trails.get(key(userId, work));
        if (trail == null || trail.awaiting == null) {
            return false;
        }
        boolean first = !trail.told;
        if (trail.awaiting.equals(LoginSites.key(site))) {
            trail.told = true;
            return first;
        }
        if (!first && !trail.before.contains(LoginSites.key(site))) {
            return false;
        }
        trail.awaiting = null;
        return true;
    }


    private static String key(Long userId, String work) {
        return userId + "|" + work;
    }
}
