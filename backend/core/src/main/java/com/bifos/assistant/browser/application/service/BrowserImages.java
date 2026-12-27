package com.bifos.assistant.browser.application.service;

import com.bifos.assistant.browser.application.dto.BrowserImageSnapshot;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.browser.domain.HostedVersion;
import com.bifos.assistant.shared.config.LiveProperties;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 운영 배포 검사가 읽는 켜진 브라우저의 버전을 모은다. 기대 commit 은 배포 설정이라 설정에서 바로 읽는다. */
@Service
@RequiredArgsConstructor
public class BrowserImages {

    private final LiveProperties<BrowserProperties> properties;
    private final BrowserHost host;


    /**
     * 지금 켜진 브라우저마다 버전을 모은다. 브라우저 기능이 꺼져 있으면 목록이 비어 있다.
     *
     * @throws RuntimeException 브라우저를 갖고 있는 곳에 닿지 못했다
     */
    public BrowserImageSnapshot snapshot() {
        BrowserProperties settings = properties.current();
        List<BrowserImageSnapshot.Running> browsers = new ArrayList<>();
        if (settings.enabled()) {
            for (HostedBrowser hosted : host.list()) {
                if (hosted.running()) {
                    HostedVersion version = host.version(hosted.browser());
                    browsers.add(new BrowserImageSnapshot.Running(version.release(), version.commit(), version.reachable()));
                }
            }
        }
        return new BrowserImageSnapshot(settings.imageCommit(), List.copyOf(browsers));
    }
}
