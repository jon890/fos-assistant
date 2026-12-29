import type { CDPSession, Page, Protocol } from "playwright-core";
import { limits } from "./read-values.ts";
import { lateFrames, mergeFrames, noteShadowed, readFrames } from "./frames.ts";
import { pageExpression } from "./page-read.ts";
import { framesSafe, photoExpression, textAbsent } from "./photo-check.ts";
import { allowSite, ScreenFailure, type SiteRules } from "../server/sites.ts";
import { filledValues } from "../act/filled-values.ts";
import { typedCodes } from "./typed-codes.ts";

const maxEncoded = Math.floor((2 * 1024 * 1024 * 4) / 3);
type PageValue = Parameters<typeof mergeFrames>[3];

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
 * 화면의 글과 요소를 읽거나 사진을 찍는다. photo.engine 은 그 연결에 등록한 선택자 엔진의 이름이다. photo.frame 을 주면 사진을 그 폭과
 * 품질의 작은 그림으로 찍는다. 작은 그림도 사진과 같은 검사(photo-check.ts)를 거친다. maxText 는 읽을 글의 상한이다. framed 면
 * 끼워진 화면을 합치지 않고 화면마다의 사실을 frames 에 따로 준다.
 */
export async function readScreen(
  page: Page,
  session: CDPSession,
  beforeUrl: string,
  rules: SiteRules,
  photo: {
    engine: string;
    frame?: { width: number; quality: number };
  } | null,
  signal: AbortSignal,
  purchaseAssigned = false,
  find?: string,
  maxText: number = limits.MAX_TEXT,
  framed = false,
) {
  allowSite(beforeUrl, rules);
  let { frameTree } = await session.send("Page.getFrameTree");
  if (!photo && !framed) frameTree = await lateFrames(session, frameTree);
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
    return filledValues.whole(result.result.value);
  }
  const value = (await evaluate(
    photo
      ? photoExpression
      : pageExpression({
          op: "read",
          purchaseAssigned,
          fieldValues: true,
          find,
          maxText,
        }),
  )) as PageValue;
  const documentUrl = value.url;
  if (documentUrl?.startsWith("chrome-error://"))
    throw new ScreenFailure("page_unreachable");
  if (beforeUrl !== documentUrl) throw new ScreenFailure("page_changed");
  if (!photo) {
    if (framed) {
      delete value.mergeable;
      const urls = page
        .frames()
        .slice(1)
        .map((frame) => frame.url());
      value.frames = (
        await readFrames(session, frameTree, urls, purchaseAssigned)
      ).facts;
    } else {
      const inner = await mergeFrames(
        page,
        session,
        frameTree,
        value,
        rules,
        maxText,
        true,
      );
      await noteShadowed(session, frameTree.frame.id, inner, value);
    }
    const partial = filledValues.leftPartial(frameTree);
    for (const row of value.elements) {
      // 넣은 계좌번호나 그 일부가 든 칸은 값 대신 채워졌다는 것만 알린다
      if (row.value && (partial || filledValues.isNumber(String(row.value)))) {
        delete row.value;
        row.value_withheld = true;
        row.value_present = true;
      }
      const code = String(row.shown_code ?? "");
      if (!code || !(typedCodes.has(code) || filledValues.shown(code)))
        continue;
      delete row.shown_code;
      row.value_withheld = true;
      row.value_present = true;
    }
  }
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
  // 넣은 비밀번호가 보이거나 보이는지 확인하지 못하면 찍지 않는다
  const secretShown = async () =>
    !filledValues.empty &&
    !(await textAbsent(page, session, (text) => filledValues.shown(text)));
  const checkPhoto = async (
    top: { safe?: boolean; codes?: string[] },
    tree: Protocol.Page.FrameTree,
    engine: string,
  ) => {
    if (
      top.safe !== true ||
      filledValues.leftPartial(tree) ||
      top.codes?.some((code) => typedCodes.has(code)) ||
      !actualFramesReadable() ||
      !framesReadable(tree, readable) ||
      !(await framesSafe(page, session, engine, tree)) ||
      (await secretShown())
    )
      throw new ScreenFailure("secret_visible");
  };
  let imageBase64: string | undefined;
  if (photo) {
    const { engine, frame } = photo;
    await checkPhoto(value, frameTree, engine);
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
    // 찍는 사이에 비밀번호 보기를 켜거나 화면을 끼울 수 있어 같은 검사를 다시 한다
    const current = await session.send("Page.getFrameTree");
    await checkPhoto(
      await evaluate(photoExpression),
      current.frameTree,
      engine,
    );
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
