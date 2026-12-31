package com.bifos.assistant.task.directedwrite.application.dto;

import com.bifos.assistant.connector.connection.application.dto.ScheduledWriteTool;
import com.bifos.assistant.task.domain.WriteTarget;
import java.util.List;

/**
 * 지시가 시킨 쓰기를 판단할 재료다.
 *
 * @param instruction 발화가 받은 지시
 * @param requests 대화에서 적은 지시면 그 근거가 되는, 사용자가 직접 쓴 글이다. 사용자가 화면에서 정한 지시면 빈 목록이다
 * @param target 묻지 않고 써도 되는 곳. 정하지 않았으면 null
 * @param open 고를 수 있는 도구
 */
public record DirectedWriteQuestion(String instruction, List<String> requests, WriteTarget target, List<ScheduledWriteTool> open) {

    public DirectedWriteQuestion {
        requests = List.copyOf(requests);
        open = List.copyOf(open);
    }


    /** 지시와 사용자의 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "DirectedWriteQuestion[requests=" + requests.size() + ", open=" + open.size() + "]";
    }
}
