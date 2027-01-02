import type { CDPSession } from "playwright-core";
import type { ElementCommand } from "../act/acts.ts";
import { pageExpression } from "../page/page-read.ts";

// 격리된 읽기 공간에서만 돈다. 누른 단추나 그 양식이 실제 이동을 시작했는지 본다.
// formdata 는 값만 읽어도 일어나므로 제출 근거로 쓰지 않는다.
function observe(found, identity, notify) {
  const button = found.ok && found.el;
  const seen = button && globalThis.fosPaymentForms?.get(button);
  if (!seen || seen.id !== identity) return;
  const controller = new AbortController();
  const options = { capture: true, signal: controller.signal };
  let clicked = false;
  button.addEventListener(
    "click",
    (event) => {
      if (event.isTrusted && button.form === seen.form) clicked = true;
    },
    { ...options, once: true },
  );
  navigation.addEventListener(
    "navigate",
    (event) => {
      if (!event.isTrusted || !event.formData) return;
      const source = event.sourceElement;
      const original = source === button || source === seen.form;
      const same =
        clicked &&
        original &&
        button.form === seen.form &&
        globalThis.fosPaymentForms.get(button) === seen &&
        seen.same(event.formData);
      notify(same ? "original" : original ? "changed" : "other");
    },
    options,
  );
  return () => controller.abort();
}

/** 결제 확인이 끝날 때까지 관찰한다. 양식 값은 읽기 공간 밖으로 내보내지 않는다. */
export async function observeForm(
  session: CDPSession,
  frameId: string,
  command: ElementCommand,
  form: string,
  heard: (proof: string) => void,
) {
  const { executionContextId } = await session.send(
    "Page.createIsolatedWorld",
    { frameId, worldName: "fos-read" },
  );
  const name = "fosConfirm" + crypto.randomUUID().replaceAll("-", "");
  const listen = (event: {
    name: string;
    executionContextId: number;
    payload: string;
  }) => {
    if (event.name === name && event.executionContextId === executionContextId)
      heard(event.payload);
  };
  const stop = () => {
    session.off("Runtime.bindingCalled", listen);
    void session.send("Runtime.removeBinding", { name }).catch(() => {});
    void session
      .send("Runtime.evaluate", {
        contextId: executionContextId,
        expression: `globalThis.${name}?.();delete globalThis.${name}`,
      })
      .catch(() => {});
  };
  const locate = pageExpression({ ...command, op: "locate", intent: "click" });
  await session.send("Runtime.addBinding", { name, executionContextId });
  session.on("Runtime.bindingCalled", listen);
  try {
    const { exceptionDetails, result } = await session.send(
      "Runtime.evaluate",
      {
        contextId: executionContextId,
        expression: `globalThis.${name}=(${observe.toString()})(${locate},${JSON.stringify(form)},globalThis.${name});!!globalThis.${name}`,
      },
    );
    if (exceptionDetails) throw Error("결제 양식 확인 실패");
    if (!result.value) {
      stop();
      return undefined;
    }
    return stop;
  } catch (error) {
    stop();
    throw error;
  }
}
