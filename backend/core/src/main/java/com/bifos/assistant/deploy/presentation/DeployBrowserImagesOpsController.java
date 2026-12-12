package com.bifos.assistant.deploy.presentation;

import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.service.application.dto.BrowserImageSnapshot;
import com.bifos.assistant.deploy.config.DeployIntakeProperties;
import com.bifos.assistant.deploy.presentation.DeployIntakeDtos.BrowserImageView;
import com.bifos.assistant.deploy.presentation.DeployIntakeDtos.BrowserImagesResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 운영 배포 검사가 켜진 사용자 브라우저의 이미지 태그와 commit 을 읽는다. 받지 않기와 같은 배포 토큰으로 인증하고, 경로는 보안 설정에서 열려 있다.
 * 응답에 사용자 키, 이름, 프로필 경로, 주소를 넣지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class DeployBrowserImagesOpsController {
    private final BrowserImageVersions images;
    private final DeployIntakeProperties properties;


    @GetMapping(value = "/internal/ops/browser-images", produces = MediaType.APPLICATION_JSON_VALUE)
    public BrowserImagesResponse browserImages(HttpServletRequest request) {
        DeployOpsBearer.authenticate(properties.token(), request.getHeader("Authorization"));
        BrowserImageSnapshot snapshot = images.snapshot();
        return new BrowserImagesResponse(
            snapshot.expectedCommit(),
            snapshot.browsers().stream()
                .map(browser -> new BrowserImageView(browser.image(), browser.commit(), browser.reachable()))
                .toList());
    }
}
