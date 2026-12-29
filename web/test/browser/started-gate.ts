import type { Page } from "../../node_modules/@playwright/test/index.js";

/** 대화 단위 SSE 의 `started` 사건을 어떻게 할지다. 답이 열린 뒤 시작하기까지의 틈을 길게 벌려 본다. */
type StartedGate = Window & {
  startedGate?: "pass" | "hold" | "drop";
  openStartedGate?: () => void;
};

/**
 * 화면이 받는 대화 단위 SSE 의 `started` 사건을 붙잡거나 버린다. 다른 사건과 순서는 그대로 둔다.
 *
 * <p>서버가 대기 글을 저장했다고 알린 뒤 답을 시작했다고 알릴 때까지의 틈은 짧아, 그대로 두면 그사이 화면을 볼 수 없다.
 */
export async function gateStartedEvents(page: Page) {
  await page.addInitScript(() => {
    const gate = window as StartedGate;
    const original = window.fetch.bind(window);
    window.fetch = async (input, init) => {
      const response = await original(input, init);
      const path = new URL(
        input instanceof Request ? input.url : String(input),
        window.location.href,
      ).pathname;
      if (!/\/conversations\/[^/]+\/events$/.test(path) || !response.body)
        return response;
      let text = "";
      const body = response.body
        .pipeThrough(new TextDecoderStream())
        .pipeThrough(
          new TransformStream<string, string>({
            async transform(chunk, controller) {
              text += chunk;
              const frames = text.split("\n\n");
              text = frames.pop() ?? "";
              for (const frame of frames) {
                const started = /"type"\s*:\s*"started"/.test(frame);
                if (started && gate.startedGate === "drop") continue;
                if (started && gate.startedGate === "hold")
                  await new Promise<void>((resolve) => {
                    gate.openStartedGate = resolve;
                  });
                controller.enqueue(`${frame}\n\n`);
              }
            },
          }),
        )
        .pipeThrough(new TextEncoderStream());
      return new Response(body, {
        status: response.status,
        headers: response.headers,
      });
    };
  });
}

export async function setStartedGate(
  page: Page,
  mode: "pass" | "hold" | "drop",
) {
  await page.evaluate((value) => {
    (window as StartedGate).startedGate = value;
  }, mode);
}

/** 붙잡아 둔 `started` 사건이 올 때까지 기다린다. 서버는 이미 답을 열었고 화면은 아직 시작을 모른다. */
export async function waitForHeldStart(page: Page) {
  await page.waitForFunction(
    () => (window as StartedGate).openStartedGate !== undefined,
  );
}

/** 붙잡은 `started` 사건을 화면에 보내고 그 뒤 사건은 붙잡지 않는다. */
export async function openStartedGate(page: Page) {
  await page.evaluate(() => {
    const gate = window as StartedGate;
    gate.startedGate = "pass";
    gate.openStartedGate?.();
    gate.openStartedGate = undefined;
  });
}
