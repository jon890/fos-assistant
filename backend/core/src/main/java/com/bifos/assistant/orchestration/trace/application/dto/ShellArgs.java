package com.bifos.assistant.orchestration.trace.application.dto;

/**
 * 도구 판정 질의가 셸 계열 호출과 함께 보낸 인자다(설계 open-agent-tools 「셸 명령 원문의 전달」). 서명을 확인한 값만 담는다.
 *
 * @param text fos-ctx 가 한 번 직렬화한 인자 글. 64 KiB 를 넘었으면 그 앞부분이다
 * @param totalBytes 인자 전체의 UTF-8 바이트 수. 자르지 않았으면 null 이다
 * @param totalSha256 인자 전체의 SHA-256. {@code totalBytes} 와 함께 있거나 함께 없다
 */
public record ShellArgs(String text, Long totalBytes, String totalSha256) {
}
