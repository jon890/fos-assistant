package com.bifos.assistant.mcp.browser.application.support;

import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 한 일이 마지막으로 값을 넣은 사이트를 기억한다. 로그인을 마치면 다른 등록 도메인이나 제공자를 부른 사이트로 돌아가므로, 로그인된 화면의 사이트만으로는 어느 값이 맞았는지
 * 알 수 없다.
 *
 * <p>값을 넣은 뒤 다른 사이트의 주소를 새로 열면 잊는다. 그 화면이 처음부터 로그인돼 있었는지 앞에 넣은 값으로 로그인됐는지 가릴 수 없다. 메모리에만 두므로 서버가 다시
 * 뜨면 지금 화면의 사이트에 넣은 값에만 결과를 적는다.
 */
@Component
public class LoginTrail {

    private static final int MAX_WORKS = 512;

    private final Map<String, String> filled = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_WORKS;
        }
    };


    /** 비서가 주소를 새로 연다. */
    public synchronized void opened(Long userId, String work, String site) {
        filled.computeIfPresent(key(userId, work), (key, before) -> LoginSites.key(before).equals(LoginSites.key(site)) ? before : null);
    }


    /** 그 사이트의 화면에 저장한 값을 넣었다. */
    public synchronized void filled(Long userId, String work, String site) {
        filled.put(key(userId, work), site);
    }


    /** 지금 화면까지 이어 온 로그인에서 마지막으로 값을 넣은 사이트다. */
    public synchronized Optional<String> filled(Long userId, String work) {
        return Optional.ofNullable(filled.get(key(userId, work)));
    }


    private static String key(Long userId, String work) {
        return userId + "|" + work;
    }
}
