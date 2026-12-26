package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.hermes.domain.ConnectorField;
import java.util.List;

/**
 * 대화의 연결 카드가 그릴 것이다. 플러그인 선언과 그 사용자의 연결 상태만 담고 연결 값(비밀 앞부분 포함)은 담지 않는다
 * ({@code docs/features/browser/in-chat-login/design.md} 의 「PR5 연결 칸을 대화에서 받기」).
 *
 * @param status 그 사용자의 연결 상태 이름. 연결이 없으면 {@code DISCONNECTED}
 * @param saved 카드가 뜬 뒤 붙여 넣기 등록이나 단추 연결로 연결 값을 저장했는가. 「연결 다시 확인」 은 세지 않는다. 카드는 이 값이 참일 때만
 * 닫는다. 연결 칸이 선택이라 카드가 뜰 때 이미 {@code READY} 인 연결이 흔하다
 * @param available 카탈로그에 그 플러그인이 있는가. 거짓이면 칸과 단추 연결이 없다
 * @param oauth 단추 연결을 선언한 플러그인만 있다
 * @param examples 맡길 수 있는 일의 예시 제목이다. 선언한 순서로 {@link #MAX_EXAMPLES} 개까지이고 없으면 빈 목록이다
 * @param actionSummary 도구를 실행하는 방식이다. 카탈로그에 없는 플러그인이면 null
 * @param secretCopied 넣은 값의 사본이 에이전트 설정에도 남는가. 참이면 화면이 암호화해 저장한다는 문장을 보이지 않는다
 */
public record ConnectionCardView(
    String connectorId, String connectorTitle, String status, boolean saved, boolean available, OAuth oauth,
    List<Field> fields, List<String> examples, ConnectionActionSummary actionSummary, boolean secretCopied) {


    /** 카드에 보일 예시의 상한이다. 대화 안의 카드라 한 줄로 읽히는 수만 둔다. */
    public static final int MAX_EXAMPLES = 3;

    /**
     * 단추 연결 선언이다.
     *
     * @param ready 관리자가 앱 값을 넣어 지금 단추를 쓸 수 있는가
     * @param fields 단추로 연결하면 비워 두는 칸 key
     */
    public record OAuth(String provider, boolean ready, List<String> fields) {
    }

    /**
     * 선언한 입력 칸 하나다.
     *
     * @param options 선택지 칸인가. 카드는 선택지 칸을 그리지 않고 연결 화면으로 보낸다
     * @param guideUrl 값을 만드는 화면 주소. 없으면 null
     * @param guideText 그 화면에서 고를 것. 없으면 null
     */
    public record Field(
        String key, String label, String description, boolean secret, boolean required, String pattern, boolean options,
        String guideUrl, String guideText) {

        public static Field from(ConnectorField field) {
            return new Field(
                field.key(), field.label(), field.description(), field.secret(), field.required(), field.pattern(),
                field.options() != null,
                field.guide() == null ? null : field.guide().url(),
                field.guide() == null ? null : field.guide().text());
        }
    }
}
