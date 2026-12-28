import type { z } from "zod";
import { CareerStoreError } from "./errors.ts";

const MAX_REPORTED_FIELDS = 5;
/** 정의하지 않은 칸의 이름은 보낸 쪽이 지은 글이라, 칸 이름 꼴일 때만 싣는다. */
const FIELD_NAME = /^[A-Za-z0-9_]{1,40}$/;

/** 어긋난 필드의 경로만 모은다. 값과 zod 문구는 담지 않는다. */
function invalidFields(error: z.ZodError): string[] {
  const fields = error.issues.flatMap((issue) => {
    const path = issue.path.map(String);
    if (issue.code === "unrecognized_keys") {
      return issue.keys.map((key) =>
        [...path, FIELD_NAME.test(key) ? key : "(알 수 없는 칸)"].join("."),
      );
    }
    return path.length > 0 ? [path.join(".")] : [];
  });
  return [...new Set(fields)].slice(0, MAX_REPORTED_FIELDS);
}

/**
 * 본문이 계약 schema 와 다르면 `400 BAD_REQUEST` 다. 오류 글은 어긋난 필드의 경로를 알린다.
 * zod 문구는 어긋난 값을 담을 수 있어 싣지 않는다.
 */
export function parseRequest<T>(schema: z.ZodType<T>, value: unknown): T {
  const parsed = schema.safeParse(value);
  if (!parsed.success) {
    const fields = invalidFields(parsed.error);
    throw new CareerStoreError(
      400,
      "BAD_REQUEST",
      fields.length > 0
        ? `요청 본문이 계약과 다릅니다. 필드: ${fields.join(", ")}`
        : "요청 본문이 계약과 다릅니다.",
    );
  }
  return parsed.data;
}
