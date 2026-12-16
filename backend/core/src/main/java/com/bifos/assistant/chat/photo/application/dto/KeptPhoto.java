package com.bifos.assistant.chat.photo.application.dto;

/**
 * 받아 둔 사진이다.
 *
 * @param contentType 받은 사진의 형식. 머리 바이트로 확인한 그림 형식만 온다
 * @param bytes 사진 본문
 */
public record KeptPhoto(String contentType, byte[] bytes) {
}
