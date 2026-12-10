package com.bifos.assistant.browser.login.application;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 다른 로그인 카드가 끝나기를 기다리는 로그인 넘기기다(docs/features/browser/in-chat-login/design.md 의 「같은 로그인을 기다리는 다른 하위 작업」).
 *
 * <p>같은 대화의 하위 작업 둘이 같은 사이트의 로그인에서 멈추면 사람은 한 번만 로그인하면 된다. 먼저 뜬 카드가 로그인을 받고, 뒤에 멈춘 하위 작업의 넘기기는
 * 그 카드를 따라간다. 따라가는 넘기기는 칸 없이 "로그인하는 중이에요" 만 보이고, 앞 카드가 로그인을 마치면 함께 닫혀 그 하위 작업이 이어 간다. 앞 카드를
 * 그만두면 따라가기를 풀어 보통 로그인 카드가 된다. 기록은 JVM 메모리에 두므로 Control Plane 이 다시 뜨면 모두 보통 카드다.
 */
@Component
public class LoginFollows {

    /** 따라가는 넘기기의 공개 번호가 열쇠다. */
    private final Map<UUID, Following> follows = new ConcurrentHashMap<>();


    /**
     * 따라가는 넘기기 하나다.
     *
     * @param leader 로그인을 받는 앞 카드의 공개 번호
     * @param site 로그인하는 사이트의 등록 도메인. 모르면 빈 글이다
     */
    public record Following(UUID leader, String site) {
    }


    /** {@code follower} 넘기기가 {@code leader} 카드의 로그인을 기다린다. */
    public void follow(UUID follower, UUID leader, String site) {
        follows.put(follower, new Following(leader, site == null ? "" : site));
    }


    /** 그 넘기기가 따라가는 앞 카드다. 따라가지 않으면 빈 값이다. */
    public Optional<Following> of(UUID follower) {
        return Optional.ofNullable(follows.get(follower));
    }


    /** 그 카드를 따라가는 넘기기가 있는가. */
    public boolean leads(UUID leader) {
        return follows.values().stream().anyMatch(each -> each.leader().equals(leader));
    }


    /** 그 카드를 따라가던 넘기기들을 꺼내며 기록에서 뺀다. 그 카드가 스스로 따라가던 기록도 뺀다. */
    public List<UUID> release(UUID leader) {
        follows.remove(leader);
        List<UUID> followers = follows.entrySet().stream().filter(each -> each.getValue().leader().equals(leader)).map(Map.Entry::getKey).toList();
        followers.forEach(follows::remove);
        return followers;
    }
}
