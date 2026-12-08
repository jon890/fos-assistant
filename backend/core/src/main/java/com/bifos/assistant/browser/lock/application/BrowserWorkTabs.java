package com.bifos.assistant.browser.lock.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 비서 일마다 쓰는 탭을 사용자의 브라우저마다 메모리에 둔다(docs/features/browser/browser-lock/design.md 의 「비서 일의 탭」). 탭의 주인 열쇠는 탭이 생기는
 * 순간 차례를 쥔 열쇠다. 사람이 만든 탭은 주인이 없다. 브라우저가 다시 켜지면 켠 시각이 바뀌므로 그 기록을 모두 지운다. CDP 를 읽고 탭을 닫는 일은
 * {@link BrowserWorkTabDriver} 가 한다.
 */
@Component
@RequiredArgsConstructor
public class BrowserWorkTabs {

    /** 연 탭을 따라 올라가는 깊이의 상한이다. */
    private static final int MAX_OPENER_DEPTH = 5;

    private final BrowserTurns turns;
    private final BrowserQueuedApprovals approvals;
    private final Map<Long, Tabs> users = new ConcurrentHashMap<>();


    /** 중계나 Control Plane 도구가 탭을 만들었다. 그 순간 차례를 쥔 열쇠의 탭이고 그 일의 지금 탭이다. 쥔 쪽이 없으면 붙이지 않는다. */
    public void opened(Long userId, Instant startedAt, String tab) {
        turns.holder(userId).ifPresent(key -> update(userId, startedAt, tabs -> {
            tabs.owners.put(tab, key);
            tabs.current.put(key, tab);
            tabs.seen.add(tab);
        }));
    }


    /**
     * 그 열쇠의 일이 그 탭을 읽거나 조작한다. 차례를 쥔 일일 때만 그 일의 지금 탭으로 둔다. 다른 일이 만든 탭이면 넘겨받는다. 사람 탭과 남긴 탭은 써도 그 일의
     * 탭이 되지 않는다(스펙 DECISION14).
     *
     * @param key 그 일의 열쇠. 비어 있으면 차례를 쥔 열쇠다(중계 연결)
     */
    public void used(Long userId, Optional<String> key, String tab) {
        Optional<String> holder = turns.holder(userId);
        holder.filter(found -> key.isEmpty() || key.get().equals(found)).ifPresent(owner -> update(userId, null, tabs -> {
            tabs.current.put(owner, tab);
            if (tabs.owners.containsKey(tab) || tabs.closing.contains(tab)) {
                tabs.owners.put(tab, owner);
                tabs.closing.remove(tab);
            }
        }));
    }


    /** 그 열쇠의 일이 지금 쓰는 탭이다. 가져간 일의 넘기기 카드가 그 탭을 지킨다. */
    public Optional<String> current(Long userId, String key) {
        Tabs tabs = users.get(userId);
        if (tabs == null) {
            return Optional.empty();
        }
        synchronized (tabs) {
            return Optional.ofNullable(tabs.current.get(key));
        }
    }


    /** 차례를 쥔 일이 주소만 바꿔 다시 쓸 탭이다. 그 일의 지금 탭이 그 일의 것이고 남긴 탭이 아닐 때다. 지킬 탭인지는 부르는 쪽이 본다. */
    public Optional<String> reusable(Long userId, Instant startedAt) {
        Optional<String> key = turns.holder(userId);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        return read(userId, startedAt, tabs -> Optional.ofNullable(tabs.current.get(key.get()))
            .filter(tab -> key.get().equals(tabs.owners.get(tab)) && !tabs.kept.contains(tab)));
    }


    /** 차례를 쥔 일이 보여 주려고 그 탭을 남긴다. 그 일의 탭일 때만 받는다. 일이 끝나도 닫지 않고, 그 일의 다음 탭 열기는 새 탭이다. */
    public boolean keep(Long userId, Instant startedAt, String tab) {
        Optional<String> key = turns.holder(userId);
        if (key.isEmpty()) {
            return false;
        }
        return read(userId, startedAt, tabs -> {
            if (!key.get().equals(tabs.owners.get(tab))) {
                return false;
            }
            tabs.owners.remove(tab);
            tabs.kept.add(tab);
            tabs.current.remove(key.get(), tab);
            return true;
        });
    }


    /**
     * 탭 목록에서 뺄 탭이다. 차례를 쥔 일이 아닌 다른 일의 탭과 닫을 탭이다. 남긴 탭과 사람 탭은 보인다. 차례를 쥔 쪽이 승인한 실행이면 빼지 않는다. 사람이 승인한
     * 카드는 그 카드를 띄운 일의 탭(그 일이 끝나 닫을 탭이 됐어도)을 다룬다.
     */
    public Set<String> hidden(Long userId, Instant startedAt) {
        Optional<String> key = turns.holder(userId);
        if (key.isPresent() && approvals.active(userId, key.get())) {
            return Set.of();
        }
        return read(userId, startedAt, tabs -> {
            Set<String> hidden = new HashSet<>(tabs.closing);
            tabs.owners.forEach((tab, owner) -> {
                if (key.isEmpty() || !owner.equals(key.get())) {
                    hidden.add(tab);
                }
            });
            return hidden;
        });
    }


    /**
     * 주인이 바뀔 때 읽은 탭 목록으로 새 창을 붙인다. 앞의 읽기 뒤에 새로 보인 탭은 그 사이의 주인 것이다. 그 사이 사람 차지였으면 사람 탭이고, 비서 일이었고
     * 연 탭이 그 일의 탭이면 그 일의 탭이며 그 일의 지금 탭이다. 지금 탭이 닫혔으면 그 탭을 연 탭으로 돌아온다(스펙 DECISION17).
     *
     * @param openers 탭에서 그 탭을 연 탭으로 가는 표
     * @param human 지금 사람 차지인가. 다음 읽기의 "그 사이 주인" 이 된다
     */
    public void learn(Long userId, Instant startedAt, Set<String> ids, Map<String, String> openers, boolean human) {
        Optional<String> holder = turns.holder(userId);
        update(userId, startedAt, tabs -> {
            tabs.openers.putAll(openers);
            for (String id : ids) {
                if (tabs.seen.contains(id) || tabs.owners.containsKey(id)) {
                    continue;
                }
                String owner = tabs.lastHuman || human ? null : ownerOf(tabs, openers.get(id));
                if (owner != null && (owner.equals(tabs.lastHolder) || owner.equals(holder.orElse(null)))) {
                    tabs.owners.put(id, owner);
                    tabs.current.put(owner, id);
                }
            }
            tabs.current.replaceAll((key, tab) -> ids.contains(tab) ? tab : back(tabs, tab, ids));
            tabs.current.values().removeIf(Objects::isNull);
            tabs.owners.keySet().retainAll(ids);
            tabs.closing.retainAll(ids);
            tabs.kept.retainAll(ids);
            tabs.seen.clear();
            tabs.seen.addAll(ids);
            tabs.openers.keySet().retainAll(ids);
            tabs.lastHolder = holder.orElse(null);
            tabs.lastHuman = human;
        });
    }


    /** 앞 열쇠의 탭을 받는 열쇠에 넘긴다. 맡아 둔 자리를 받은 열쇠가 그 자리의 탭을 함께 받는다. */
    public void handedOver(Long userId, String from, String to) {
        Tabs tabs = users.get(userId);
        if (tabs == null) {
            return;
        }
        synchronized (tabs) {
            tabs.owners.replaceAll((tab, owner) -> owner.equals(from) ? to : owner);
            String current = tabs.current.remove(from);
            if (current != null) {
                tabs.current.putIfAbsent(to, current);
            }
        }
    }


    /** 그 열쇠의 일이 끝났다. 그 열쇠의 탭을 닫을 탭으로 옮기고 돌려준다. 남긴 탭과 넘겨받은 탭은 그 열쇠의 것이 아니므로 들지 않는다. */
    public Set<String> ended(Long userId, String key) {
        Tabs tabs = users.get(userId);
        if (tabs == null) {
            return Set.of();
        }
        synchronized (tabs) {
            Set<String> mine = new LinkedHashSet<>();
            tabs.owners.forEach((tab, owner) -> {
                if (owner.equals(key)) {
                    mine.add(tab);
                }
            });
            mine.forEach(tabs.owners::remove);
            tabs.current.remove(key);
            tabs.closing.addAll(mine);
            return mine;
        }
    }


    /** 닫을 탭이다. 지킴이 풀렸는지는 부르는 쪽이 본다. */
    public Set<String> closing(Long userId) {
        Tabs tabs = users.get(userId);
        if (tabs == null) {
            return Set.of();
        }
        synchronized (tabs) {
            return Set.copyOf(tabs.closing);
        }
    }


    /** 그 탭을 닫았거나 닫을 필요가 없어졌다. 닫을 탭에서 뺀다. 그 사이 다시 누군가의 탭이 됐으면 거짓이고 닫지 않는다. */
    public boolean closed(Long userId, String tab) {
        Tabs tabs = users.get(userId);
        if (tabs == null) {
            return false;
        }
        synchronized (tabs) {
            return tabs.closing.remove(tab) && !tabs.owners.containsKey(tab) && !tabs.kept.contains(tab);
        }
    }


    /** 그 사용자의 기록이 있는 사용자다. 훑기가 닫을 탭을 다시 본다. */
    public List<Long> users() {
        return List.copyOf(users.keySet());
    }


    private static String ownerOf(Tabs tabs, String opener) {
        String current = opener;
        for (int depth = 0; current != null && depth <= MAX_OPENER_DEPTH; depth++) {
            String owner = tabs.owners.get(current);
            if (owner != null) {
                return owner;
            }
            current = tabs.openers.get(current);
        }
        return null;
    }


    /** 닫힌 지금 탭을 연 탭으로 되돌린다. 연 탭도 없으면 비운다. */
    private static String back(Tabs tabs, String tab, Set<String> ids) {
        String current = tabs.openers.get(tab);
        for (int depth = 0; current != null && depth <= MAX_OPENER_DEPTH; depth++) {
            if (ids.contains(current)) {
                return current;
            }
            current = tabs.openers.get(current);
        }
        return null;
    }


    private void update(Long userId, Instant startedAt, Consumer<Tabs> change) {
        read(userId, startedAt, tabs -> {
            change.accept(tabs);
            return null;
        });
    }


    private <T> T read(Long userId, Instant startedAt, Function<Tabs, T> reader) {
        // 켠 시각이 바뀌었으면 다시 켜진 브라우저다. 옛 탭 번호가 새 탭을 가리키지 않게 기록을 지운다. 모르는 시각(null)은 지금 기록을 쓴다
        Tabs tabs = users.compute(userId, (id, current) -> {
            if (current == null || startedAt != null && current.startedAt != null && !current.startedAt.equals(startedAt)) {
                return new Tabs(startedAt);
            }
            if (current.startedAt == null) {
                current.startedAt = startedAt;
            }
            return current;
        });
        synchronized (tabs) {
            return reader.apply(tabs);
        }
    }


    /** 브라우저 하나의 기록이다. 이 객체로 잠그고 쓴다. */
    private static final class Tabs {
        private Instant startedAt;
        /** 탭의 주인 열쇠다 */
        private final Map<String, String> owners = new HashMap<>();
        /** 열쇠의 지금 탭이다 */
        private final Map<String, String> current = new HashMap<>();
        /** 끝난 일의 탭 가운데 아직 닫지 못한 것이다 */
        private final Set<String> closing = new LinkedHashSet<>();
        /** 보여 주려고 남긴 탭이다. 어느 일의 것도 아니다 */
        private final Set<String> kept = new HashSet<>();
        /** 앞의 읽기에서 본 탭이다 */
        private final Set<String> seen = new HashSet<>();
        /** 탭에서 그 탭을 연 탭으로 가는 표다 */
        private final Map<String, String> openers = new HashMap<>();
        /** 앞의 읽기 때 차례를 쥔 열쇠다 */
        private String lastHolder;
        /** 앞의 읽기 때 사람 차지였는가 */
        private boolean lastHuman;


        private Tabs(Instant startedAt) {
            this.startedAt = startedAt;
        }
    }
}
