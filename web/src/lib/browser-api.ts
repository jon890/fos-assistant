import type { ContractData } from "@/lib/control-plane-contract";

/**
 * 내 브라우저 응답은 계약에서 만든 타입을 쓴다.
 * 호출 함수는 공유 패키지에 있고, 그 패키지는 앱 별칭을 가져오지 못한다.
 */

export type BrowserView = ContractData<"/api/v1/browser", "get">;

export type BrowserStatus = NonNullable<BrowserView["status"]>;

/** 에이전트 조작 스위치다. `adminAllowed` 가 거짓이면 사용자가 켜 두었어도 쓰지 않는다. */
export type AgentControl = NonNullable<BrowserView["agentControl"]>;

/** 지금 브라우저를 누가 조작하는지다. 띠가 그린다(browser-lock 설계 「PR2 화면과 API」). */
export type BrowserOwner = NonNullable<BrowserView["owner"]>;

export {
  agentControlSwitch,
  browserAction,
  browserCanStart,
  browserFailureNote,
  browserStatusView,
  failedToStop,
  fetchBrowser,
  finishHandoff,
  giveBackBrowser,
  openBrowserScreen,
  sendScreenInput,
  setAgentControl,
  takeOverBrowser,
  type BrowserAction,
} from "@fos/shared/lib/browser-api.ts";
