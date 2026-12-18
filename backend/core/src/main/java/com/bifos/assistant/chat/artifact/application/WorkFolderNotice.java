package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.dto.AgentFileTools;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화 turn 의 실행 입력 맨 앞 단락들이다. {@link ArtifactService#agentPreamble} 의 결과물 폴더와 스킬 단락 뒤에 "작업 폴더" 단락을 붙인다
 * (docs/features/agent/file-space-read/design.md 의 「"작업 폴더" 단락」, 스펙 REQ8).
 *
 * <p>작업 폴더 단락은 요청자 혼자 쓰는 에이전트에게만 넣는다(스펙 DECISION19). 그룹 공개 에이전트의 파일 도구는 요청자의 작업 폴더가 아니라 그 에이전트
 * 전용 공간을 본다. 켜진 toolset 을 읽지 못하면 넣지 않는다. 일시 장애 때 "읽을 수 없다" 는 틀린 안내를 넣지 않으려는 것이다.
 *
 * <p>{@code agentPreamble} 은 에이전트의 주인을 보지 않는 결과물 폴더 단락이라 그 메서드에 주인 판정을 넣지 않고 이 클래스가 붙인다.
 */
@Component
@RequiredArgsConstructor
public class WorkFolderNotice {
    public static final String READABLE = "[작업 폴더]\n"
        + "사용자가 말하는 \"작업 폴더\" 와 \"에이전트 작업 폴더\" 는 실행 공간의 /workspace/ 이고, 이 사용자의 에이전트와 대화가 함께 쓴다.\n"
        + "사용자가 작업 폴더에 파일을 만들어 달라고 하면 /workspace/ 아래에 파일 도구(없으면 셸)로 직접 쓴다. "
        + "그 파일은 사용자에게 줄 파일을 만들면 내 파일에 넣는다는 규칙의 예외다. 사용자가 내 파일에도 넣어 달라고 했을 때만 file_space_put 으로 넣는다.\n"
        + "그 폴더의 파일 내용을 물으면 파일 도구(없으면 셸)로 찾아 읽어 답한다. 찾지 못하거나 읽지 못하면 읽었다고 말하지 않는다.\n"
        + "\"내 파일\" 의 파일은 작업 폴더에 없을 수 있다. 사용자가 \"내 파일\" 이라고 하면 file_space_search 로 찾고 file_space_read 로 읽는다.\n"
        + "\n";
    public static final String UNREADABLE = "[작업 폴더]\n"
        + "이 에이전트는 파일 도구가 없어 작업 폴더(/workspace/)의 파일을 읽을 수 없다. 사용자가 물으면 읽을 수 없다고 답하고 내용을 지어내지 않는다.\n"
        + "\n";

    private final ArtifactService artifacts;
    private final AgentToolService agentTools;


    /**
     * @param requesterId 이 turn 을 요청한 사용자
     * @param noWorkFolder 하루 정리, 프로필 처음 나누기, 비서 제안 트리처럼 파일 도구를 받지 않는 turn 이면 참이다. 작업 폴더 단락을 넣지 않는다
     */
    public String preamble(Conversation conversation, Long requesterId, Agent agent, boolean noWorkFolder) {
        AgentFileTools tools = agentTools.fileTools(agent);
        String folder = artifacts.agentPreamble(conversation, tools.sandboxed());
        if (noWorkFolder || tools.workFolderReadable() == null || !agent.acceptsAttachmentsFrom(requesterId)) {
            return folder;
        }
        return folder + (tools.workFolderReadable() ? READABLE : UNREADABLE);
    }
}
