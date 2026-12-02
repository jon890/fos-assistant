package com.bifos.assistant.chat.attachment.application.dto;

import java.io.InputStream;

/**
 * 돌려줄 사진 한 장이나 문서 하나의 본문이다. 받은 쪽이 {@code body} 를 닫는다.
 *
 * @param contentType 올릴 때 저장한 형식
 * @param originalName 올릴 때의 이름. 문서를 내려받을 때 파일 이름으로 쓴다
 * @param byteSize 본문의 바이트 수
 * @param body 파일에서 읽는 스트림
 */
public record AttachmentContent(String contentType, String originalName, long byteSize, InputStream body) {
}
