import type { CDPSession } from "playwright-core";
import type { ElementCommand } from "../act/acts.ts";
import type { NavigationRequest } from "../act/document-guard.ts";
import { pageExpression } from "../page/page-read.ts";
import { allowSite, type SiteRules } from "../server/sites.ts";

// 페이지 스크립트와 분리된 공간에서 실제 단추의 클릭과 제출을 대조한다.
// 취소한 제출이나 다른 양식에는 권한을 주지 않는다. 양식 값은 읽지 않는다.
function observeSubmission(found, notify) {
  const button = found.ok && found.el;
  const form = button?.form;
  if (!form || button.type !== "submit") return;
  // 양식은 칸 이름을 자기 속성으로 내놓는다. 이름이 action 이나 method 인 칸에 가려지지 않게 원형에서 읽는다
  const own = (name) => Reflect.get(HTMLFormElement.prototype, name, form);
  const listen = own("addEventListener").bind(form);
  const destination = () => {
    const method = button.hasAttribute("formmethod")
      ? button.formMethod
      : own("method");
    const target = button.hasAttribute("formtarget")
      ? button.formTarget
      : own("target");
    if (method !== "post" || (target && target.toLowerCase() !== "_self"))
      return null;
    const url = new URL(
      button.hasAttribute("formaction") ? button.formAction : own("action"),
    );
    url.hash = "";
    return url.href;
  };
  const expected = destination();
  if (!expected) return;
  const controller = new AbortController();
  const options = { once: true, capture: true, signal: controller.signal };
  let click, submit;
  button.addEventListener(
    "click",
    (event) => {
      if (event.isTrusted) click = event;
    },
    options,
  );
  listen(
    "submit",
    (event) => {
      if (
        click &&
        event.isTrusted &&
        event.target === form &&
        event.submitter === button
      )
        submit = event;
    },
    options,
  );
  // new FormData(form)으로 값을 읽어도 formdata가 발생한다. submit 처리기가 끝나고
  // 취소되지 않은 양식의 데이터를 브라우저가 만들 때만 감시를 끝낸다.
  listen(
    "formdata",
    (event) => {
      if (
        submit &&
        submit.eventPhase === Event.NONE &&
        event.isTrusted &&
        event.target === form &&
        !click.defaultPrevented &&
        !submit.defaultPrevented &&
        button.form === form &&
        destination() === expected
      ) {
        controller.abort();
        notify(expected);
      }
    },
    { capture: true, signal: controller.signal },
  );
  return () => controller.abort();
}

/** 확정 클릭 하나에 묶인 최상위 양식 POST 한 번과 그 응답에서 이어지는 GET 리다이렉트만 받는다. */
export function paymentNavigation(session: CDPSession, rules: SiteRules) {
  let destination: string | undefined;
  let previous: string | undefined;
  return {
    async click<T>(command: ElementCommand, work: () => Promise<T>) {
      const { frameTree } = await session.send("Page.getFrameTree");
      const { executionContextId } = await session.send(
        "Page.createIsolatedWorld",
        {
          frameId: frameTree.frame.id,
          worldName: "fos-read",
        },
      );
      // 요청을 멈춘 동안에는 렌더러를 다시 부를 수 없다. 격리된 문서가 제출 직전에 목적지 하나만 보낸다.
      const name = "fosConfirm" + crypto.randomUUID().replaceAll("-", "");
      const submitted = (event: {
        name: string;
        executionContextId: number;
        payload: string;
      }) => {
        if (
          event.name === name &&
          event.executionContextId === executionContextId
        ) {
          destination = event.payload;
          session.off("Runtime.bindingCalled", submitted);
        }
      };
      await session.send("Runtime.addBinding", { name, executionContextId });
      session.on("Runtime.bindingCalled", submitted);
      try {
        const locate = pageExpression({
          ...command,
          op: "locate",
          intent: "click",
        });
        const { exceptionDetails } = await session.send("Runtime.evaluate", {
          contextId: executionContextId,
          expression: `globalThis.${name} = (${observeSubmission.toString()})(${locate}, globalThis.${name});true`,
        });
        if (exceptionDetails) throw new Error("payment observation failed");
        return await work();
      } finally {
        // 보낸 제출의 응답은 누르기보다 늦을 수 있다. 이어지는 리다이렉트를 끊지 않게 previous 는 남긴다
        destination = undefined;
        session.off("Runtime.bindingCalled", submitted);
        await session.send("Runtime.removeBinding", { name }).catch(() => {});
        await session
          .send("Runtime.evaluate", {
            contextId: executionContextId,
            expression: `globalThis.${name}?.(); delete globalThis.${name}`,
          })
          .catch(() => {});
      }
    },
    allowed(request: NavigationRequest) {
      const { top, method, url, requestId, redirectedRequestId } = request;
      if (!top || !url.startsWith("https://")) return false;
      allowSite(url, rules);
      if (redirectedRequestId) {
        if (
          redirectedRequestId !== previous ||
          method !== "GET" ||
          request.body !== undefined
        )
          return false;
      } else {
        if (method !== "POST" || url !== destination) return false;
        destination = undefined;
      }
      previous = requestId;
      return true;
    },
  };
}
