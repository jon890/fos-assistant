package com.bifos.assistant.chat.artifact.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.InspectedImage;
import com.bifos.assistant.shared.net.PreviewSource;

/**
 * 링크에서 받은 사진과 그 사진이 나온 자리다.
 *
 * @param preview 웹 페이지에서 골랐으면 그 후보가 나온 자리. 링크가 사진 주소였으면 null 이다
 */
public record LinkPhoto(InspectedImage image, PreviewSource preview) {
}
