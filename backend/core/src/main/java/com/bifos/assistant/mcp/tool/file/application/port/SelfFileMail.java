package com.bifos.assistant.mcp.tool.file.application.port;

import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome;
import org.jspecify.annotations.Nullable;

/** 「내 파일」 의 파일 하나를 사용자가 연결한 계정 자신에게 보내는 길이다. 구현은 커넥터가 갖고 mcp 는 커넥터를 import 하지 않는다. */
public interface SelfFileMail {

    /**
     * 받는 주소는 받지 않는다. 보내기 직전에 연결한 계정에서 읽은 주소로만 보낸다.
     *
     * @param connectorId 보낼 연결. null 이면 하나뿐인 연결을 쓰고, 여럿이면 보내지 않고 고를 연결을 준다
     * @param attempt 되풀이한 호출을 가리는 값. 같은 값으로 같은 파일을 다시 부르면 보내지 않고 앞선 결과를 준다
     */
    SelfFileMailOutcome send(long userId, long fileId, @Nullable String connectorId, String attempt);
}
