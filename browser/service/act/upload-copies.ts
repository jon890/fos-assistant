// 비서가 사이트에 올릴 파일의 사본이다. Control Plane 이 조각으로 보내고, 조작(screen.act)이 화면의 파일 칸에 넣은 뒤 지운다.
//
// 사본은 메모리에만 두고 디스크에 쓰지 않는다. 언제 지우는지는 docs/features/browser/browser-files/design.md 의 "올리기" 가 정한다.
// 이름과 내용은 로그에 남기지 않는다.

import type { Operation } from "../server/protocol.ts";
import { ScreenFailure } from "../server/sites.ts";
import { KEEP_MS } from "./files.ts";

/** 함께 두는 사본의 합계 상한이다. 화면에 넣을 때 base64 로 바꾼 글이 힙에 올라가서 서비스의 힙 상한(SERVICE_HEAP_MB) 안에 드는 값으로 둔다. */
export const MAX_COPY_BYTES = 20 * 1024 * 1024;
/** 한 번에 넣는 파일 수의 상한이다. Control Plane 의 도구가 같은 값을 쓴다. */
export const MAX_COPIES = 10;

export const COPY_ID = /^[0-9a-f]{32}$/;
const CONVERSATION = /^[1-9][0-9]{0,18}$/;

/** 파일 칸에 넣을 파일 하나다. */
export interface UploadFile {
  name: string;
  mimeType: string;
  buffer: Buffer;
}

interface Copy extends UploadFile {
  conversation: string;
  /** 앞에서부터 이어 받은 바이트 수다. */
  received: number;
  at: number;
}

export class UploadCopies {
  /** 먼저 받기 시작한 것이 앞에 있다. */
  private readonly copies = new Map<string, Copy>();
  private readonly clock: () => number;

  constructor(clock: () => number = Date.now) {
    this.clock = clock;
  }

  run(
    operation: Operation,
    body: Record<string, unknown>,
  ): Record<string, unknown> {
    if (operation !== "file.put") throw new ScreenFailure("internal");
    const { conversation, id, name, type, size, offset, dataBase64 } = body;
    if (
      typeof conversation !== "string" ||
      !CONVERSATION.test(conversation) ||
      typeof id !== "string" ||
      !COPY_ID.test(id) ||
      typeof name !== "string" ||
      !name ||
      typeof type !== "string" ||
      typeof dataBase64 !== "string" ||
      !Number.isSafeInteger(size) ||
      !Number.isSafeInteger(offset) ||
      (size as number) <= 0 ||
      (offset as number) < 0
    )
      throw new ScreenFailure("internal");
    if ((size as number) > MAX_COPY_BYTES) throw new ScreenFailure("too_large");
    this.sweep();
    let copy = this.copies.get(id);
    if (!copy) {
      if (offset !== 0) throw new ScreenFailure("page_changed");
      this.makeRoom(size as number);
      copy = {
        conversation,
        name,
        mimeType: type,
        buffer: Buffer.alloc(size as number),
        received: 0,
        at: this.clock(),
      };
      this.copies.set(id, copy);
    }
    const part = Buffer.from(dataBase64, "base64");
    const end = (offset as number) + part.length;
    // 답을 받지 못해 같은 조각을 다시 보낼 수 있다. 빈 자리를 남기는 조각은 받지 않는다
    if (
      copy.conversation !== conversation ||
      copy.buffer.length !== size ||
      (offset as number) > copy.received ||
      part.length === 0 ||
      end > copy.buffer.length
    )
      throw new ScreenFailure("internal");
    part.copy(copy.buffer, offset as number);
    copy.received = Math.max(copy.received, end);
    return { received: copy.received };
  }

  /** 그 대화가 다 보낸 사본이다. 하나라도 없거나 덜 받았으면 null 이다. */
  open(conversation: unknown, ids: string[]): UploadFile[] | null {
    this.sweep();
    const found = ids.map((id) => this.copies.get(id));
    return found.every(
      (copy): copy is Copy =>
        copy !== undefined &&
        copy.conversation === conversation &&
        copy.received === copy.buffer.length,
    )
      ? found.map(({ name, mimeType, buffer }) => ({ name, mimeType, buffer }))
      : null;
  }

  drop(ids: string[]): void {
    for (const id of ids) this.copies.delete(id);
  }

  /** 조작이 오지 않아 남은 사본을 지운다. 받은 파일을 지우는 시간과 같다. */
  sweep(): void {
    for (const [id, copy] of this.copies)
      if (this.clock() - copy.at >= KEEP_MS) this.copies.delete(id);
  }

  private makeRoom(size: number): void {
    let total = size;
    for (const copy of this.copies.values()) total += copy.buffer.length;
    for (const [id, copy] of this.copies) {
      if (total <= MAX_COPY_BYTES) return;
      total -= copy.buffer.length;
      this.copies.delete(id);
    }
  }
}

export const uploadCopies = new UploadCopies();

/** 파일 칸이 받는 것이다. 화면의 칸에서 읽는다. */
export interface FileField {
  accept: string;
  multiple: boolean;
  folder: boolean;
}

/** 파일을 넣지 못한 까닭이다. 화면에는 아무것도 넣지 않았다. */
export type Unfit = "accept" | "multiple" | "no_chooser";

/** 그 칸이 이 파일들을 받는가. 사람이 고르기 창에서 고를 수 있는 것과 같게 본다. */
export function unfit(field: FileField, files: UploadFile[]): Unfit | null {
  if (field.folder) return "no_chooser";
  if (files.length > 1 && !field.multiple) return "multiple";
  return files.every((file) => accepts(field.accept, file)) ? null : "accept";
}

function accepts(accept: string, { name, mimeType }: UploadFile): boolean {
  // 점도 빗금도 없는 낱말은 HTML 이 정한 꼴이 아니라 브라우저가 무시한다.
  // image/jpg 는 표준 이름이 아니지만 사이트가 흔히 적어 image/jpeg 로 본다
  const kinds = accept
    .toLowerCase()
    .split(",")
    .map((each) => each.trim())
    .filter((each) => /^\.[^/]+$|^[^/\s]+\/[^/\s]+$/.test(each));
  const type = mimeType.toLowerCase();
  return (
    kinds.length === 0 ||
    kinds.some((kind) =>
      kind.startsWith(".")
        ? name.toLowerCase().endsWith(kind)
        : kind === "*/*" ||
          (kind.endsWith("/*")
            ? type.startsWith(kind.slice(0, -1))
            : type === (kind === "image/jpg" ? "image/jpeg" : kind)),
    )
  );
}
