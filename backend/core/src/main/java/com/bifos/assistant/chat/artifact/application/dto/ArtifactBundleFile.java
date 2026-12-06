package com.bifos.assistant.chat.artifact.application.dto;

/**
 * 묶음 안 파일 하나다.
 *
 * @param path 대화 폴더 안의 고른 상대 경로
 * @param byteSize 훑을 때의 평문 바이트 수
 * @param sha256 저장할 본문의 SHA-256 16진수
 * @param rewritten 받은 이미지 또는 주소를 바꾼 본문
 * @param originalSha256 주소를 바꾸기 전 본문을 다시 읽어 확인할 SHA-256
 */
public record ArtifactBundleFile(String path, long byteSize, String sha256, byte[] rewritten, String originalSha256) {

    public ArtifactBundleFile(String path, long byteSize, String sha256) {
        this(path, byteSize, sha256, null, null);
    }

}
