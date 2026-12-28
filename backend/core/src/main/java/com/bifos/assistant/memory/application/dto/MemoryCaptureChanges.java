package com.bifos.assistant.memory.application.dto;

/**
 * 고친 기록 하나의 고치기 전과 뒤의 본문이다.
 *
 * @param comparable 비교할 수 있는가. 어느 한쪽 버전이 지워졌거나 풀지 못하면 거짓이고 두 본문은 빈 글이다
 */
public record MemoryCaptureChanges(boolean comparable, String before, String after) {


    public static final MemoryCaptureChanges INCOMPARABLE = new MemoryCaptureChanges(false, "", "");

    public static MemoryCaptureChanges of(String before, String after) {
        return new MemoryCaptureChanges(true, before, after);
    }
}
