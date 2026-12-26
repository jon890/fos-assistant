package com.bifos.assistant.chat.artifact.infra;

import com.bifos.assistant.shared.net.PreviewSource;

/**
 * 링크에서 받은 사진 하나다. 저장하지 않고 받기 경로의 응답으로만 쓴다.
 *
 * @param contentType {@code image/png}, {@code image/jpeg}, {@code image/webp}, {@code image/gif} 가운데 하나
 * @param bytes 받은 바이트 그대로
 * @param preview 웹 페이지에서 골랐으면 그 후보가 나온 자리. 링크가 사진 주소였으면 null 이다
 */
public record LinkImage(String contentType, byte[] bytes, PreviewSource preview) {
}
