package com.bifos.assistant.worklog.application.dto;

/** 봉인하는 작업 기록 원문의 저장 모양이다. 칸의 이름과 순서가 저장하는 JSON 이다. */
public sealed interface PackedRaw {

    /** 상한 안이라 통째로 남긴 원문이다. */
    record Whole(String text) implements PackedRaw {
    }

    /**
     * 상한을 넘어 앞부분만 남긴 원문이다.
     *
     * @param bytes 전체 바이트 수
     * @param sha256 전체의 해시. 부르는 쪽이 길이만 알려 주면 null 이고, 없어도 칸은 둔다
     */
    record Head(String head, long bytes, String sha256) implements PackedRaw {
    }
}
