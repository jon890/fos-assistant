package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 읽은 사람의 overlay 한 건이다.
 *
 * @param section {@code -choice} 를 뗀 절 key
 * @param marked 출처 표시가 있다. 바깥 글이나 사람이 묻지 않은 실행의 글이 섞였을 수 있다
 * @param placed 사이트의 공용 원문에 붙을 절이 있다. 공용 원문이 없는 사이트면 참이다
 */
public record PersonalOverlay(Long id, int revision, String section, String title, String body, boolean marked, boolean placed) {

    public String ref() {
        return "memory:" + id;
    }


    public String version() {
        return "r" + revision;
    }
}
