package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;
import java.net.URI;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 메모리의 브라우저 서비스다. 주소마다 준비 확인의 답을 테스트가 정하고, 넘긴 열쇠와 지운 열쇠, 탭 정리와 준비 확인 호출을 적는다.
 * 서명과 전송은 {@code browser.service} 의 테스트가 본다.
 */
public final class FakeBrowserService implements BrowserServiceLink {

    private volatile Function<URI, ServiceState> states;
    private volatile BiConsumer<Long, URI> onTrim = (browserId, cdp) -> {
    };
    private volatile Consumer<String> onHand = containerId -> {
    };
    private volatile Set<BrowserUse> using = EnumSet.of(BrowserUse.AUTOMATION);
    private volatile boolean persistent = true;
    private volatile RuntimeException handFailure;
    private final List<String> handed = new CopyOnWriteArrayList<>();
    private final List<String> dropped = new CopyOnWriteArrayList<>();
    private final List<String> trimmed = new CopyOnWriteArrayList<>();
    private final List<String> pruned = new CopyOnWriteArrayList<>();
    private volatile RuntimeException pruneFailure;
    private final AtomicInteger stateCalls = new AtomicInteger();
    private final AtomicInteger attachedCalls = new AtomicInteger();
    private volatile Predicate<URI> attached = address -> true;
    /** 컨테이너마다 버전 조회의 답이다. 기본은 닿았고 commit 을 알리지 않는다. */
    private volatile Function<String, ServiceVersion> versions = containerId -> new ServiceVersion(true, null);


    private FakeBrowserService(Function<URI, ServiceState> states) {
        this.states = states;
    }


    /** 늘 준비된 서비스다. */
    public static FakeBrowserService ready() {
        return new FakeBrowserService(address -> ServiceState.READY);
    }


    /** Chromium 이 답하는지만 정한다. 거짓이면 서비스는 살아 있고 Chromium 이 답하지 않는 것이다. */
    public static FakeBrowserService chromium(Predicate<URI> alive) {
        return new FakeBrowserService(address -> alive.test(address) ? ServiceState.READY : ServiceState.CHROMIUM_DOWN);
    }


    public static FakeBrowserService states(Function<URI, ServiceState> states) {
        return new FakeBrowserService(states);
    }


    public FakeBrowserService answer(ServiceState state) {
        this.states = address -> state;
        return this;
    }


    public FakeBrowserService answer(Function<URI, ServiceState> next) {
        this.states = next;
        return this;
    }


    public FakeBrowserService onTrim(BiConsumer<Long, URI> hook) {
        this.onTrim = hook;
        return this;
    }


    /** 열쇠를 넘길 때 그 컨테이너 번호로 부른다. 켜기 전에 넘기는지 볼 때 쓴다. */
    public FakeBrowserService onHand(Consumer<String> hook) {
        this.onHand = hook;
        return this;
    }


    /** 서비스 동작을 쓰는 쪽을 정한다. 운영의 지금 목록은 자동만 쓴다. */
    public FakeBrowserService using(Set<BrowserUse> uses) {
        this.using = uses;
        return this;
    }


    public FakeBrowserService persistent(boolean value) {
        this.persistent = value;
        return this;
    }


    /** 열쇠 쓰기가 이 예외로 실패하게 한다. */
    public FakeBrowserService failHandingWith(RuntimeException failure) {
        this.handFailure = failure;
        return this;
    }


    /** 열쇠를 넘긴 컨테이너 번호다. */
    public List<String> handed() {
        return handed;
    }


    /** 열쇠 파일을 지운 프로필 키다. */
    public List<String> dropped() {
        return dropped;
    }


    /** 탭 정리를 부른 컨테이너 번호다. */
    public List<String> trimmed() {
        return trimmed;
    }


    /** 기록 파일 정리를 부른 「프로필 키@날짜」 다. */
    public List<String> pruned() {
        return pruned;
    }


    /** 기록 파일 정리가 이 예외로 실패하게 한다. 부른 것은 그대로 적는다. */
    public FakeBrowserService failPruningWith(RuntimeException failure) {
        this.pruneFailure = failure;
        return this;
    }


    public int stateCalls() {
        return stateCalls.get();
    }


    @Override
    public void handKey(String profileKey, String containerId) {
        if (handFailure != null) {
            throw handFailure;
        }
        handed.add(containerId);
        onHand.accept(containerId);
    }


    @Override
    public void dropKey(String profileKey) {
        dropped.add(profileKey);
    }


    @Override
    public boolean uses(BrowserUse use) {
        return using.contains(use);
    }


    @Override
    public ServiceState state(String containerId, URI cdp, BrowserUse use, boolean awaitRestart) {
        stateCalls.incrementAndGet();
        return states.apply(cdp);
    }


    /** 컨테이너마다 버전 조회의 답을 정한다. */
    public FakeBrowserService versions(Function<String, ServiceVersion> answer) {
        this.versions = answer;
        return this;
    }


    @Override
    public ServiceVersion version(String containerId, URI cdp) {
        return versions.apply(containerId);
    }


    /** 서비스가 Chromium 에 붙었는지의 답을 정한다. 기본은 늘 붙어 있다. */
    public FakeBrowserService attached(Predicate<URI> answer) {
        this.attached = answer;
        return this;
    }


    /** 붙었는지를 물은 횟수다. */
    public int attachedCalls() {
        return attachedCalls.get();
    }


    @Override
    public boolean attached(String containerId, URI cdp) {
        attachedCalls.incrementAndGet();
        return attached.test(cdp);
    }


    @Override
    public void trim(Long browserId, String containerId, URI cdp) {
        trimmed.add(containerId);
        onTrim.accept(browserId, cdp);
    }


    @Override
    public void pruneLogs(String profileKey, LocalDate todayUtc) {
        pruned.add(profileKey + "@" + todayUtc);
        if (pruneFailure != null) {
            throw pruneFailure;
        }
    }


    @Override
    public boolean keysPersist() {
        return persistent;
    }
}
