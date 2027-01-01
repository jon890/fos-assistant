import { Buffer } from "node:buffer";
import { open } from "node:fs/promises";
import { join } from "node:path";
import { sourceCommit } from "@fos/shared/lib/source-commit.ts";

/** SHA 40자리, 마지막 LF 한 글자에 더해 하나라도 남는지를 본다. 파일 원문을 모두 읽거나 기록하지 않는다. */
const READ_LIMIT = 42;

/** 지금 응답하는 standalone 웹 산출물의 빌드 기록이다. 환경 변수나 Git 에서 값을 대신 읽지 않는다. */
export async function webSourceCommit(): Promise<string | null> {
  try {
    const file = await open(join(process.cwd(), "fos-source-commit.txt"), "r");
    try {
      const bytes = Buffer.alloc(READ_LIMIT);
      let length = 0;
      while (length < bytes.length) {
        const { bytesRead } = await file.read(
          bytes,
          length,
          bytes.length - length,
          length,
        );
        if (bytesRead === 0) break;
        length += bytesRead;
      }
      const value = bytes.subarray(0, length).toString("utf8");
      return (
        sourceCommit(value.endsWith("\n") ? value.slice(0, -1) : value) ?? null
      );
    } finally {
      await file.close();
    }
  } catch {
    return null;
  }
}
