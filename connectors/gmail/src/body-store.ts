import { createHash } from "node:crypto";
import { BODY_KEEP_MAX, BODY_KEEP_MS } from "./constants.ts";
import type { ReadableMessage } from "./message.ts";

interface Kept {
  value: ReadableMessage;
  expiresAt: number;
  timer: ReturnType<typeof setTimeout>;
}

/**
 * 나눠 읽는 메일의 본문을 이 프로세스의 메모리에만 잠시 둔다. 쪽마다 전체를 다시 받지 않으려는 것이다.
 * 정한 수와 시간을 넘으면 버리고, 파일이나 로그에 쓰지 않는다. 값의 까닭은
 * docs/features/proactive/mail-watch/design.md 의 "긴 메일 나눠 읽기" 가 갖는다.
 */
export class BodyStore {
  private readonly kept = new Map<string, Kept>();
  constructor(private readonly now: () => number = () => performance.now()) {}

  /** 연결과 메일이 모두 같을 때만 돌려준다. */
  get(connection: string, messageId: string) {
    const key = keyOf(connection, messageId);
    const found = this.kept.get(key);
    if (!found) return undefined;
    if (this.now() < found.expiresAt) return found.value;
    this.drop(key);
    return undefined;
  }

  put(connection: string, messageId: string, value: ReadableMessage) {
    const key = keyOf(connection, messageId);
    this.drop(key);
    // 다시 부르지 않아도 정한 시간이 지나면 메모리에서 없앤다. 프로세스가 끝나는 것은 막지 않는다.
    const timer = setTimeout(() => this.drop(key), BODY_KEEP_MS);
    timer.unref();
    this.kept.set(key, { value, expiresAt: this.now() + BODY_KEEP_MS, timer });
    for (const oldest of this.kept.keys()) {
      if (this.kept.size <= BODY_KEEP_MAX) break;
      this.drop(oldest);
    }
  }

  private drop(key: string) {
    clearTimeout(this.kept.get(key)?.timer);
    this.kept.delete(key);
  }
}

/** 연결을 가르는 값에는 비밀값이 섞이므로 지문만 열쇠로 둔다. */
const keyOf = (connection: string, messageId: string) =>
  createHash("sha256")
    .update(JSON.stringify([connection, messageId]))
    .digest("hex");
