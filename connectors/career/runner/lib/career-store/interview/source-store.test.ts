import { afterEach, expect, test } from "bun:test";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../test-support.ts";
import { interviewSourceAddSchema } from "./source-schema.ts";
import { InterviewSourceStore } from "./source-store.ts";

afterEach(cleanupCareerWorkspaces);

test("기본 면접 출처가 추가할 때와 같은 계약을 만족하고 주소도 바뀌지 않는다", () => {
  const { db } = createCareerWorkspace();
  for (const { enabled, note, ...source } of new InterviewSourceStore(
    db,
  ).list()) {
    expect({ enabled, note }).toEqual({ enabled: true, note: null });
    const parsed = interviewSourceAddSchema.safeParse({
      ...source,
      note: "검사",
    });
    expect({ key: source.sourceKey, error: parsed.error }).toEqual({
      key: source.sourceKey,
      error: undefined,
    });
    expect(parsed.data?.url).toBe(source.url);
  }
});
