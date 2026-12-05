/**
 * 화면 분류. 사이트의 주소 규칙이 아니라 어느 사이트에나 있는 구조 신호만 본다(docs/code-architecture.md 「모델 판단을 구조로 정하는 범위」).
 * 보이는 비밀번호 칸이 있으면 로그인, 보이는 캡차 요소가 있으면 보안 확인이다. 그 밖에 기대한 칸이 없는 화면은 읽기 함수가
 * `NAVER_SHOPPING_PAGE_CHANGED` 로 끝내 예상 밖 화면으로 넘기고, 어떤 화면인지는 비서가 남긴 탭을 읽어 판단한다.
 * 캡차 그림을 읽거나 답을 넣는 코드, 비밀번호 칸에 무엇을 넣는 코드는 두지 않는다.
 * 분류와 결과는 docs/features/connectors/naver-shopping/README.md 의 「화면 읽기」 가 갖는다.
 */
import type { ErrorCode } from "./errors.ts";

export type PageKind = "ok" | "login" | "captcha";

/** 보안 확인(캡차) 요소를 찾는 선택자다. 탭에서 부르는 고정 식이 쓴다. */
export const CAPTCHA_SELECTOR =
  '[id*="captcha" i], [class*="captcha" i], iframe[src*="captcha" i]';
/** 로그인 양식의 비밀번호 칸을 찾는 선택자다. 탭에서 부르는 고정 식이 보이는 것만 센다. */
export const PASSWORD_SELECTOR = 'input[type="password"]';

/** 탭에서 읽은 `{href, login_form, captcha}` 로 분류한다. 비밀번호 칸과 캡차가 함께 보이면 로그인이다. */
export function classifyPage(probe: {
  href?: unknown;
  login_form?: unknown;
  captcha?: unknown;
}): PageKind {
  if (probe.login_form === true) return "login";
  if (probe.captcha === true) return "captcha";
  return "ok";
}

/**
 * 네이버 화면인가. 이동 뒤 최종 주소가 다른 사이트면 읽지 않는다.
 * 사이트별 동작이 아니라 안전 경계다. 플러그인은 자기 사이트의 화면만 읽고 넘기며, 다른 사이트로 넘어간 탭을 이 사이트의 결과로 읽지 않는다.
 */
export function naverHost(href: unknown) {
  try {
    const host =
      typeof href === "string" ? new URL(href).hostname.toLowerCase() : "";
    return host === "naver.com" || host.endsWith(".naver.com");
  } catch {
    return false;
  }
}

/** 사람이 해야 하는 분류의 오류 코드. 정상이면 `null` 이다. */
export function humanStepError(kind: PageKind): ErrorCode | null {
  if (kind === "login") return "NAVER_SHOPPING_LOGIN_REQUIRED";
  if (kind === "captcha") return "NAVER_SHOPPING_CAPTCHA";
  return null;
}
