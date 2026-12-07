package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 답 중 글 판단과 맡긴 일 구역이 읽는 맡긴 일 목록을 검사가 정하는 대역이다. 꺼 두면 실제 구현({@code DelegatedTaskStop})을 그대로 부른다
 * ({@link IntegrationTestDoubles} 의 빈, backend/docs/code-architecture.md 「검사만 쓰는 대역」). 켠 검사가 끝나면 공통 확장이 끈다.
 */
public class SwitchableOpenWorks implements OpenWorksSource {

    private final OpenWorksSource real;
    private volatile List<OpenWork> works;
    private volatile boolean stopResult;
    private final List<String> stopped = new CopyOnWriteArrayList<>();


    public SwitchableOpenWorks(OpenWorksSource real) {
        this.real = real;
    }


    /** 이 목록을 내고, 그만두기에는 {@code stops} 로 답한다. */
    public void use(List<OpenWork> listed, boolean stops) {
        works = List.copyOf(listed);
        stopResult = stops;
    }


    public List<String> stopped() {
        return List.copyOf(stopped);
    }


    public void reset() {
        works = null;
        stopResult = false;
        stopped.clear();
    }


    @Override
    public List<OpenWork> openWorks(CurrentUser owner, Long conversationId, Long currentRootExecutionId) {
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
