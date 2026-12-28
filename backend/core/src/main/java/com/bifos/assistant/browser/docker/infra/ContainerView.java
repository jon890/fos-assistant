package com.bifos.assistant.browser.docker.infra;

import org.jspecify.annotations.Nullable;

/**
 * 프록시가 한 번 답한 컨테이너의 상태다.
 *
 * @param exitCode 끝났으면 종료 코드. 끝나지 않았으면 비어 있다
 * @param image 만들 때 쓴 이미지 태그. 읽지 못하면 비어 있다
 * @param routable 브라우저 망의 주소가 있는가
 */
public record ContainerView(@Nullable Integer exitCode, @Nullable String image, boolean routable) {
}
