import type { Locator, Page } from "@playwright/test";

/** 로그인 카드의 자리를 보는 두 spec(`card-place.spec.ts`, `login-card-place.spec.ts`)이 함께 쓰는 도우미다. 서버를 부르지 않는다. */

declare global {
  interface Window {
    /** 시계가 바꾸기 전의 `requestAnimationFrame` 으로 실제 그리기 한 번을 기다린다 */
    nextPaint?: () => Promise<void>;
  }
}

/**
 * `page.clock` 을 설치한다. 시계는 `requestAnimationFrame` 도 자기 타이머로 바꾸므로, 실제 그리기를 기다릴 수 있게 원래 것을 먼저 잡아 둔다.
 * 지금 문서와 뒤에 여는 문서에 모두 건다.
 */
export async function installClock(page: Page) {
  const keep = () => {
    const frame = window.requestAnimationFrame.bind(window);
    window.nextPaint ??= () => new Promise((resolve) => frame(() => resolve()));
  };
  await page.addInitScript(keep);
  await page.evaluate(keep);
  await page.clock.install();
}

/** 메시지 목록의 맨 아래까지 남은 거리다. */
export function gapOf(page: Page) {
  return page
    .getByTestId("message-scroll")
    .evaluate((list) =>
      Math.round(list.scrollHeight - list.scrollTop - list.clientHeight),
    );
}

/** 메시지 목록과 그 창의 높이, 스크롤이 실제 그리기 세 번 동안 그대로일 때까지 기다린다. `installClock` 을 먼저 부른다. */
export function still(page: Page) {
  return page.getByTestId("message-scroll").evaluate(async (list) => {
    const now = () =>
      `${list.scrollHeight}:${list.clientHeight}:${list.scrollTop}`;
    let seen = now();
    for (let frames = 0; frames < 3; frames++) {
      await window.nextPaint!();
      if (now() === seen) continue;
      seen = now();
      frames = -1;
    }
  });
}

/**
 * 카드가 옮겨지거나 놓인 뒤 화면이 자리를 맞추는 시간(600ms)을 시계로 지난다. 맞추기는 프레임마다 같은 일을 되풀이하므로 처음과 끝만 프레임마다
 * 돌리고 가운데는 건너뛴다.
 */
async function passPlacing(page: Page) {
  await page.clock.runFor(100);
  await page.clock.fastForward(500);
  await page.clock.runFor(100);
}

/** 자리를 맞추는 시간을 시계로 진행해 끝낸 뒤 실제 배치가 멈출 때까지 기다린다. */
export async function settle(page: Page) {
  await passPlacing(page);
  await still(page);
}

/**
 * 자리를 맞추는 시간을 시계로 진행하는 동안 시계의 프레임마다, 그 뒤 실제 그리기 세 번마다 목록의 스크롤과 카드가 화면 아래쪽 끝보다 위에
 * 있었는지를 적는다.
 */
export async function watchPlacing(page: Page, card: Locator) {
  // 지켜보기를 시작한 뒤에 시간을 진행하도록 손잡이를 먼저 받는다
  const watching = await card.evaluateHandle((element) => {
    const scroll = element.closest('[data-testid="message-scroll"]')!;
    const seen = { tops: [] as number[], shown: false };
    let watch = true;
    const look = () => {
      if (!seen.tops.includes(scroll.scrollTop))
        seen.tops.push(scroll.scrollTop);
      seen.shown ||=
        element.getBoundingClientRect().top <
        scroll.getBoundingClientRect().bottom;
    };
    const next = () => {
      look();
      if (watch) requestAnimationFrame(next);
    };
    next();
    return {
      async finish() {
        for (let frame = 0; frame < 3; frame++) {
          await window.nextPaint!();
          look();
        }
        watch = false;
        return seen;
      },
    };
  });
  await passPlacing(page);
  return watching.evaluate((held) => held.finish());
}
