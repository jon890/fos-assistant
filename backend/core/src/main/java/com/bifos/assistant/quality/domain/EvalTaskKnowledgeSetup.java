package com.bifos.assistant.quality.domain;

/**
 * 문항 차례 앞에 실행기가 평가 사용자에게 만드는 개인 요령 하나다(docs/features/admin/eval-screen-actions/design.md 의 「문항 준비」). 문서 열쇠는
 * {@code <site>--<section>} 이다. 칸의 모양과 길이는 비서의 작업 지식 쓰기 도구와 같은 검사를 묶음 읽기가 한다.
 *
 * @param site 사이트 이름. 평가 사용자의 다른 요령과 겹치지 않는 이름을 쓴다
 * @param section 구역 이름
 */
public record EvalTaskKnowledgeSetup(String site, String section, String title, String content) {

    /** 개인 요령의 문서 열쇠다. */
    public String documentKey() {
        return site + "--" + section;
    }
}
