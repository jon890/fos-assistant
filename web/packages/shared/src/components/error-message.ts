/** 하루 한도를 다 써 거절된 글이다. 대화 화면은 이 글 옆에 자기 구독을 연결하는 길을 함께 보인다(usage-daily-quota 스펙 REQ4). */
export const SHARED_QUOTA_EXHAUSTED_MESSAGE =
  "오늘 공용 사용량을 다 썼어요. 내일 0시부터 다시 쓸 수 있어요. 질문 카드가 있으면 카드의 단추로 답해 이어 갈 수 있어요.";

/** Control Plane 의 오류 코드를 사용자가 행동할 수 있는 문구로 바꾼다. */
const MESSAGES: Record<string, string> = {
  AGENT_NOT_FOUND: "에이전트가 없거나 이 계정에서 사용할 수 없어요.",
  AGENT_DISABLED: "이 에이전트는 지금 사용할 수 없어요.",
  HERMES_BINDING_MISSING:
    "사용할 수 있는 AI 계정이 없어요. 관리자에게 문의해 주세요.",
  HERMES_BINDING_DISABLED: "연결된 AI 계정이 사용 중지 상태예요.",
  HERMES_PROFILE_KEY_MISSING:
    "이 에이전트를 사용할 수 없어요. 관리자에게 문의해 주세요.",
  HERMES_PROFILE_EXISTS:
    "이미 사용 중인 이름이에요. 다른 이름을 입력해 주세요.",
  HERMES_PROVISION_FAILED: "사용자를 추가하지 못했어요. 다시 시도해 주세요.",
  PERSON_EMAIL_TAKEN: "이 이메일은 이미 등록되어 있어요.",
  PERSON_PROFILE_TAKEN: "이미 사용 중인 이름이에요. 다른 이름을 입력해 주세요.",
  PERSON_NOT_FOUND:
    "등록되지 않은 사용자예요. 화면을 새로고침해 확인해 주세요.",
  HERMES_RUN_TIMEOUT:
    "응답이 제한 시간 안에 끝나지 않았어요. 잠시 뒤 다시 보내 주세요.",
  HERMES_UNAVAILABLE: "연결할 수 없어요. 잠시 뒤 다시 시도해 주세요.",
  // Hermes 가 다시 뜨며 잃은 실행이다. v0.21.6 에서 같은 상황이 연결 실패로 보였으므로 같은 문구를 쓴다.
  REMOTE_RUN_LOST: "연결할 수 없어요. 잠시 뒤 다시 시도해 주세요.",
  HERMES_BUSY: "지금 요청이 많아요. 잠시 뒤 다시 보내 주세요.",
  HERMES_RUN_FAILED: "실행을 마치지 못했어요. 잠시 뒤 다시 보내 주세요.",
  PROVIDER_BLOCKED:
    "이 모델은 지금 쓸 수 없어요. 다른 모델을 골라 다시 보내 주세요.",
  MODEL_QUOTA_EXHAUSTED:
    "이 모델의 사용 한도가 찼어요. 다른 모델을 고르거나 한도가 풀린 뒤 다시 보내 주세요.",
  SHARED_QUOTA_EXHAUSTED: SHARED_QUOTA_EXHAUSTED_MESSAGE,
  // 다시 물어도 답이 비었다. 질문 아래 「다시 시도」 가 같은 질문을 새로 돌린다(answer-quality 스펙 REQ21).
  EMPTY_ANSWER: "답을 만들지 못했어요. 질문 아래 「다시 시도」 를 눌러 주세요.",
  MODEL_HIDDEN:
    "이 모델은 지금 쓸 수 없어요. 입력창의 더하기 메뉴에서 다른 모델을 골라 주세요.",
  // 공용 단계표가 비어 고를 다른 모델이 없다. 관리자가 채워야 풀린다.
  MODEL_NOT_CONFIGURED:
    "쓸 수 있는 모델이 아직 없어요. 관리자가 모델 설정에서 단계를 채우면 쓸 수 있어요.",
  // 범주 이름은 provider 선언이 갖는다. 오류 코드만으로는 어느 범주인지 몰라 이름 없이 쓴다.
  MODEL_CATEGORY_UNAVAILABLE:
    "구독 토큰을 넣거나 입력창에서 다른 범주를 골라 주세요.",
  SUBSCRIPTION_NOT_OFFERED:
    "이 구독은 지금 넣을 수 없어요. 화면을 새로고침해 확인해 주세요.",
  SUBSCRIPTION_TOKEN_FORMAT:
    "토큰 형식이 맞지 않아요. 만든 토큰 전체를 그대로 붙여 넣어 주세요.",
  SUBSCRIPTION_TOKEN_UNSTORABLE:
    "지금은 토큰을 저장할 수 없어요. 잠시 뒤 다시 시도하거나 관리자에게 문의해 주세요.",
  MODEL_PROVIDER_UNREADABLE:
    "실행을 마치지 못했어요. 잠시 뒤 다시 보내 주세요.",
  EXECUTION_NOT_RUNNING: "이미 끝난 답이에요.",
  STREAM_INTERRUPTED:
    "응답 연결이 끊겼어요. 실행은 계속될 수 있으니 잠시 뒤 대화 이력을 다시 확인해 주세요.",
  CONVERSATION_NOT_FOUND:
    "대화를 찾지 못했어요. 대화 목록으로 돌아가 다시 골라 주세요.",
  MESSAGE_NOT_LATEST: "그사이 대화가 바뀌었어요. 최신 대화를 다시 불러왔어요.",
  CONVERSATION_BUSY: "아직 답을 만들고 있어요. 답이 끝난 뒤 다시 눌러 주세요.",
  // 답장으로 집은 메시지나 그림을 쓸 수 없다(스펙 chat-reference REQ9, REQ14).
  MESSAGE_NOT_FOUND: "원래 메시지를 찾을 수 없어요. 다시 집어 주세요.",
  REPLY_SOURCE_UNAVAILABLE: "원래 메시지를 찾을 수 없어요. 다시 집어 주세요.",
  // 배포 중이라 새 실행을 잠깐 받지 않는다. 글과 사진은 입력창에 남는다(무중단 배포 스펙 REQ1).
  SERVICE_UPDATING: "업데이트 중이에요. 잠시 뒤 다시 보내 주세요.",
  USER_BUSY:
    "진행 중인 작업이 많아요. 진행 중인 작업이 끝난 뒤 다시 보내 주세요.",
  PENDING_QUEUE_FULL:
    "대기 중인 메시지가 가득 찼어요. 답이 끝난 뒤 보내 주세요.",
  PENDING_MESSAGE_NOT_FOUND: "이미 보낸 메시지예요.",
  DELIVERY_NOT_FOUND: "다시 전할 결과를 찾지 못했어요.",
  DELIVERY_NOT_RETRYABLE: "지금은 이 결과를 다시 전할 수 없어요.",
  ASK_ALREADY_ANSWERED: "이미 답했어요.",
  ASK_CLOSED: "끝났거나 그만둔 일이라 답할 수 없어요.",
  UNAUTHENTICATED: "로그인이 필요해요.",
  ACCESS_REVOKED: "사용이 중지된 계정이에요. 관리자에게 문의해 주세요.",
  PERSONA_STALE:
    "그사이 다른 사용자가 이 성격을 고쳤어요. 최신 본문을 다시 불러왔어요.",
  AGENT_TOOLS_NOT_APPLIED:
    "도구 설정을 적용하지 못했어요. 현재 목록을 다시 읽었어요.",
  AGENT_BUSY: "다른 설정 변경이 끝날 때까지 기다린 뒤 다시 시도해 주세요.",
  PRIMARY_AGENT_PROTECTED: "기본 비서는 지울 수 없어요.",
  PRIMARY_AGENT_NO_CONNECTIONS:
    "연결한 서비스는 비서가 직접 써요. 그만 쓰려면 연결을 끊어 주세요.",
  AGENT_SANDBOX_UNAVAILABLE:
    "격리된 실행 공간이 준비되지 않아 이 도구를 켤 수 없어요.",
  AGENT_SKILL_REQUESTS_SECRETS:
    "이 에이전트의 스킬 가운데 환경 값이나 파일을 요청하는 것이 있어 이 도구를 켤 수 없어요. 그 스킬을 먼저 고치거나 지워 주세요.",
  SKILL_NAME_TAKEN: "같은 이름의 기본 스킬이 있어요.",
  SKILL_SCRIPTS_NEED_SANDBOX:
    "이 에이전트는 실행 공간이 없어 스크립트가 든 스킬을 올릴 수 없어요. 도구에서 셸을 켜 주세요.",
  SKILL_CHANGED: "그사이 스킬이 바뀌었어요. 스킬을 다시 열어 확인해 주세요.",
  SKILL_NOT_FOUND:
    "스킬을 찾지 못했어요. 이미 지워졌는지 목록에서 확인해 주세요.",
  SKILL_COMMAND_UNKNOWN:
    "이 스킬을 이 에이전트에서 쓸 수 없어요. 스킬이 꺼졌거나 지워졌는지 확인해 주세요.",
  ATTACHMENT_GONE: "보관 기간이 지나 볼 수 없어요.",
  MEMORY_DOCUMENT_EXISTS:
    "같은 이름의 문서가 이미 있어요. 다른 이름을 입력해 주세요.",
  MEMORY_REVISION_CONFLICT:
    "그사이 문서가 바뀌었어요. 문서를 다시 열어 주세요.",
  TASK_KNOWLEDGE_PROPOSAL_INVALID: "사이트 요령의 형식을 확인해 주세요.",
  TASK_KNOWLEDGE_PROPOSAL_PRIVATE:
    "개인정보가 들어 있어 공용 제안을 저장하지 않았어요.",
  MEMORY_ENCRYPTION_UNAVAILABLE:
    "지금은 기억을 저장하거나 열 수 없어요. 관리자에게 문의해 주세요.",
  NOTIFICATION_NOT_FOUND: "이미 지워졌거나 없는 알림이에요.",
  PROACTIVE_CHECK_UNAVAILABLE:
    "지금은 이 에이전트로 살펴볼 수 없어요. 에이전트 화면에서 까닭을 확인해 주세요.",
  TASK_NOT_FOUND: "이미 지워졌거나 없는 작업이에요.",
  TASK_STALE:
    "그사이 작업이 바뀌었어요. 쓰던 내용을 복사하고 화면을 새로 고쳐 주세요.",
  TASK_LIMIT_REACHED:
    "예약 작업은 10개까지 만들 수 있어요. 쓰지 않는 작업을 지워 주세요.",
  TASK_DAILY_LIMIT_REACHED:
    "하루에 확인할 수 있는 횟수를 넘어요. 지켜보는 일을 멈추거나 간격을 넓혀 주세요.",
  TASK_WATCH_INSTRUCTION_LOCKED: "지켜보는 일의 조건은 대화에서 바꿔 주세요.",
  TASK_INSTRUCTION_HIDDEN_CHARACTERS:
    "지시에 눈에 보이지 않는 글자가 섞여 있어 저장하지 못했어요. 붙여 넣은 글을 지우고 직접 적어 주세요.",
  TASK_SCHEDULE_INVALID:
    "실행 시각을 다시 확인해 주세요. 반복 간격은 15분보다 짧을 수 없어요.",
  TASK_END_DATE_PAST:
    "종료일이 이미 지난 날이에요. 오늘이나 그 뒤의 날을 골라 주세요.",
  TASK_END_DATE_NO_RUN:
    "종료일까지 한 번도 실행되지 않아요. 종료일이나 실행 시각을 바꿔 주세요.",
  FOLLOW_UP_NOT_FOUND: "이미 지워졌거나 없는 할 일이에요.",
  FOLLOW_UP_STATE_CONFLICT:
    "이미 처리했거나 같은 할 일이 있어요. 화면을 다시 열어 주세요.",
  PAYMENT_WORK_ENDED:
    "맡긴 일이 끝나 이어 갈 수 없어요. 주문 내역을 직접 확인할 수 있어요. 할 일을 닫으려면 하지 않기를 눌러 주세요.",
  PAYMENT_WORK_WAITING:
    "맡긴 일이 아직 기다리는 것이 있어요. 대화에 남은 카드나 질문이 있으면 먼저 마치고, 없으면 잠시 뒤 다시 확인해 주세요.",
  BROWSER_NOT_FOUND: "브라우저가 없어요. 화면을 다시 열어 주세요.",
  BROWSER_AGENT_CONTROL_OFF: "관리자가 에이전트의 브라우저 조작을 꺼 두었어요.",
  SAVED_LOGIN_NOT_FOUND:
    "저장한 로그인을 찾지 못했어요. 화면을 다시 열어 주세요.",
  BROWSER_DISABLED: "아직 준비 중이에요.",
  BROWSER_CAPACITY:
    "지금은 켤 수 있는 브라우저가 다 찼어요. 잠시 뒤 다시 켜 주세요.",
  BROWSER_BUSY: "브라우저 상태가 바뀌는 중이에요. 잠시 뒤 다시 해 주세요.",
  BROWSER_START_FAILED: "브라우저를 켜지 못했어요. 잠시 뒤 다시 켜 주세요.",
  BROWSER_UNAVAILABLE:
    "지금은 브라우저를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.",
  BROWSER_STOP_FAILED: "브라우저를 끄지 못했어요. 잠시 뒤 다시 꺼 주세요.",
  BROWSER_EXISTS: "이미 브라우저가 있어요. 화면을 다시 열어 주세요.",
  BROWSER_SCREEN_CLOSED: "화면이 닫혔어요. 다시 열어 주세요.",
  BROWSER_APPROVAL_RUNNING:
    "승인한 작업을 마무리하는 중이에요. 끝나면 직접 할 수 있어요.",
};

export function describeError(code: string, fallback: string): string {
  return MESSAGES[code] ?? fallback;
}

/**
 * 실패한 응답의 본문을 읽어 사용자에게 보일 문구로 바꾼다.
 *
 * <p>`overrides` 는 그 화면에서만 뜻이 정해지는 코드의 문구다. 여기 없는 코드는 공용 문구를 쓰고, 공용 문구도 없으면
 * 본문의 message 를 그대로 보인다. 본문이 JSON 이 아니거나 code 가 없으면 서버 내부 오류로 본다.
 */
export async function describeFailure(
  response: Response,
  overrides: Record<string, string> = {},
): Promise<string> {
  try {
    const payload = (await response.json()) as {
      code?: string;
      message?: string;
    };
    if (typeof payload.code !== "string")
      throw new Error("code 가 없는 오류 응답");
    return (
      overrides[payload.code] ??
      describeError(
        payload.code,
        payload.message ?? "요청을 처리하지 못했어요.",
      )
    );
  } catch {
    return describeError("INTERNAL_ERROR", "요청을 처리하지 못했어요.");
  }
}

/** 관리 화면에는 연결과 profile 문제의 원인을 구분해 보여준다. */
const ADMIN_MESSAGES: Record<string, string> = {
  HERMES_BINDING_MISSING:
    "이 계정에 연결된 Hermes profile이 없어요. 연결 설정을 확인해 주세요.",
  HERMES_PROFILE_KEY_MISSING:
    "연결된 profile의 API key가 서버에 준비되지 않았어요.",
  HERMES_PROFILE_EXISTS:
    "같은 이름의 Hermes profile이 이미 있어요. 다른 profile 이름을 입력해 주세요.",
  HERMES_PROVISION_FAILED:
    "Hermes profile을 만들지 못했어요. 생성 중 만든 항목은 정리됐으니 다시 시도해 주세요.",
  PERSON_PROFILE_TAKEN:
    "이 profile 이름을 이미 쓰고 있어요. 다른 이름을 입력해 주세요.",
  HERMES_UNAVAILABLE:
    "Hermes 런타임에 연결하지 못했어요. 연결 상태를 확인해 주세요.",
  SECRET_STORE_UNAVAILABLE: "KEK 가 없어 저장할 수 없습니다",
  EVALUATION_USER_MISSING:
    "평가 사용자가 없어 확인을 시작하지 못했어요. 먼저 평가 사용자를 준비해 주세요.",
  QUALITY_CHECK_NOT_FOUND:
    "그 확인 기록을 찾지 못했어요. 화면을 새로 읽어 주세요.",
  EVALUATION_USER_NOT_READY:
    "평가 사용자 준비가 덜 끝났어요. 위의 준비 칸에서 빠진 것을 채워 주세요.",
  QUALITY_EVAL_BUNDLE_UNKNOWN:
    "없는 평가 묶음을 골랐어요. 화면을 새로 읽어 다시 골라 주세요.",
  QUALITY_RUN_BUSY:
    "다른 평가가 돌고 있거나 지난 평가를 정리하는 중이에요. 끝난 뒤 다시 시작해 주세요.",
  QUALITY_EVAL_IMPORT_CONFLICT:
    "같은 번호로 내용이 다른 평가 결과가 이미 있어 올리지 못했어요.",
  QUALITY_EVAL_IMPORT_TOO_LARGE:
    "평가 결과가 너무 커서 올리지 못했어요. 문항을 나눠 다시 돌려 주세요.",
  QUALITY_STORE_UNAVAILABLE:
    "평가 기록을 두는 곳에 연결하지 못했어요. 비서는 그대로 쓸 수 있어요. 잠시 뒤 다시 열어 주세요.",
  SHARED_INSTRUCTION_UNREADABLE:
    "저장된 공통 지침 가운데 읽지 못한 절이 있어 화면을 열 수 없어요. 비서가 그 절을 저장한 글과 다른 글로 쓰고 있을 수 있어요. 개발자에게 알려 주세요.",
  SHARED_INSTRUCTION_CONFLICT:
    "다른 관리자가 먼저 이 절을 고쳤어요. 쓰던 글은 그대로 두었으니 지금 글과 비교한 뒤 다시 저장해 주세요.",
  INSTRUCTION_CONFIRM_REQUIRED:
    "안전을 지키는 문장이 바뀌거나 빠져 저장하지 않았어요. 이 화면에서는 아직 확인할 수 없으니 그 문장을 되돌린 뒤 저장해 주세요.",
  SHARED_INSTRUCTION_BLANK: "빈 글은 저장할 수 없어요. 본문을 써 주세요.",
  SHARED_INSTRUCTION_UNKNOWN:
    "없는 공통 지침 절이에요. 목록에서 다시 골라 주세요.",
  SHARED_INSTRUCTION_VERSION_NOT_FOUND:
    "그 버전이 이력에 없어요. 화면을 새로 읽어 다시 골라 주세요.",
  VAPID_STATE_CHANGED:
    "그사이 VAPID 키가 바뀌었어요. 화면을 새로 읽었으니 다시 확인해 주세요.",
};

export function describeAdminError(code: string, fallback: string): string {
  return ADMIN_MESSAGES[code] ?? describeError(code, fallback);
}
