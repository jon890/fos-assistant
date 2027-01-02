package com.bifos.assistant.shared.error;

import com.bifos.assistant.shared.contract.common.ErrorResponse;
import org.springframework.http.HttpStatus;

/** 웹 클라이언트에 돌려주는 고정 오류 코드다. */
public enum ErrorCode {
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    /** 관리자가 허용 목록에서 끈 사용자의 웹 토큰이다. 웹이 이 코드를 받으면 세션을 끊는다(ADR-059). */
    ACCESS_REVOKED(HttpStatus.UNAUTHORIZED),
    FORBIDDEN(HttpStatus.FORBIDDEN),
    CONVERSATION_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 요청 UUID의 내용 또는 현재 관찰 revision이 다르다. */
    MEDIA_OBSERVATION_CONFLICT(HttpStatus.CONFLICT),
    /** 관찰 본문을 암호화할 수 없어 새 저장을 거절한다. */
    MEDIA_ENCRYPTION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    AGENT_NOT_FOUND(HttpStatus.NOT_FOUND),
    MEMORY_NOT_FOUND(HttpStatus.NOT_FOUND),
    TASK_KNOWLEDGE_PROPOSAL_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
    TASK_KNOWLEDGE_PROPOSAL_PRIVATE(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 없는 실행과 남의 실행을 같은 응답으로 숨긴다. 번호를 훑어 남의 것이 있는지 알아낼 수 없게 한다. */
    EXECUTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    EXECUTION_NOT_RUNNING(HttpStatus.CONFLICT),
    CONVERSATION_BUSY(HttpStatus.CONFLICT),
    PLAN_CHANGED(HttpStatus.CONFLICT),
    PLAN_CLOSED(HttpStatus.CONFLICT),
    /** 그 사용자가 여러 대화와 위임으로 동시 실행 한도를 모두 쓰고 있다(ADR-069). */
    USER_BUSY(HttpStatus.CONFLICT),
    /** 배포 중이라 Hermes 실행을 새로 여는 요청을 잠깐 받지 않는다. 시작 전 거절이라 화면은 글을 입력창에 되돌린다(무중단 배포 설계). */
    SERVICE_UPDATING(HttpStatus.CONFLICT),
    /** 먼저 살펴보기를 막는 까닭이 있다. 까닭은 싣지 않고 화면이 상태를 다시 읽어 그린다(ADR-080). */
    PROACTIVE_CHECK_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 사건 조회 중 감지를 끄거나 바인딩을 떼어 실행 예약을 정상 취소했다. */
    EVENT_WATCH_DISABLED(HttpStatus.CONFLICT),
    /** 없는 보고와 다른 사용자의 보고를 같은 응답으로 숨긴다. */
    PROACTIVE_CHECK_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 대기 메시지가 상한에 닿았다. 개수가 찼거나, 더하면 합친 글이 메시지 길이 상한을 넘는다. */
    PENDING_QUEUE_FULL(HttpStatus.CONFLICT),
    /** 취소하려는 대기 메시지가 이미 보내졌거나 없다. 남의 대화의 대기 메시지도 같은 응답으로 숨긴다. */
    PENDING_MESSAGE_NOT_FOUND(HttpStatus.NOT_FOUND),
    MESSAGE_NOT_LATEST(HttpStatus.CONFLICT),
    /** 답장으로 집은 메시지가 이 대화에 없다. 다른 대화와 남의 메시지도 같은 응답으로 숨긴다(스펙 chat-reference REQ14). */
    MESSAGE_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 답장으로 집은 사진이나 그림의 파일이 지워졌거나 보관 기간이 지났다(스펙 chat-reference REQ9). */
    REPLY_SOURCE_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 그 대화의 전달 묶음이 아니거나 없는 묶음이다. 남의 대화의 묶음도 같은 응답으로 숨긴다(ADR-075). */
    DELIVERY_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 묶음이 {@code DELIVERING} 이나 {@code DELIVERED} 이거나, 넘길 결과가 남지 않았거나, 대화에 흐름이 붙었다(ADR-075). */
    DELIVERY_NOT_RETRYABLE(HttpStatus.CONFLICT),
    /** 맡은 실행의 질문에 이미 답했다. 답은 한 번만 받는다(docs/features/agent/delegated-ask/design.md 의 「답하기」). */
    ASK_ALREADY_ANSWERED(HttpStatus.CONFLICT),
    /** 그 질문의 일이 끝나거나 그만둬 질문이 닫혔다. */
    ASK_CLOSED(HttpStatus.CONFLICT),
    MEMORY_SCOPE_REQUIRED(HttpStatus.BAD_REQUEST),
    /** 기억을 암호화하거나 풀 주인 데이터 key 를 쓸 수 없다. 평문으로 내려 저장하지 않는다(ADR-20261103 / memory-encryption). */
    MEMORY_ENCRYPTION_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 같은 주인과 collection 에 같은 이름의 문서가 이미 있다(ADR-057). */
    MEMORY_DOCUMENT_EXISTS(HttpStatus.CONFLICT),
    /** 화면이 읽은 판이 지금 판이 아니다. 그 사이에 다른 수정이 있었다(ADR-057). */
    MEMORY_REVISION_CONFLICT(HttpStatus.CONFLICT),
    AGENT_DISABLED(HttpStatus.CONFLICT),
    /** 다른 요청이 같은 에이전트 설정을 바꾸고 있어 잠금 대기 시간이 지났다. */
    AGENT_BUSY(HttpStatus.CONFLICT),
    /** 기본 비서는 지울 수 없다(docs/features/agent/agent-team/spec.md 의 DECISION24). */
    PRIMARY_AGENT_PROTECTED(HttpStatus.CONFLICT),
    /** 기본 비서의 연결은 서버가 붙이고, 화면에서 붙이거나 떼지 않는다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」). */
    PRIMARY_AGENT_NO_CONNECTIONS(HttpStatus.CONFLICT),
    /**
     * 연결이 붙은 에이전트는 주인을 바꾸지 못한다. 남의 값이 든 profile 이 새 주인에게 넘어가고, 새 주인은 남의 연결이라 떼지도
     * 못한다. 지금 주인이 먼저 뗀다(ADR-20261204 / connector-binding).
     */
    /** 셸이나 파일 도구를 켜려 했지만 Hermes 쪽 사용자별 격리 실행 공간이 준비되지 않았다(ADR-086). 도구 목록은 바뀌지 않았다. */
    AGENT_SANDBOX_UNAVAILABLE(HttpStatus.CONFLICT),
    /**
     * 셸이나 파일 등급의 도구를 켜거나 켠 채 두려 했지만 그 에이전트에 올린 스킬 가운데 환경 값이나 자격 증명 파일을 요청하는
     * 것이 있다(ADR-086). Hermes 가 그 값을 실행 공간에 넣으므로 그 스킬을 먼저 고치거나 지워야 한다. 도구 목록은 바뀌지
     * 않았다.
     */
    AGENT_SKILL_REQUESTS_SECRETS(HttpStatus.CONFLICT),
    /**
     * 에이전트의 런타임을 Hermes 가 아닌 것으로 두지 못한다. 관리자 자신이나 평가 전용 사용자가 주인인 에이전트가 아니거나, 그
     * 런타임이 서버 설정에서 꺼져 있다(docs/features/platform/runtime-abstraction/spec.md DECISION14, DECISION18). 값은 바뀌지 않았다.
     */
    AGENT_RUNTIME_NOT_ALLOWED(HttpStatus.CONFLICT),
    /** 요청자가 만들 수 있는 에이전트 수를 이미 채웠다. 지운 에이전트는 세지 않는다. */
    AGENT_LIMIT_REACHED(HttpStatus.CONFLICT),
    /** Hermes가 저장 뒤 읽은 toolset 목록을 요청한 목록과 다르게 돌려줬다. */
    AGENT_TOOLS_NOT_APPLIED(HttpStatus.BAD_GATEWAY),
    /** 호출자에게 연결한 Hermes profile이 없다. 다른 사용자의 profile을 빌리지 않는다. */
    HERMES_BINDING_MISSING(HttpStatus.CONFLICT),
    /** 바인딩은 있지만 이 호스트에 API key가 준비되지 않았다. */
    HERMES_PROFILE_KEY_MISSING(HttpStatus.CONFLICT),
    HERMES_BINDING_DISABLED(HttpStatus.CONFLICT),
    /** 그 이름의 profile 이 Hermes 에 이미 있다. 덮지 않고 멈춘다. */
    HERMES_PROFILE_EXISTS(HttpStatus.CONFLICT),
    /** 그 메일 주소가 허용 목록에 이미 있다. 무엇이 겹쳤는지 화면이 말할 수 있게 따로 적는다. */
    PERSON_EMAIL_TAKEN(HttpStatus.CONFLICT),
    /** 그 profile 이름을 허용 목록이나 에이전트가 이미 쓴다. */
    PERSON_PROFILE_TAKEN(HttpStatus.CONFLICT),
    PERSON_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 켜져 있는 사람에게는 정리를 예약할 수 없다. 먼저 꺼야 한다. */
    PERSON_STILL_ENABLED(HttpStatus.CONFLICT),
    /**
     * profile 을 만들다 실패해 만든 것을 되돌렸다.
     *
     * <p>되돌렸으므로 같은 이름으로 다시 시도할 수 있다. 되돌리기까지 실패한 경우는 이 코드가 아니라
     * 원래 실패한 오류가 그대로 올라오고, 되돌리기 실패는 로그에만 남는다.
     */
    HERMES_PROVISION_FAILED(HttpStatus.BAD_GATEWAY),
    HERMES_RUN_FAILED(HttpStatus.BAD_GATEWAY),
    HERMES_RUN_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT),
    HERMES_UNAVAILABLE(HttpStatus.BAD_GATEWAY),
    /** Hermes 가 다시 뜨며 도는 run 을 잃었다. Control Plane 이 그 run 을 해제하고 실패로 적는다. 화면 문구는 연결 실패와 같다. */
    REMOTE_RUN_LOST(HttpStatus.BAD_GATEWAY),
    /**
     * Hermes 가 동시 실행 한도에 닿아 429 로 거절했다.
     *
     * <p>공유 gateway 는 한도를 모든 profile 이 나눠 쓰므로, 한 사람이 한도를 채우면 다른 사람의
     * 대화가 이 코드로 실패한다. Hermes 에 닿지 못한 것과 원인이 달라 따로 적는다. 여기서 다시
     * 보내지 않는다. 붐비는데 다시 보내면 더 붐빈다.
     */
    HERMES_BUSY(HttpStatus.TOO_MANY_REQUESTS),
    /**
     * 고른 provider 의 계정이 전부 막혀 그 실행이 실패했다. 다른 모델로 넘기지 않는다.
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    PROVIDER_BLOCKED(HttpStatus.BAD_GATEWAY),
    /**
     * 고른 모델의 사용 한도가 차서 그 실행이 실패했다. 다른 모델로 넘기지 않는다.
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    MODEL_QUOTA_EXHAUSTED(HttpStatus.BAD_GATEWAY),
    /** 사용자가 오늘 공용 계정으로 쓸 수 있는 금액을 다 썼고 넘길 자기 구독이 없다. 다음 0시에 다시 채워진다. 제공자의 한도가 찬 {@link #MODEL_QUOTA_EXHAUSTED} 와 다르다. */
    SHARED_QUOTA_EXHAUSTED(HttpStatus.CONFLICT),
    /**
     * 실행이 성공으로 끝났는데 답 글이 비었고, 한 번 다시 물어도 비었다(answer-quality 스펙 REQ21). 화면은 질문 아래 「다시 시도」 를 보인다.
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    EMPTY_ANSWER(HttpStatus.BAD_GATEWAY),
    /** 하위 에이전트 실행이 실패했다. 실행 줄의 {@code error_code}에도 적는다. */
    ORCHESTRATION_STEP_FAILED(HttpStatus.BAD_GATEWAY),
    /**
     * 화면이 보고 있던 본문이 지금 본문이 아니다.
     *
     * <p>{@code SOUL.md} 에는 판 번호가 없어 값으로만 달라진 것을 안다. 쓰기 직전에 다시 읽어 화면이
     * 받아 간 지문과 다르면 거절하고, 화면이 새 본문을 다시 읽는다.
     */
    PERSONA_STALE(HttpStatus.CONFLICT),
    /**
     * 그 첨부가 있었지만 보관 기간이 지났거나 사용자가 지워 파일이 없다.
     *
     * <p>있었다는 것을 알리는 응답이라 없는 첨부와 남의 첨부에는 쓰지 않는다. 그 둘은
     * {@code CONVERSATION_NOT_FOUND} 로 숨긴다. 없는 번호에 이 코드를 내면 번호를 훑어 남의 것이 있는지
     * 알아낼 수 있다. 원고 참조 입력에서는 쓸 수 없는 모든 번호에 이 응답을 써서 존재 여부를 구분하지 않는다.
     */
    ATTACHMENT_GONE(HttpStatus.GONE),
    /** 원고의 현재 판이 요청과 다르다. */
    CONTENT_DRAFT_CONFLICT(HttpStatus.CONFLICT),
    /** 원고가 고정한 원본이나 관찰을 더 이상 쓸 수 없다. */
    CONTENT_DRAFT_STALE(HttpStatus.CONFLICT),
    /** 같은 원고의 앞 저장 결과가 UNKNOWN 으로 남아 있어 새 snapshot 저장을 받지 않는다. 결과 조회로 풀리면 다시 받는다. */
    CONTENT_DRAFT_RESULT_UNKNOWN(HttpStatus.CONFLICT),
    /** 원고의 보관 기간이 끝났다. */
    CONTENT_DRAFT_GONE(HttpStatus.GONE),
    /** 일시 장애로 원고 본문을 사용할 수 없다. */
    CONTENT_DRAFT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    CONTENT_DRAFT_JOB_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /**
     * 새로 쓰는 원고가 같은 사진을 두 이미지 블록에 두었다. 블로그 커넥터의 사진 자리는 파일 이름만 담아 두 자리를 구별하지
     * 못하므로 저장 전에 막는다. 형식 오류와 달리 모델과 화면이 고칠 방법을 알 수 있게 따로 적는다.
     */
    CONTENT_DRAFT_DUPLICATE_PHOTO(HttpStatus.BAD_REQUEST),
    /**
     * 대화 폴더에 그 파일이 없거나, 내주지 않는 확장자이거나, 실제 경로가 대화 폴더 밖이다.
     *
     * <p>세 경우를 가르지 않는다. 가르면 폴더 밖에 무엇이 있는지 훑어 알아낼 수 있다.
     */
    ARTIFACT_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 결과물이 있었지만 보관 기간이 지나 파일을 지웠다. 행에 지운 시각이 적힌 경로에만 쓴다. */
    ARTIFACT_GONE(HttpStatus.GONE),
    /**
     * 보관할 수 없는 결과물이다. HTML·CSS·사진이 아니거나, 외부 주소나 {@code data:} 주소, 대화 폴더 밖 주소를 부르거나,
     * 부르는 파일이 없거나 받지 않는 형식이거나, 파일 하나·묶음·파일 수 상한을 넘었다.
     *
     * <p>묶음은 통째로 거절한다. 사진이 빠진 HTML 을 완성본으로 보관하지 않으려는 것이다.
     */
    ARTIFACT_VAULT_UNSUPPORTED(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 사용자의 보관 용량이 찼다. 새 보관만 거절하고 이미 보관한 것은 건드리지 않는다. */
    ARTIFACT_VAULT_FULL(HttpStatus.CONFLICT),
    /**
     * 암호화가 꺼져 있거나 key 를 쓸 수 없어 보관하거나 열 수 없다. 평문으로 대신 두지 않는다.
     *
     * <p>동시에 도는 보관의 자리가 없을 때도 이 코드로 거절한다. 잠시 뒤 다시 하면 된다.
     */
    ARTIFACT_VAULT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /**
     * 그림을 고칠 바탕으로 가리킨 것이 그 실행의 대화에 보낸 사진이나 그 대화에서 만든 그림이 아니다(ADR-20261120 / image-source).
     *
     * <p>모양이 틀린 가리킴, 남의 대화의 번호, 없는 번호, 요청자가 보내지 않은 사진, 없는 제목을 가르지 않는다. 가르면 번호를 훑어
     * 남의 것이 있는지 알아낼 수 있다. 404 가 아니다. fos-ctx 는 404 를 받기 경로가 없는 옛 Control Plane 으로 읽는다.
     */
    IMAGE_SOURCE_UNKNOWN(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 그림을 고칠 바탕으로 가리킨 사진이나 그림이 있었지만 지웠거나 보관 기간이 지나 파일이 없다. */
    IMAGE_SOURCE_GONE(HttpStatus.GONE),
    /**
     * 사용자가 보낸 링크가 https 가 아니거나, 이름이 풀리지 않거나, 내부망이나 금지 목록의 주소이거나, 넘기기가 너무 많다
     * (ADR-20261120 / link-image-source). 풀리지 않는 이름과 막힌 주소를 가르지 않는다. 가르면 서버 쪽 DNS 의 내부 이름을 알아낼 수 있다.
     */
    IMAGE_SOURCE_LINK_BLOCKED(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 링크가 받는 사진 형식이 아니고 페이지에 사진 후보도 없거나, 후보를 모두 받지 못했다. */
    IMAGE_SOURCE_LINK_NO_IMAGE(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 링크의 사진이 받기 상한을 넘는다. */
    IMAGE_SOURCE_LINK_TOO_LARGE(HttpStatus.UNPROCESSABLE_ENTITY),
    /** 링크를 열지 못했다. 연결 실패, 200 이 아닌 답, 제한 시간, 동시 받기 초과다. 쇼핑몰이 자동 요청을 막았을 수 있다. */
    IMAGE_SOURCE_LINK_FAILED(HttpStatus.BAD_GATEWAY),
    /** 그 대화에 없는 답이거나, 그 답의 결과 항목 사진 칸에 없는 주소다. 남의 답과 없는 답을 가르지 않는다. */
    ANSWER_PHOTO_UNKNOWN(HttpStatus.NOT_FOUND),
    /** 답을 저장한 뒤 사진을 보이는 기간이 지났다. */
    ANSWER_PHOTO_EXPIRED(HttpStatus.GONE),
    /** 답 사진을 받지 못했다. 공개 웹 주소가 아니거나, 그림이 아니거나, 크기 상한을 넘거나, 쇼핑몰이 답하지 않았다. */
    ANSWER_PHOTO_UNAVAILABLE(HttpStatus.UNPROCESSABLE_ENTITY),
    /**
     * MCP 호출의 {@code _fos_ctx} 를 믿을 수 없거나, 그것이 가리키는 origin 실행을 하나로 정하지 못했다.
     *
     * <p>서명 없음, 서명 틀림, origin 없음, origin 둘 이상을 가르지 않는다. 가르면 모델이 어느 값을 흉내 내야
     * 통과하는지 훑어 알아낼 수 있다. 이유는 서버 로그에만 남긴다. 근거는 ADR-031 이다.
     */
    MCP_CALL_CONTEXT_INVALID(HttpStatus.FORBIDDEN),
    /**
     * 하위 에이전트 session 을 등록할 수 없다.
     *
     * <p>서명, 부모, session 값 중 무엇이 틀렸는지 밖에 알리지 않는다. 가르면 남의 session 이 도는지 훑어 알아낼
     * 수 있다. 이유는 서버 로그에만 남긴다. 근거는 ADR-037 이다.
     */
    SESSION_BINDING_REJECTED(HttpStatus.FORBIDDEN),
    /**
     * 커넥터 도구 호출의 판정 요청을 믿을 수 없다.
     *
     * <p>본문의 모양과 서명 중 무엇이 틀렸는지 밖에 알리지 않는다. 이유는 서버 로그에만 남긴다. hook 은 이 답을 받으면
     * 그 호출을 막는다. 근거는 ADR-049 이다.
     */
    CONNECTOR_POLICY_REJECTED(HttpStatus.FORBIDDEN),
    /**
     * 도구 판정 요청을 믿을 수 없다.
     *
     * <p>본문의 모양과 서명 중 무엇이 틀렸는지 밖에 알리지 않는다. hook 은 이 답을 받으면 그 호출을 막는다. 404 가 아니어야 한다.
     * hook 이 404 를 판정 경로가 없는 옛 Control Plane 으로 읽기 때문이다(ADR-20261105 / event-watch).
     */
    TOOL_GUARD_REJECTED(HttpStatus.FORBIDDEN),
    /** 그 하위 에이전트 session 이 다른 origin 실행으로 이미 등록돼 있다. 덮어쓰지 않는다. */
    SESSION_BINDING_CONFLICT(HttpStatus.CONFLICT),
    /** 끝 소식을 보낸 하위 에이전트 session 의 등록이 없다. 플러그인은 로그만 남긴다(ADR-20261117 / native-delegation-wake). */
    SESSION_BINDING_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 에이전트의 지금 버전 디렉터리에 그 이름의 올린 스킬이 없다. */
    SKILL_NOT_FOUND(HttpStatus.NOT_FOUND),
    /**
     * Hermes 가 이미 같은 이름의 스킬을 갖고 있다.
     *
     * <p>profile 로컬 스킬이 외부 스킬보다 먼저 선택되므로 같은 이름으로 올리면 올린 것이 가려진다.
     * 근거는 ADR-034 다.
     */
    SKILL_NAME_TAKEN(HttpStatus.CONFLICT),
    /**
     * 저장하는 스킬에 {@code scripts/} 가 있는데 그 에이전트가 실행 공간에서 스크립트를 돌릴 수 없다.
     *
     * <p>API 도구에 {@code terminal} 이 꺼져 있거나, 대시보드 plugin 이 그 profile 의 실행 공간이 없다고 거절했다. 스킬은
     * 바뀌지 않았다. 근거는 ADR-20261009-skill-package 다.
     */
    SKILL_SCRIPTS_NEED_SANDBOX(HttpStatus.CONFLICT),
    /** 미리보기 뒤에 지금 스킬이 바뀌었거나, 덮어쓰기를 확인받지 않았다. 스킬은 바뀌지 않았다. */
    SKILL_CHANGED(HttpStatus.CONFLICT),
    /** 올린 스킬 묶음이 검사를 통과하지 못했다. 메시지에 첫 문제의 까닭과 경로가 있다. */
    SKILL_PACKAGE_INVALID(HttpStatus.BAD_REQUEST),
    /**
     * 예약 작업의 지시나 다른 에이전트에게 맡기는 글이 부른 스킬이 그 에이전트의 켜진 스킬이 아니다.
     *
     * <p>Hermes 에 보내지 않는다. 예약 작업의 지시를 다시 시도할 때도 같다. 사람이 쓴 대화 글은 이 코드로 거절하지 않고 보통 글로 보낸다. {@code skills} toolset 이 꺼진 에이전트는
     * 켜진 스킬이 없는 것으로 본다. 근거는 ADR-035 다.
     */
    SKILL_COMMAND_UNKNOWN(HttpStatus.BAD_REQUEST),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    ATTACHMENT_INSPECTION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY),
    ATTACHMENT_INSPECTION_LIMIT(HttpStatus.UNPROCESSABLE_ENTITY),
    /**
     * 그룹이 숨긴 provider 나 모델을 고르거나 그것으로 실행하려 했다. 다른 모델로 바꾸지 않는다(ADR-20261204 / group-model-visibility).
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    MODEL_HIDDEN(HttpStatus.CONFLICT),
    /**
     * 공용 단계표가 비었거나 옛 칸에 provider 가 없는데 profile 에도 실제 기본 모델이 없어, 보낼 모델을 정하지 못했다. 사용자가 고를 다른 모델이
     * 없고 관리자가 모델 단계를 채워야 풀린다.
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    MODEL_NOT_CONFIGURED(HttpStatus.CONFLICT),
    /**
     * 대화가 고른 개인 구독 범주를 토큰이 없어 쓸 수 없다. Hermes 를 부르지 않고 실행을 실패로 남긴다(Claude 구독 스펙 REQ17).
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    MODEL_CATEGORY_UNAVAILABLE(HttpStatus.CONFLICT),
    /**
     * 대화가 고른 개인 구독 범주의 provider 선언을 Control Plane 이 뜬 뒤 한 번도 읽지 못했다. 말없이 공용 계정으로 돌리지 않는다.
     *
     * <p>실행 줄에 남는 이름이기도 하다.
     */
    MODEL_PROVIDER_UNREADABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 관리자가 이름으로 추가하려는 모델이 사진을 받지 않는다. 개인 구독의 모델은 모두 사진을 받아야 한다. */
    MODEL_NO_IMAGE_INPUT(HttpStatus.BAD_REQUEST),
    /** 관리자가 이름으로 추가하려는 모델이 그림이나 동영상을 만들고 글로 답하지 않는다. */
    MODEL_NO_TEXT_OUTPUT(HttpStatus.BAD_REQUEST),
    /** 관리자가 그 개인 구독 범주를 켜지 않았거나, 선언에 토큰 칸이 없거나, 그 구독이 받지 않는 방법으로 연결하려 했다(Claude 구독 스펙 REQ2). */
    SUBSCRIPTION_NOT_OFFERED(HttpStatus.CONFLICT),
    /** 그 구독의 연결을 끊는 중이라 새로 연결할 수 없다. 에이전트의 사본을 모두 지운 뒤 다시 연결한다. */
    SUBSCRIPTION_REMOVING(HttpStatus.CONFLICT),
    /** 넣은 토큰이 provider 선언의 형식에 맞지 않는다. 저장하지 않는다(Claude 구독 스펙 REQ2). */
    SUBSCRIPTION_TOKEN_FORMAT(HttpStatus.BAD_REQUEST),
    /** KEK 나 사용자 데이터 key 를 쓸 수 없거나 선언을 읽지 못해 지금은 토큰을 저장할 수 없다. 평문으로 내려 저장하지 않는다(Claude 구독 스펙 REQ3). */
    SUBSCRIPTION_TOKEN_UNSTORABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 커넥터의 확인 도구가 입력한 값을 거절했다. 공통 어휘 {@code credential_rejected} 다(ADR-20261204 / connector-setup-probes). */
    CONNECTOR_CREDENTIAL_REJECTED(HttpStatus.BAD_REQUEST),
    /** 입력한 값으로는 그 대상에 접근할 수 없다. 공통 어휘 {@code forbidden} 이다. */
    CONNECTOR_FORBIDDEN(HttpStatus.FORBIDDEN),
    /** 커넥터의 서비스나 카탈로그에 닿지 못했다. 공통 어휘 {@code unavailable} 이다. */
    CONNECTOR_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 카탈로그에 없고 그 사용자의 연결도 없는 커넥터다. */
    CONNECTOR_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 외부 설치, 확인, 해제가 실패했다. */
    CONNECTOR_OPERATION_FAILED(HttpStatus.BAD_GATEWAY),
    /** 선택지 조회, 등록, 연결 확인이 사용자별 호출 제한을 넘었다. 외부를 부르지 않고 거절한다. */
    CONNECTOR_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    /** 파일이 그 연결로 보낼 수 있는 크기를 넘는다. 보내기 전에 거절한다. */
    FILE_SEND_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    /** 없는 승인 줄과 남의 승인 줄과 남의 상시 허락을 같은 응답으로 숨긴다. 관리자에게도 같다(ADR-050). */
    CONNECTOR_ACTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 승인 줄은 이미 승인, 거절, 만료 가운데 하나로 끝났다. 같은 승인을 두 번 눌러도 실행은 한 번이다. */
    CONNECTOR_ACTION_NOT_PENDING(HttpStatus.CONFLICT),
    /** 그 승인 줄은 지금 다시 시도할 수 없다. 정책이 막았거나, 이미 확인했거나, 그 하위 작업이나 카드가 아직 돈다(작업 트리의 {@code retry} 가 거짓). */
    CONNECTOR_ACTION_NOT_RETRYABLE(HttpStatus.CONFLICT),
    /** 없는 상품 고르기 카드와 남의 카드를 같은 응답으로 숨긴다. */
    PRODUCT_OFFER_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 상품 고르기 카드는 이미 골랐거나 취소했거나 수명이 지났다. 같은 카드로 주문서를 두 번 채우지 않는다. */
    PRODUCT_OFFER_NOT_OPEN(HttpStatus.CONFLICT),
    /** 고른 판매처, 옵션, 수량으로는 그 판매처에서 살 수 없다. 카드는 그대로 열려 있다. */
    PRODUCT_OFFER_INVALID_CHOICE(HttpStatus.BAD_REQUEST),
    /** 고른 판매처의 주문서 승인 카드를 열지 못했다. 카드는 다시 고를 수 있게 열려 있다. */
    PRODUCT_OFFER_PREPARE_FAILED(HttpStatus.CONFLICT),
    /** 평가 전용 사용자가 구매나 금융 승인을 보냈다. 평가 사용자 뒤에는 사람이 없어 결제와 금융 실행은 사람만 승인한다. 카드는 그대로다. */
    EVALUATION_SPEND_FORBIDDEN(HttpStatus.FORBIDDEN),
    /** 「내 브라우저」 를 쓰는 플러그인의 승인 줄인데 그 사용자의 브라우저를 켜지 못했다. 줄은 기다림 그대로라 다시 승인할 수 있다. */
    CONNECTOR_BROWSER_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 「내 브라우저」 를 쓰는 플러그인의 승인 줄인데 사람이 그 브라우저를 쥐고 있다. 줄은 기다림 그대로라 사람이 카드를 마친 뒤 다시 승인할 수 있다. */
    CONNECTOR_BROWSER_HELD(HttpStatus.CONFLICT),
    /** 그 연결에 승인해 실행을 보낸 호출이 아직 끝나지 않았다. 끝난 뒤에 다시 등록하거나 해제한다(ADR-050). */
    CONNECTOR_ACTION_EXECUTING(HttpStatus.CONFLICT),
    /** 붙이려는 연결이 값이 확인돼 쓸 수 있는 상태가 아니거나 저장한 값이 없다(ADR-20261204 / connector-binding). */
    CONNECTOR_NOT_CONNECTED(HttpStatus.CONFLICT),
    /** 연결 확인 도구가 서비스 로그인 화면에서 멈췄다. 연결은 저장하지 않고, 사용자가 로그인한 뒤 다시 확인한다(chat-service-connection 설계). */
    CONNECTOR_LOGIN_REQUIRED(HttpStatus.CONFLICT),
    /** 그 플러그인의 OAuth 앱 값이나 토큰 통로 주소가 없어 단추 연결을 시작할 수 없다(ADR-20261120 / connector-oauth). */
    CONNECTOR_OAUTH_NOT_CONFIGURED(HttpStatus.CONFLICT),
    /** 대시보드가 그 profile 의 설정이나 이미 붙은 다른 커넥터와 충돌해 붙이기를 거절했다. 아무것도 바뀌지 않았다. */
    CONNECTOR_BIND_CONFLICT(HttpStatus.CONFLICT),
    /** 커넥터가 연결 하나를 에이전트 하나에만 붙이라고 선언했고 그 연결이 이미 다른 에이전트에 붙어 있다. 먼저 뗀다. */
    CONNECTOR_SINGLE_BINDING(HttpStatus.CONFLICT),
    /** 그 에이전트의 profile 이 아직 커넥터를 받을 준비가 되지 않았다. 운영자가 표식을 둔 뒤에 붙인다. */
    CONNECTOR_PROFILE_NOT_READY(HttpStatus.CONFLICT),
    /**
     * 관리자가 본 뒤에 그 바인딩이 다시 설치돼 재시작이 한 번 더 필요하다. 반영 완료가 대기를 풀지 않는다.
     *
     * <p>재시작한 뒤에 들어온 설치는 떠 있는 gateway 가 아직 보지 못했기 때문이다.
     */
    CONNECTOR_RESTART_AGAIN(HttpStatus.CONFLICT),
    /** 재시작 대기 줄의 다시 확인인데 그 대기 뒤에 공유 gateway 가 아직 다시 뜨지 않았다. 옛 값으로 {@code READY} 가 되는 것을 막는다. */
    CONNECTOR_RESTART_NOT_DONE(HttpStatus.CONFLICT),
    /** 관리자 반영 완료가 다시 읽은 설치에서 켜짐, configured, 정책 hook, 방식 가운데 하나가 맞지 않음을 봤다. */
    CONNECTOR_INSTALL_MISMATCH(HttpStatus.CONFLICT),
    /** 관리자 반영 완료의 probe 가 실패했거나 도구를 내지 않았거나, 옛 바인딩의 켜진 내장 도구가 선언과 다르다. */
    CONNECTOR_TOOLS_UNVERIFIED(HttpStatus.CONFLICT),
    /** 반영 예정 시각 전이거나 다시 보낸 설치가 아직 반영 중이다. 몇 분 뒤 다시 누른다. */
    CONNECTOR_APPLY_SCHEDULED(HttpStatus.CONFLICT),
    /** 없는 알림과 남의 알림을 같은 응답으로 숨긴다. 번호를 훑어 남의 것이 있는지 알아낼 수 없게 한다(ADR-070). */
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 없는 할 일과 남의 할 일을 같은 응답으로 숨긴다(ADR-073). */
    FOLLOW_UP_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 할 일 화면 추천 탭에서 시작하려는 비서 제안이 요청자의 그날 카드에 없다. 남의 번호와 없는 번호를 같은 응답으로 숨긴다(ADR-20261208 / task-suggestions). */
    TASK_SUGGESTION_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 할 일의 지금 상태에서 허용하지 않는 전이이거나, 바꾼 제목이 같은 사용자의 다른 열린 할 일과 같다(ADR-073). */
    FOLLOW_UP_STATE_CONFLICT(HttpStatus.CONFLICT),
    /** 결제 할 일의 "지금 하기" 를 눌렀지만 그 결제를 맡은 일이 이미 끝났거나 그만둔 일이라 이어 갈 수 없다. 할 일은 그대로 둔다. */
    PAYMENT_WORK_ENDED(HttpStatus.CONFLICT),
    /** 결제를 맡은 일이 다른 확인을 기다려 결제 할 일의 "지금 하기" 를 바로 시작할 수 없다 */
    PAYMENT_WORK_WAITING(HttpStatus.CONFLICT),
    /** 없는 작업, 남의 작업, 지운 작업을 같은 응답으로 숨긴다(ADR-076). */
    TASK_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 화면이나 도구가 작업을 읽은 뒤 다른 곳에서 그 작업의 내용을 고쳤다. */
    TASK_STALE(HttpStatus.CONFLICT),
    /** 보관하지 않은 예약 작업이 사용자당 상한에 닿았다(ADR-079). */
    TASK_LIMIT_REACHED(HttpStatus.CONFLICT),
    /** 지켜보기를 만들거나 간격을 바꾸거나 다시 켜면 되풀이 작업의 하루 합계가 발화 상한을 넘는다(condition-watch 설계 「하루 한도」). */
    TASK_DAILY_LIMIT_REACHED(HttpStatus.CONFLICT),
    /** 지켜보기의 지시문은 대화에서만 바꾼다. */
    TASK_WATCH_INSTRUCTION_LOCKED(HttpStatus.CONFLICT),
    /** 예약 작업의 지시에 화면에 보이지 않는 문자가 있다. 사용자가 보지 못한 글을 확인하게 되므로 저장하지 않는다. */
    TASK_INSTRUCTION_HIDDEN_CHARACTERS(HttpStatus.BAD_REQUEST),
    /** 예약 작업의 시각을 읽지 못했거나, 다음 시각이 없거나, 최소 간격보다 짧거나, 이미 지났다(ADR-079). */
    TASK_SCHEDULE_INVALID(HttpStatus.BAD_REQUEST),
    /** 되풀이하는 예약 작업의 종료일이 이미 지난 날이다. */
    TASK_END_DATE_PAST(HttpStatus.BAD_REQUEST),
    /** 되풀이하는 예약 작업이 종료일까지 한 번도 실행되지 않는다. */
    TASK_END_DATE_NO_RUN(HttpStatus.BAD_REQUEST),
    /** 아침 브리핑 줄의 서비스 지침 칸을 풀지 못해 고칠 수 없다(briefing-personalization 설계 「저장」). */
    BRIEFING_ITEMS_UNREADABLE(HttpStatus.CONFLICT),
    /** 아침 브리핑에 더하려는 웹 서비스의 「무엇을 읽을지」 가 비었다(briefing-personalization 설계 「웹 서비스 항목」). */
    BRIEFING_WEB_READ_REQUIRED(HttpStatus.BAD_REQUEST),
    /** 아침 브리핑에 더하려는 웹 서비스의 주소가 {@code https} 가 아니다. */
    BRIEFING_WEB_NOT_HTTPS(HttpStatus.BAD_REQUEST),
    /** 아침 브리핑에 더하려는 웹 서비스의 주소가 공개 웹 주소가 아니거나 OAuth 승인 요청 주소다. */
    BRIEFING_WEB_NOT_PUBLIC(HttpStatus.BAD_REQUEST),
    /** 아침 브리핑에 더하려는 웹 서비스의 사이트를 플러그인이 맡는다. 내 브라우저가 열지 않는 주소다. */
    BRIEFING_WEB_OWNED_SITE(HttpStatus.BAD_REQUEST),
    /** 아침 브리핑에 더하려는 웹 서비스의 주소가 함께 준 저장한 로그인 사이트와 등록 도메인이 다르다. */
    BRIEFING_WEB_SITE_MISMATCH(HttpStatus.BAD_REQUEST),
    /** 요청자의 아침 브리핑에 그 번호의 웹 서비스가 없다. 남의 번호도 같은 응답이다. */
    BRIEFING_WEB_SERVICE_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 경로가 받지 않는 메서드로 왔다. 받는 메서드는 {@code Allow} 헤더가 적는다. */
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    /** 없는 경로다. 지운 경로를 옛 화면이 부를 때도 여기 온다. */
    ROUTE_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 요청자에게 브라우저가 없다. 관리자 경로에서는 그 번호의 브라우저가 없다. */
    BROWSER_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 사용자 브라우저 기능이 꺼져 있다. 상태 조회 말고 모든 쓰기가 이 코드다. */
    BROWSER_DISABLED(HttpStatus.SERVICE_UNAVAILABLE),
    /** 동시에 켤 수 있는 브라우저 수가 찼다. 다른 브라우저를 멈추지 않는다. */
    BROWSER_CAPACITY(HttpStatus.CONFLICT),
    /** 그 브라우저에서 다른 전이가 진행 중이거나 지금 상태에서 허용하지 않는 전이다. */
    BROWSER_BUSY(HttpStatus.CONFLICT),
    /** 컨테이너를 만들거나 켰지만 CDP 가 답하지 않았다. 남은 컨테이너는 지우고 {@code FAILED} 로 둔다. */
    BROWSER_START_FAILED(HttpStatus.BAD_GATEWAY),
    /** 브라우저를 관리하는 proxy 에 닿지 못했거나 답을 받지 못했다. 배포로 proxy 가 다시 만들어지는 동안이 그렇다. 조금 뒤 다시 시도할 수 있다. */
    BROWSER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 요청자에게 브라우저가 이미 있다. 사용자 하나에 브라우저 하나다. */
    BROWSER_EXISTS(HttpStatus.CONFLICT),
    /** proxy 가 컨테이너를 멈추거나 지우지 못했다. 줄은 {@code FAILED} 로 두고 다시 끌 수 있다. */
    BROWSER_STOP_FAILED(HttpStatus.BAD_GATEWAY),
    /** 요청자의 브라우저에 열린 로그인 화면이 없다. 입력을 보내기 전에 화면을 연다. */
    BROWSER_SCREEN_CLOSED(HttpStatus.CONFLICT),
    /** 사람이 브라우저를 쥐고 있어 비서가 쓰지 못한다(ADR-20261208 / browser-owner). */
    BROWSER_HUMAN_HELD(HttpStatus.LOCKED),
    /**
     * Control Plane 이 그 브라우저의 로그인 칸에 넣는 중이거나, 그 로그인 카드에 다른 요청이 진행 중이다(docs/features/browser/in-chat-login/design.md 의
     * 「PR1 카드 API」).
     */
    BROWSER_LOGIN_BUSY(HttpStatus.CONFLICT),
    /**
     * 사람이 로그인 카드에서 「로그인을 마쳤어요」 를 눌렀지만 카드가 보던 화면이 아직 로그인 전이다(휴대폰 승인을 기다리는 화면 그대로이거나 작업 탭에
     * 로그인 화면이 남았다). 카드와 로그인 탭을 그대로 두고 다시 누르게 한다(docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」).
     */
    BROWSER_LOGIN_NOT_DONE(HttpStatus.CONFLICT),
    /** 시간이 지나 닫힌 로그인 카드를 다시 열 수 없다. 사이트가 로그인을 막았거나 이어 갈 일이 없다. 웹은 카드를 다시 읽는다. */
    BROWSER_LOGIN_NOT_REOPENABLE(HttpStatus.CONFLICT),
    /** 카드가 보던 화면을 새로 판단했지만 로그인됐는지 알 수 없다. 카드는 남고 사람이 그대로 이어서 하기를 고를 수 있다. */
    BROWSER_LOGIN_UNCONFIRMED(HttpStatus.CONFLICT),
    /** 브라우저를 쓰는 승인한 실행이 도는 중이라 사람이 넘겨받지 못한다. 실행이 끝나면 다시 할 수 있다. */
    BROWSER_APPROVAL_RUNNING(HttpStatus.CONFLICT),
    /** 관리자가 그룹 전체의 에이전트 브라우저 조작을 꺼 두어 사용자가 켜지 못한다(docs/features/browser/agent-browser/design.md). */
    BROWSER_AGENT_CONTROL_OFF(HttpStatus.CONFLICT),
    /** 요청자에게 그 사이트의 저장한 로그인 줄이 없다. 남의 줄도 같은 응답이다(docs/features/browser/in-chat-login/design.md 의 「PR2 목록 API」). */
    SAVED_LOGIN_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 요청자에게 그 저장한 계좌가 없다. 남의 계좌도 같은 응답이다(docs/features/memory/account-numbers/design.md 의 「API 와 화면」). */
    SAVED_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 저장한 계좌가 이미 상한만큼 있다. 하나를 지워야 더한다. */
    SAVED_ACCOUNT_LIMIT(HttpStatus.CONFLICT),
    /** 요청자의 다른 계좌가 같은 별명을 쓴다. */
    SAVED_ACCOUNT_NICKNAME_TAKEN(HttpStatus.CONFLICT),
    /** 암호화를 쓸 수 없거나 작업 기록을 남기지 못해 계좌를 열거나 바꾸지 않았다. 평문으로 내려 저장하지 않는다. */
    SAVED_ACCOUNT_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 저장한 계좌를 풀지 못했다. 다른 계좌를 잃지 않도록 덮어쓰지 않고, 모두 지워야 다시 넣는다. */
    SAVED_ACCOUNT_UNREADABLE(HttpStatus.CONFLICT),
    /** 다른 요청과 거듭 부딪쳐 계좌를 바꾸지 않았다. 다시 하면 된다. */
    SAVED_ACCOUNT_CONFLICT(HttpStatus.CONFLICT),
    /** 실행 공간 루트가 설정되지 않았거나 디렉터리가 아니다. 상태 조회 말고 모든 파일 공간 경로가 이 코드다. */
    WORKSPACE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 없는 경로, 링크를 지나는 경로, 본문을 줄 수 없는 종류를 같은 응답으로 숨긴다. 남의 공간은 경로로 닿을 수 없다. */
    WORKSPACE_ENTRY_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** Control Plane 이 읽을 권한이 없거나 하드 링크가 둘 이상인 파일이다. */
    WORKSPACE_ENTRY_UNREADABLE(HttpStatus.FORBIDDEN),
    /** 미리보기 크기 상한을 넘는다. 내려받기는 상한이 없다. */
    WORKSPACE_PREVIEW_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    /** 「내 파일로 가져오기」 의 파일이 파일 하나의 상한(25MiB)을 넘는다. 아무것도 넣지 않았다(스펙 workspace REQ21). */
    WORKSPACE_IMPORT_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    /** 미리보기를 정하지 않은 확장자다. 내려받기는 받는다. */
    WORKSPACE_PREVIEW_UNSUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    /** 지우기 도우미의 socket 이 설정되지 않았다. 상태 조회의 {@code deletable} 이 거짓이다. */
    WORKSPACE_DELETE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 디렉터리 안의 항목이 지우기 상한을 넘는다. 아무것도 지우지 않았다. */
    WORKSPACE_DELETE_TOO_MANY(HttpStatus.CONFLICT),
    /** 도우미가 실패했거나 제한 시간 안에 답하지 않았다. 일부가 지워졌을 수 있다. */
    WORKSPACE_DELETE_FAILED(HttpStatus.BAD_GATEWAY),
    /** 서버에 웹 푸시 VAPID 키가 없어 기기를 등록받지 않는다(ADR-20261120 / web-push). */
    PUSH_NOT_CONFIGURED(HttpStatus.CONFLICT),
    /** 등록 요청의 구독이 서버의 지금 VAPID 공개 키와 다른 키로 만들어졌다. 화면이 해지하고 다시 구독해야 한다(서버 비밀값 스펙 REQ7). */
    PUSH_KEY_CHANGED(HttpStatus.CONFLICT),
    /** 관리자 화면이 읽은 VAPID 키가 그새 바뀌었다. 화면을 새로 읽어 확인 창을 거쳐야 한다(서버 비밀값 스펙 REQ6). */
    VAPID_STATE_CHANGED(HttpStatus.CONFLICT),
    /** KEK 가 설정되지 않아 서버 비밀값을 저장할 수 없다. 원문으로 두는 길은 없다(ADR-20261120 / server-secret). */
    SECRET_STORE_UNAVAILABLE(HttpStatus.CONFLICT),
    /** 그룹에 평가 전용 사용자가 없어 배포 뒤 확인을 시작하지 못한다. 관리자가 품질 화면에서 먼저 준비한다. */
    EVALUATION_USER_MISSING(HttpStatus.CONFLICT),
    /** 평가 전용 사용자의 준비가 끝나지 않아(기본 에이전트 없음) 평가를 시작하지 못한다. 관리자가 품질 화면에서 다시 준비한다. */
    EVALUATION_USER_NOT_READY(HttpStatus.CONFLICT),
    /** 그 배포 뒤 확인이 없거나 다른 그룹의 것이다. */
    QUALITY_CHECK_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그 평가가 없거나 다른 그룹의 것이다. */
    QUALITY_EVAL_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 평가를 시작하며 고른 묶음 가운데 묶음 파일에 없는 것이 있다. */
    QUALITY_EVAL_BUNDLE_UNKNOWN(HttpStatus.BAD_REQUEST),
    /** 시작하며 고른 시나리오가 정의 파일에 없다. */
    QUALITY_SCENARIO_UNKNOWN(HttpStatus.BAD_REQUEST),
    /** 그 시나리오 실행이 없거나 다른 그룹의 것이다. */
    QUALITY_SCENARIO_RUN_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 다른 그룹의 평가나 시나리오, 또는 비우기를 마치지 못한 지난 실행이 설치 전체의 실행 슬롯을 쥐었다. 끝난 뒤 다시 시작한다. */
    QUALITY_RUN_BUSY(HttpStatus.CONFLICT),
    /** 평가 DB 에 닿지 못했거나 아직 기동 처리를 마치지 않았다. 비서의 다른 기능은 그대로 돈다. */
    QUALITY_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    /** 올린 로컬 평가 결과의 번호로 다른 내용을 이미 받았다. */
    QUALITY_EVAL_IMPORT_CONFLICT(HttpStatus.CONFLICT),
    /** 올린 로컬 평가 결과의 본문이나 문항 수가 한도를 넘었다. */
    QUALITY_EVAL_IMPORT_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    /** 저장하려는 평가 묶음이나 문항의 글이 검사에 걸렸다. 응답의 {@code reference} 가 칸의 자리, {@code reason} 이 까닭이다. */
    EVAL_DEFINITION_INVALID(HttpStatus.BAD_REQUEST),
    /** 화면이 읽은 평가 정의의 버전이나 기다리는 글이 지금 것이 아니거나, 더하려는 이름이 이미 있다. */
    EVAL_DEFINITION_CHANGED(HttpStatus.CONFLICT),
    /** 공통 지침 절의 본문이 비었거나 공백뿐이다(스펙 shared-instructions REQ3). */
    SHARED_INSTRUCTION_BLANK(HttpStatus.BAD_REQUEST),
    /** 화면이 읽은 공통 지침 절의 revision 이 지금 것이 아니거나, 첫 저장이 다른 저장과 겹쳤다(스펙 shared-instructions REQ7). */
    SHARED_INSTRUCTION_CONFLICT(HttpStatus.CONFLICT),
    /** 공통 지침 절 목록에 없는 열쇠다. */
    SHARED_INSTRUCTION_UNKNOWN(HttpStatus.NOT_FOUND),
    /** 되돌리려는 버전이 그 절의 이력에 없다. */
    SHARED_INSTRUCTION_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND),
    /** 그룹의 공통 지침 줄이 모르는 버전이거나 깨졌다. 되돌린 배포의 옛 코드가 이력을 덮지 않게 읽기와 쓰기를 막는다. */
    SHARED_INSTRUCTION_UNREADABLE(HttpStatus.INTERNAL_SERVER_ERROR),
    /** 지시문의 보호 문장이 바뀌거나 빠졌는데 관리자가 확인하지 않았다(스펙 shared-instructions REQ14). */
    INSTRUCTION_CONFIRM_REQUIRED(HttpStatus.CONFLICT),
    /** 처음 나누기가 끝나지 않아 이 사용자의 프로필이 아직 켜지지 않았다(사용자 프로필 설계 「켜지는 때」). */
    PROFILE_NOT_READY(HttpStatus.CONFLICT),
    /** 확인하려는 프로필 칸이 비었다. */
    PROFILE_FIELD_EMPTY(HttpStatus.CONFLICT),
    /** 화면이 본 프로필 칸 값이 잠근 뒤 읽은 지금 값과 다르다. 그사이 대화나 다른 탭이 바꾼 값을 옛 화면 값으로 덮지 않는다. */
    PROFILE_FIELD_CHANGED(HttpStatus.CONFLICT),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);


    private final HttpStatus status;


    ErrorCode(HttpStatus status) {
        this.status = status;
    }


    public HttpStatus status() {
        return status;
    }


    /** 선택 칸이 없는 오류 응답을 만든다. */
    public ErrorResponse response(String message) {
        return new ErrorResponse(name(), message, null, null, null, null, null);
    }
}
