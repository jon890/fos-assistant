import type { CDPSession, Page, Protocol } from "playwright-core";
import { mergeFrames } from "./frames.ts";
import { pageExpression } from "./page-read.ts";
import { allowSite, ScreenFailure, type SiteRules } from "./sites.ts";

const expression = pageExpression();
const maxEncoded = Math.floor((2 * 1024 * 1024 * 4) / 3);
type PageValue = Parameters<typeof mergeFrames>[2] & {
  url: string;
  secret_filled: boolean;
  frames_truncated: boolean;
  frames: string[];
};

export function safePhoto(
  value: Partial<PageValue>,
  readable: (url: string) => boolean,
) {
  return (
    value.secret_filled === false &&
    value.frames_truncated === false &&
    Array.isArray(value.frames) &&
    value.frames.every(readable)
  );
}

function framesReadable(
  tree: Protocol.Page.FrameTree,
  readable: (url: string) => boolean,
): boolean {
  return (tree.childFrames ?? []).every((child) => {
    const url = child.frame.url;
    return (
      (url === "about:blank" || url === "about:srcdoc" || readable(url)) &&
      framesReadable(child, readable)
    );
  });
}

/** 브라우저 카드의 작은 그림이다. 보이는 영역을 이 폭(CSS 픽셀)까지 줄여 찍는다. 화면이 더 좁으면 줄이지 않는다. */
export const FRAME = { width: 960, quality: 60 };

/** 보이는 영역만 찍는 범위다. 폭이 상한보다 넓으면 줄인다. */
async function frameClip(session: CDPSession, width: number) {
  const { cssVisualViewport: view } = await session.send(
    "Page.getLayoutMetrics",
  );
  if (!(view.clientWidth > 0) || !(view.clientHeight > 0))
    throw new ScreenFailure("page_changed");
  return {
    x: view.pageX,
    y: view.pageY,
    width: view.clientWidth,
    height: view.clientHeight,
    scale: Math.min(1, width / view.clientWidth),
  };
}

/**
 * 화면의 글과 요소를 읽거나 사진을 찍는다. frame 을 주면 사진을 그 폭과 품질의 작은 그림으로 찍는다.
 * 작은 그림도 사진과 같은 비밀 칸과 끼워진 화면 판정을 거친다.
 */
export async function readScreen(
  page: Page,
  session: CDPSession,
  beforeUrl: string,
  rules: SiteRules,
  photo: boolean,
  signal: AbortSignal,
  purchaseAssigned = false,
  frame?: { width: number; quality: number },
  find?: string,
) {
  allowSite(beforeUrl, rules);
  const { frameTree } = await session.send("Page.getFrameTree");
  const { executionContextId } = await session.send(
    "Page.createIsolatedWorld",
    { frameId: frameTree.frame.id, worldName: "fos-read" },
  );
  async function evaluate(script: string) {
    signal.throwIfAborted();
    const result = await session.send("Runtime.evaluate", {
      expression: script,
      contextId: executionContextId,
      returnByValue: true,
    });
    if (result.exceptionDetails || !result.result.value)
      throw new ScreenFailure("page_changed");
    return result.result.value;
  }
  const value = (await evaluate(
    photo
      ? expression
      : pageExpression({
          op: "read",
          purchaseAssigned,
          fieldValues: true,
          find,
        }),
  )) as PageValue;
  const documentUrl = value.url;
  if (documentUrl?.startsWith("chrome-error://"))
    throw new ScreenFailure("page_unreachable");
  if (beforeUrl !== documentUrl) throw new ScreenFailure("page_changed");
  if (!photo) await mergeFrames(session, frameTree, value);
  const readable = (url: string) => {
    try {
      allowSite(url, rules);
      return true;
    } catch {
      return false;
    }
  };
  // Chromium은 별도 렌더러의 iframe을 최상위 CDP 프레임 트리에서 생략할 수 있다.
  const actualFramesReadable = () =>
    page.frames().every((frame) => {
      const url = frame.url();
      return url === "about:blank" || url === "about:srcdoc" || readable(url);
    });
  let imageBase64: string | undefined;
  if (photo) {
    if (
      !actualFramesReadable() ||
      !safePhoto(value, readable) ||
      !framesReadable(frameTree, readable)
    )
      throw new ScreenFailure("secret_visible");
    const { data } = await session.send(
      "Page.captureScreenshot",
      frame
        ? {
            format: "jpeg",
            quality: frame.quality,
            clip: await frameClip(session, frame.width),
          }
        : { format: "jpeg", quality: 70 },
    );
    if (!data || data.length > maxEncoded) throw new ScreenFailure("too_large");
    const afterCapture = await evaluate(expression);
    const current = await session.send("Page.getFrameTree");
    if (
      !actualFramesReadable() ||
      !safePhoto(afterCapture, readable) ||
      !framesReadable(current.frameTree, readable)
    )
      throw new ScreenFailure("secret_visible");
    imageBase64 = data;
  }
  // 읽은 뒤의 주소와 문서는 프레임 트리 한 번으로 본다. 프레임의 주소는 조각(#)을 따로 준다
  signal.throwIfAborted();
  const after = (await session.send("Page.getFrameTree")).frameTree.frame;
  const afterUrl = after.url + (after.urlFragment ?? "");
  if (afterUrl !== documentUrl || after.loaderId !== frameTree.frame.loaderId)
    throw new ScreenFailure("page_changed");
  return {
    beforeUrl,
    documentUrl,
    afterUrl,
    ...(photo ? { mimeType: "image/jpeg", imageBase64 } : { page: value }),
  };
}
