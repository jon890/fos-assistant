import type { z } from "zod";
import type { CareerDatabase } from "../database.ts";
import { CareerStoreError } from "../errors.ts";
import {
  interviewSourceAddSchema,
  interviewSourceKeySchema,
  interviewSourceNoteSchema,
  type InterviewSource,
} from "./source-schema.ts";

type SourceRow = {
  source_key: string;
  title: string;
  source_class: InterviewSource["sourceClass"];
  usages_json: string;
  topics_json: string;
  url: string;
  feed_url: string | null;
  adapter: InterviewSource["adapter"];
  enabled: number;
  note: string | null;
};

const SOURCE_COLUMNS =
  "source_key, title, source_class, usages_json, topics_json, url, feed_url, adapter, enabled, note";

function source(row: SourceRow): InterviewSource {
  return {
    sourceKey: row.source_key,
    title: row.title,
    sourceClass: row.source_class,
    usages: JSON.parse(row.usages_json) as InterviewSource["usages"],
    topics: JSON.parse(row.topics_json) as InterviewSource["topics"],
    url: row.url,
    feedUrl: row.feed_url,
    adapter: row.adapter,
    enabled: row.enabled === 1,
    note: row.note,
  };
}

/** 추천을 고쳐 다시 넣을 수 있게 어느 칸이 왜 틀렸는지 알린다. 받은 값은 싣지 않는다. */
function parse<T>(schema: z.ZodType<T>, value: unknown): T {
  const parsed = schema.safeParse(value);
  if (parsed.success) return parsed.data;
  const issues = parsed.error.issues.map(({ path, message }) =>
    path.length > 0 ? `${path.join(".")}: ${message}` : message,
  );
  throw new CareerStoreError(400, "BAD_REQUEST", issues.join(" / "));
}

/** 면접 질문 출처의 저장 모듈이다(ADR-146). 기본 출처는 스키마 단계가 한 번만 넣는다. */
export class InterviewSourceStore {
  constructor(private readonly db: CareerDatabase) {}

  list(): InterviewSource[] {
    return this.db
      .all<SourceRow>(
        `SELECT ${SOURCE_COLUMNS} FROM interview_sources ORDER BY source_key`,
      )
      .map(source);
  }

  /** 있는 key 는 덮어쓰지 않는다. 덮어쓰면 사용자가 끈 출처가 추천을 거쳐 다시 켜진다. */
  add(body: unknown): Promise<{ source: InterviewSource }> {
    const input = parse(interviewSourceAddSchema, body);
    return this.db.transaction(() => {
      const now = new Date().toISOString();
      const inserted = this.db.run(
        `INSERT INTO interview_sources (${SOURCE_COLUMNS}, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?)
         ON CONFLICT (source_key) DO NOTHING`,
        [
          input.sourceKey,
          input.title,
          input.sourceClass,
          JSON.stringify(input.usages),
          JSON.stringify(input.topics),
          input.url,
          input.feedUrl,
          input.adapter,
          input.note,
          now,
          now,
        ],
      );
      if (inserted === 0)
        throw new CareerStoreError(
          409,
          "VERSION_CONFLICT",
          `이미 등록된 출처입니다: ${input.sourceKey}. 꺼진 출처는 enable 로 켭니다.`,
        );
      return { source: this.get(input.sourceKey) };
    });
  }

  setEnabled(
    sourceKey: unknown,
    enabled: boolean,
    note: unknown,
  ): Promise<{ source: InterviewSource }> {
    const key = parse(interviewSourceKeySchema, sourceKey);
    const reason = parse(interviewSourceNoteSchema, note);
    return this.db.transaction(() => {
      this.db.run(
        "UPDATE interview_sources SET enabled = ?, note = ?, updated_at = ? WHERE source_key = ?",
        [enabled, reason, new Date().toISOString(), key],
      );
      return { source: this.get(key) };
    });
  }

  private get(sourceKey: string): InterviewSource {
    const row = this.db.get<SourceRow>(
      `SELECT ${SOURCE_COLUMNS} FROM interview_sources WHERE source_key = ?`,
      [sourceKey],
    );
    if (!row)
      throw new CareerStoreError(
        404,
        "NOT_FOUND",
        `출처를 찾을 수 없습니다: ${sourceKey}`,
      );
    return source(row);
  }
}
