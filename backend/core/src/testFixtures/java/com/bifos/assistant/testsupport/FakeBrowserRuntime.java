package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.RuntimeContainer;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 메모리에서 컨테이너를 흉내 내는 대역 proxy 다. 지운 컨테이너와 실패시킬 동작을 검사가 본다.
 *
 * <p>{@link IntegrationTestDoubles} 가 운영 {@link BrowserRuntime} 자리에 넣는다. 운영 코드는 브라우저 기능이 켜져 있을 때만 이 대역을
 * 부르므로, 기능을 끈 기본 상태의 검사에는 영향이 없다. {@link IntegrationTestIsolation} 이 검사 뒤에 {@link #reset()} 으로 비운다.
 * 서비스를 직접 만드는 검사는 새로 만들어 쓴다.
 */
public final class FakeBrowserRuntime implements BrowserRuntime {

    private final Map<String, RuntimeContainer> containers = new LinkedHashMap<>();
    private final List<String> removed = new ArrayList<>();
    private final Set<String> failingActions = ConcurrentHashMap.newKeySet();
    /** 이 동작을 상한이 찼다고 거절한다. */
    private final Set<String> fullActions = ConcurrentHashMap.newKeySet();
    /** 이 컨테이너를 멈추려 하면 실패한다. */
    private final Set<String> failingStops = ConcurrentHashMap.newKeySet();
    /** 끝난 컨테이너의 종료 코드다. */
    private final Map<String, Integer> exits = new LinkedHashMap<>();
    private final List<String> calls = new ArrayList<>();
    /** 비어 있지 않으면 켠 컨테이너가 곧바로 이 코드로 끝난다. */
    private Integer exitOnStart;
    /** 컨테이너를 만들 때 쓴 이미지 태그다. */
    private final Map<String, String> images = new LinkedHashMap<>();
    /** 다음에 만드는 컨테이너의 이미지 태그다. 비어 있으면 태그를 읽지 못하는 컨테이너다. */
    private String nextImage;

    private int sequence;


    @Override
    public synchronized BrowserRef create(String profileKey) {
        fail("create");
        String id = "c" + (++sequence);
        containers.put(id, new RuntimeContainer(new BrowserRef(id), profileKey, false));
        if (nextImage != null) {
            images.put(id, nextImage);
        }
        return new BrowserRef(id);
    }


    @Override
    public synchronized void start(BrowserRef browser) {
        String containerId = browser.value();
        fail("start");
        RuntimeContainer found = containers.get(containerId);
        containers.put(containerId, new RuntimeContainer(found.id(), found.profileKey(), exitOnStart == null));
        if (exitOnStart != null) {
            exits.put(containerId, exitOnStart);
        }
    }


    @Override
    public synchronized void stop(BrowserRef browser) {
        String containerId = browser.value();
        fail("stop");
        if (failingStops.contains(containerId)) {
            throw new IllegalStateException("browser proxy stop failed with status 500");
        }
        RuntimeContainer found = containers.get(containerId);
        if (found != null) {
            containers.put(containerId, new RuntimeContainer(found.id(), found.profileKey(), false));
        }
    }


    @Override
    public synchronized void remove(BrowserRef browser) {
        String containerId = browser.value();
        calls.add("remove:" + containerId);
        fail("remove");
        containers.remove(containerId);
        removed.add(containerId);
    }


    @Override
    public synchronized boolean locate(BrowserRef browser) {
        return containers.containsKey(browser.value()) && !exits.containsKey(browser.value());
    }


    @Override
    public synchronized Optional<String> image(BrowserRef browser) {
        return containers.containsKey(browser.value()) ? Optional.ofNullable(images.get(browser.value())) : Optional.empty();
    }


    /** 다음에 만드는 컨테이너가 이 이미지 태그로 만들어진 것으로 둔다. */
    public synchronized void nextImage(String image) {
        nextImage = image;
    }


    /** 있는 컨테이너의 이미지 태그를 바꾼다. 옛 태그로 켜진 브라우저를 흉내 낸다. */
    public synchronized void image(String containerId, String image) {
        images.put(containerId, image);
    }


    @Override
    public synchronized OptionalInt exitCode(BrowserRef browser) {
        String containerId = browser.value();
        fail("exitCode");
        calls.add("exitCode:" + containerId);
        Integer code = containers.containsKey(containerId) ? exits.get(containerId) : null;
        return code == null ? OptionalInt.empty() : OptionalInt.of(code);
    }


    @Override
    public synchronized List<RuntimeContainer> list() {
        fail("list");
        return List.copyOf(containers.values());
    }


    /** 지금 있는 컨테이너다. 번호 순이다. 검사가 비울 수도 있다. */
    public Map<String, RuntimeContainer> containers() {
        return containers;
    }


    /** 지운 컨테이너 번호다. 지운 순서대로다. */
    public List<String> removed() {
        return removed;
    }


    /** 여기 든 동작({@code create}, {@code start})은 상한이 찼다고 거절한다. */
    public Set<String> fullActions() {
        return fullActions;
    }


    /** 여기 든 동작({@code create}, {@code start}, {@code stop}, {@code remove}, {@code list})은 실패한다. */
    public Set<String> failingActions() {
        return failingActions;
    }


    /** 여기 든 컨테이너를 멈추려 하면 실패한다. */
    public Set<String> failingStops() {
        return failingStops;
    }


    /** 비어 있지 않으면 다음 켜기부터 컨테이너가 곧바로 이 종료 코드로 끝난다. */
    public synchronized void exitOnStart(Integer code) {
        exitOnStart = code;
    }


    /** 켜져 있던 컨테이너가 이 코드로 스스로 끝난 것으로 둔다. 지울 때까지 목록에 남는다. */
    public synchronized void exit(String containerId, int code) {
        RuntimeContainer found = containers.get(containerId);
        containers.put(containerId, new RuntimeContainer(found.id(), found.profileKey(), false));
        exits.put(containerId, code);
    }


    /** 종료 코드 읽기와 지우기를 부른 순서다. 「exitCode:c1」, 「remove:c1」 꼴이다. */
    public synchronized List<String> calls() {
        return List.copyOf(calls);
    }


    /** 표에 없는 컨테이너를 심는다. */
    public synchronized void plant(String id, String profileKey, boolean running) {
        containers.put(id, new RuntimeContainer(new BrowserRef(id), profileKey, running));
    }


    /** 컨테이너와 기록, 실패시킬 동작을 모두 비우고 번호를 처음부터 센다. */
    public synchronized void reset() {
        containers.clear();
        removed.clear();
        failingActions.clear();
        fullActions.clear();
        failingStops.clear();
        exits.clear();
        calls.clear();
        exitOnStart = null;
        images.clear();
        nextImage = null;
        sequence = 0;
    }


    private void fail(String action) {
        if (fullActions.contains(action)) {
            throw new ApiException(ErrorCode.BROWSER_CAPACITY, "too many browsers are running");
        }
        if (failingActions.contains(action)) {
            throw new IllegalStateException("browser proxy " + action + " failed with status 500");
        }
    }
}
