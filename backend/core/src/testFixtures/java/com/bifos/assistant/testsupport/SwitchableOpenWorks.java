package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 답 중 글 판단과 맡긴 일 구역이 읽는 맡긴 일 목록을 검사가 정하는 대역이다. 꺼 두면 실제 구현({@code DelegatedTaskStop})을 그대로 부른다
 * ({@link IntegrationTestDoubles} 의 빈, backend/docs/code-architecture.md 「기반 주석」). 켠 검사가 끝나면 공통 확장이 끈다.
 */
public class SwitchableOpenWorks implements OpenWorksSource {

    private final OpenWorksSource real;
    private volatile List<OpenWork> works;
    private volatile boolean stopResult;
    private volatile Runnable beforeList = () -> {
    };
    private final List<String> stopped = new CopyOnWriteArrayList<>();


    public SwitchableOpenWorks(OpenWorksSource real) {
        this.real = real;
    }


    /** 이 목록을 내고, 그만두기에는 {@code stops} 로 답한다. */
    public void use(List<OpenWork> listed, boolean stops) {
        works = List.copyOf(listed);
        stopResult = stops;
    }


    /** 목록을 읽기 전에 할 일이다. 대화 turn 입력은 질문을 저장하기 바로 앞에서 목록을 읽어, 그 사이 대기 줄이 바뀌는 순서를 만들 때 쓴다. */
    public void beforeList(Runnable action) {
        beforeList = action;
    }


    public List<String> stopped() {
        return List.copyOf(stopped);
    }


    public void reset() {
        works = null;
        stopResult = false;
        beforeList = () -> {
        };
        stopped.clear();
    }


    @Override
    public List<OpenWork> openWorks(CurrentUser owner, Long conversationId, Long currentRootExecutionId) {
        beforeList.run();
        List<OpenWork> listed = works;
        return listed == null ? real.openWorks(owner, conversationId, currentRootExecutionId) : listed;
    }


    @Override
    public boolean stop(CurrentUser owner, Long conversationId, String cardKey) {
        if (works == null) {
            return real.stop(owner, conversationId, cardKey);
        }
        stopped.add(cardKey);
        return stopResult;
    }
}
