package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.service.application.dto.BrowserImageSnapshot;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.RuntimeContainer;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.shared.config.LiveProperties;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 켜진 브라우저의 이미지가 설정의 이미지 태그, 기대 commit 과 같은 버전인지 본다
 * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」).
 *
 * <p>기대 commit 이 비어 있으면 아무것도 비교하지 않는다. 운영 배포가 태그와 commit 을 함께 넣기 전의 설정이다.
 *
 * <p>새로 켠 브라우저가 이미 다른 commit 을 알리면 지금 태그의 이미지 자체가 기대와 다른 것이다. 껐다 켜도 같은 이미지로 뜨므로 그 컨테이너는 기억해 두고
 * 다시 껐다 켜지 않는다. 사용자 요청은 그대로 받고, 어긋남은 운영 배포 검사가 {@link #snapshot()} 으로 알아챈다.
 */
@Component
@RequiredArgsConstructor
public class BrowserImageVersions {

    private final LiveProperties<BrowserProperties> properties;
    private final BrowserRuntime runtime;
    private final BrowserServiceLink service;
    /** 켤 때부터 기대와 다른 commit 을 알린 컨테이너다. 다시 켜도 나아지지 않아 버전 맞추기에서 뺀다. 그런 켜기는 드물어 지우지 않는다. */
    private final Set<String> staleAtStart = ConcurrentHashMap.newKeySet();


    /** 기대 commit 이 설정돼 태그와 commit 을 비교하는가. */
    public boolean checking() {
        return properties.current().imageCommit() != null;
    }


    /** 비교할 때 그 컨테이너의 태그가 설정과 다른가. 태그를 읽지 못하면 다르다고 보지 않는다. */
    public boolean tagDiffers(String containerId) {
        BrowserProperties settings = properties.current();
        if (settings.imageCommit() == null) {
            return false;
        }
        return runtime.image(containerId).filter(image -> !image.equals(settings.image())).isPresent();
    }


    /** 켤 때부터 기대와 다른 commit 을 알린 컨테이너로 적는다. */
    public void startedStale(String containerId) {
        staleAtStart.add(containerId);
    }


    /** 켤 때부터 기대와 다른 commit 을 알린 컨테이너인가. */
    public boolean wasStaleAtStart(String containerId) {
        return staleAtStart.contains(containerId);
    }


    /**
     * 지금 켜진 브라우저마다 태그와 서비스가 알린 commit 을 모은다. 브라우저마다 준비 확인을 한 번 부른다. 브라우저 기능이 꺼져 있으면 목록이 비어 있다.
     *
     * @throws RuntimeException 브라우저 proxy 의 목록을 읽지 못했다
     */
    public BrowserImageSnapshot snapshot() {
        BrowserProperties settings = properties.current();
        List<BrowserImageSnapshot.Running> browsers = new ArrayList<>();
        if (settings.enabled()) {
            for (RuntimeContainer container : runtime.list()) {
                if (container.running()) {
                    browsers.add(running(container.id()));
                }
            }
        }
        return new BrowserImageSnapshot(settings.imageCommit(), List.copyOf(browsers));
    }


    private BrowserImageSnapshot.Running running(String containerId) {
        String image = runtime.image(containerId).orElse(null);
        Optional<URI> address = runtime.cdpAddress(containerId);
        ServiceVersion version = address.map(cdp -> service.version(containerId, cdp)).orElse(ServiceVersion.UNREACHABLE);
        return new BrowserImageSnapshot.Running(image, version.commit(), version.reachable());
    }
}
