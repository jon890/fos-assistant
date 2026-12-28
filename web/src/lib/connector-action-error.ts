/** 브라우저와 서버 라우트가 같이 쓰는 오류 문구다. Control Plane 의 오류 원문은 쓰지 않는다. */
export const CONNECTOR_ACTION_ERROR_MESSAGES: Record<string, string> = {
  // 맡은 에이전트의 질문 카드 답이다(delegated-ask design 「답하기」).
  ASK_ALREADY_ANSWERED: "이미 답한 질문이에요.",
  ASK_CLOSED: "끝난 일이라 답할 수 없어요.",
  // 계획 카드의 시작 단추(「조건 보내기」, 「진행하기」)다(plan-preview design 「시작하기」). 화면은 카드를 다시 읽는다.
  PLAN_CHANGED: "계획이 바뀌었어요. 바뀐 계획을 보고 다시 눌러 주세요.",
  PLAN_CLOSED: "시작할 수 없는 계획이에요.",
  // 계획 카드의 시작은 새로 시키는 일이라 하루 한도를 다 썼으면 거절한다(usage-daily-quota spec DECISION12). 카드는 남는다.
  SHARED_QUOTA_EXHAUSTED:
    "오늘 공용 사용량을 다 썼어요. 내일 0시부터 다시 시작할 수 있어요.",
  CONNECTOR_ACTION_NOT_PENDING: "이미 처리된 요청이에요.",
  CONNECTOR_ACTION_NOT_FOUND: "요청을 찾지 못했어요.",
  // 실행하지 못한 승인의 「다시 시도」 를 서버가 받지 않았다(정책이 막음, 이미 닫음, 그 일이 아직 돎). 카드에는 「닫기」 가 남는다.
  CONNECTOR_ACTION_NOT_RETRYABLE:
    "이 승인은 지금 다시 시도할 수 없어요. 닫기를 눌러 주세요.",
  CONNECTOR_BROWSER_UNAVAILABLE:
    "브라우저를 켤 수 없어요. 잠시 뒤 다시 승인해 주세요.",
  CONNECTOR_BROWSER_HELD: "직접 쓰고 계신 화면을 마친 뒤 승인해 주세요.",
  CONVERSATION_BUSY: "답변이 끝나면 다시 눌러 주세요.",
  // 글을 쓸 수 없는 대화의 넘기기 카드를 마쳤지만 이어 갈 답을 열지 못했다. 카드는 그대로 남는다(single-chat-ui design DECISION9).
  USER_BUSY: "진행 중인 작업이 끝난 뒤 다시 눌러 주세요.",
  AGENT_DISABLED:
    "이 일을 맡은 비서가 꺼져 있어요. 비서를 켠 뒤 다시 눌러 주세요.",
  BROWSER_LOGIN_BUSY:
    "로그인 완료를 기다리고 있어요. 잠시 뒤 다시 눌러 주세요.",
  // 「로그인을 마쳤어요」 를 눌렀지만 카드가 보던 화면이 아직 로그인 전이다. 카드는 그대로 남는다(in-chat-login design 「마침 단추의 화면 확인」).
  BROWSER_LOGIN_NOT_DONE:
    "아직 로그인이 안 됐어요. 카드의 안내대로 남은 단계를 마친 뒤 다시 눌러 주세요.",
  // 화면을 새로 판단했지만 로그인됐는지 알 수 없다. 카드에 「이대로 이어서 할게요」 가 생긴다.
  BROWSER_LOGIN_UNCONFIRMED:
    "로그인됐는지 확인하지 못했어요. 화면을 열어 확인하거나, 로그인을 마쳤다면 그대로 이어서 할 수 있어요.",
  PRODUCT_OFFER_NOT_FOUND: "카드를 찾지 못했어요.",
  PRODUCT_OFFER_NOT_OPEN: "이미 고르거나 끝난 카드예요.",
  PRODUCT_OFFER_INVALID_CHOICE:
    "그 판매처에서는 고른 옵션이나 수량으로 살 수 없어요. 다른 값을 골라 주세요.",
  PRODUCT_OFFER_PREPARE_FAILED:
    "주문 내용을 정리하지 못했어요. 잠시 뒤 다시 골라 주세요.",
  // 배포 중이라 새 실행을 잠깐 받지 않는다. 승인 카드는 그대로 남는다(무중단 배포 스펙 REQ1).
  SERVICE_UPDATING: "업데이트 중이에요. 잠시 뒤 다시 해 주세요.",
};

const FALLBACK_MESSAGE =
  "요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

export function connectorActionErrorMessage(code: string): string {
  return Object.hasOwn(CONNECTOR_ACTION_ERROR_MESSAGES, code)
    ? CONNECTOR_ACTION_ERROR_MESSAGES[code]
    : FALLBACK_MESSAGE;
}
