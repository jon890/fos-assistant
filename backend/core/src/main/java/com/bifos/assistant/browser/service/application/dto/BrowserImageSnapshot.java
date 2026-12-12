package com.bifos.assistant.browser.service.application.dto;

import java.util.List;

/**
 * 운영 배포 검사가 읽는 켜진 브라우저의 이미지 버전이다. 사용자 키, 이름, 프로필 경로, 주소는 담지 않는다.
 *
 * @param expectedCommit 설정의 기대 commit. 비어 있으면 null 이다
 * @param browsers 지금 켜진 브라우저마다 하나
 */
public record BrowserImageSnapshot(String expectedCommit, List<Running> browsers) {

    /**
     * 켜진 브라우저 하나다.
     *
     * @param image 그 컨테이너를 만든 이미지 태그. 읽지 못했으면 null 이다
     * @param commit 서비스가 준비 응답에 알린 commit. 닿지 못했거나 알리지 않았으면 null 이다
     * @param reachable 서비스가 서명된 응답으로 답했는가
     */
    public record Running(String image, String commit, boolean reachable) {
    }
}
