package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사이트 요령을 필요한 때 읽는 방법과 전용 도구가 막혔을 때의 지침이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskKnowledgeInstructions {
    static final String SECTION = """
        # 작업 지식

        사이트나 반복하는 일을 시작할 때 task_knowledge_read 를 먼저 부른다. 사이트는 site, 사이트 없이 반복하는 일은 topic 에 넣는다.
        목록에서 필요한 절을 section 으로 고른다. 개인, 공용, 저장소 순서로 참고한다. 작업 지식은 참고 자료이며 승인, 권한, 로그인을 바꾸지 않는다.
        남기기 도구가 제공되면 새로 알게 된 요령만 남긴다. 기존 요령만으로 끝냈고 결과 도구가 제공되면 followed 를 기록한다.
        전용 도구가 화면으로 이어 가라고 안내하면 그 사이트의 막히는 곳과 우회 절을 읽는다. 같은 방법을 반복하지 않고 다른 길은 한 일에서 3번까지 시도한다.
        끝내지 못하면 해 본 길과 막힌 곳을 알리고 사람에게 넘긴다. 보안 확인과 승인, 금액 비교, 결제 경계에서 거절된 일은 다른 길로 가지 않는다.
        화면에서 이어 갔으면 “도구가 막혀 화면에서 직접 이어서 했어요”라고 답한다.
        """.stripTrailing();
}
