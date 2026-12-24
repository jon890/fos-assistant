package com.bifos.assistant.quality.domain;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;

/**
 * 문항 차례 앞에 실행기가 평가 사용자에게 만드는 개인 요령 하나다(docs/features/admin/eval-screen-actions/design.md 의 "문항 준비"). 사이트의 절에 덧대는 줄이거나
 * 사이트 없는 주제의 본문이다. 칸의 모양과 길이는 비서의 작업 지식 쓰기 도구와 같은 검사를 묶음 읽기와 준비가 한다.
 *
 * @param site 사이트 key. 주제면 null 이다
 * @param section 절 key. 주제면 null 이다
 * @param overlay 그 절에 덧대는 줄. 주제면 비어 있다
 * @param topic 사이트 없는 일의 주제. 사이트 항목이면 null 이다
 * @param title 주제 요령의 제목. 사이트 항목이면 null 이다
 * @param content 주제 요령의 본문. 사이트 항목이면 null 이다
 */
public record EvalTaskKnowledgeSetup(String site, String section, List<TaskOverlay.Line> overlay, String topic, String title, String content) {

    public EvalTaskKnowledgeSetup {
        overlay = overlay == null ? List.of() : List.copyOf(overlay);
    }


    /** 사이트의 절에 덧대는 줄인가. */
    public boolean forSite() {
        return site != null;
    }


    /** 문항 안에서 겹치지 않아야 하는 이름이다. 주제의 저장 key 는 사용자마다 달라 여기서 만들지 않는다. */
    public String name() {
        return forSite() ? site + "--" + section : topic;
    }
}
