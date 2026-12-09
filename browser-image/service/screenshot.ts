import type { CDPSession, Protocol } from "playwright-core";
import { pageExpression } from "./page-read.ts";
import { allowSite, ScreenFailure, type SiteRules } from "./sites.ts";

const expression = pageExpression();
const maxEncoded = Math.floor(2 * 1024 * 1024 * 4 / 3);
interface PageValue {
  url: string; document: string; secret_filled: boolean; frames_truncated: boolean; frames: string[];
}

export function safePhoto(value: Partial<PageValue>, readable: (url: string) => boolean) {
  return value.secret_filled === false && value.frames_truncated === false && Array.isArray(value.frames)
    && value.frames.every(readable);
}

function framesReadable(tree: Protocol.Page.FrameTree, readable: (url: string) => boolean): boolean {
  return (tree.childFrames ?? []).every(child => {
    const url = child.frame.url;
    return (url === "about:blank" || url === "about:srcdoc" || readable(url)) && framesReadable(child, readable);
  });
}

export async function readScreen(session: CDPSession, beforeUrl: string, rules: SiteRules, photo: boolean, signal: AbortSignal) {
  allowSite(beforeUrl, rules);
  const { frameTree } = await session.send("Page.getFrameTree");
  const { executionContextId } = await session.send("Page.createIsolatedWorld", { frameId: frameTree.frame.id, worldName: "fos-read" });
  async function evaluate(script: string) {
    signal.throwIfAborted();
    const result = await session.send("Runtime.evaluate", { expression: script, contextId: executionContextId, returnByValue: true });
    if (result.exceptionDetails || !result.result.value) throw new ScreenFailure("page_changed");
    return result.result.value;
  }
  const value = await evaluate(expression) as PageValue;
  const documentUrl = value.url;
  if (documentUrl?.startsWith("chrome-error://")) throw new ScreenFailure("page_unreachable");
  if (beforeUrl !== documentUrl) throw new ScreenFailure("page_changed");
  const readable = (url: string) => {
    try { allowSite(url, rules); return true; } catch { return false; }
  };
  let imageBase64: string | undefined;
  if (photo) {
    if (!safePhoto(value, readable) || !framesReadable(frameTree, readable)) throw new ScreenFailure("secret_visible");
    const { data } = await session.send("Page.captureScreenshot", { format: "jpeg", quality: 70 });
    if (!data || data.length > maxEncoded) throw new ScreenFailure("too_large");
    const afterCapture = await evaluate(expression);
    const current = await session.send("Page.getFrameTree");
    if (!safePhoto(afterCapture, readable) || !framesReadable(current.frameTree, readable)) throw new ScreenFailure("secret_visible");
    imageBase64 = data;
  }
  const afterUrl = await evaluate("location.href");
  const after = await session.send("Page.getFrameTree");
  if (afterUrl !== documentUrl || after.frameTree.frame.loaderId !== frameTree.frame.loaderId) throw new ScreenFailure("page_changed");
  return { beforeUrl, documentUrl, afterUrl, ...(photo ? { mimeType: "image/jpeg", imageBase64 } : { page: value }) };
}
