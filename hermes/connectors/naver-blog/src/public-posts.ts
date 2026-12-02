import manifest from "../assistant.json";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import { guard, ToolError } from "./errors.ts";
import { BLOG_ID_PATTERN, type Env } from "./session.ts";

const PUBLIC_POSTS_MAX = 50;
const TIMEOUT_MS = 8_000;
const MAX_BYTES = 2 * 1024 * 1024;
const EXCERPT_MAX = 300;

export type PublicPostsFetch = (
  url: string,
  init: RequestInit,
) => Promise<Response>;

function invalidFeed(): never {
  throw new ToolError("NAVER_BLOG_RSS_INVALID");
}

async function readFeed(response: Response) {
  const reader = response.body?.getReader();
  if (!reader) return invalidFeed();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  const decode = (chunk?: Uint8Array) => {
    try {
      return decoder.decode(chunk, { stream: chunk !== undefined });
    } catch {
      return invalidFeed();
    }
  };
  let bytes = 0;
  let xml = "";
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) return xml + decode();
      bytes += value.byteLength;
      if (bytes > MAX_BYTES) return invalidFeed();
      xml += decode(value);
    }
  } finally {
    void reader.cancel().catch(() => {});
  }
}

const ENTITIES: Record<string, string> = {
  amp: "&",
  lt: "<",
  gt: ">",
  quot: '"',
  apos: "'",
  nbsp: " ",
};

function decodeEntities(text: string) {
  return text.replace(
    /&(#(?:x[0-9a-f]+|[0-9]+)|[a-z]+);/gi,
    (entity, key: string) => {
      if (!key.startsWith("#"))
        return Object.hasOwn(ENTITIES, key) ? ENTITIES[key]! : entity;
      const hex = key[1]?.toLowerCase() === "x";
      const number = Number.parseInt(key.slice(hex ? 2 : 1), hex ? 16 : 10);
      return number > 0 &&
        number <= 0x10ffff &&
        !(number >= 0xd800 && number <= 0xdfff)
        ? String.fromCodePoint(number)
        : entity;
    },
  );
}

function toPost(fields: Map<string, string>, blogId: string) {
  const title = fields.get("title")?.trim();
  const link = fields.get("link")?.trim() ?? "";
  const url = URL.parse(link);
  const validHost =
    url?.hostname === "blog.naver.com" || url?.hostname === "m.blog.naver.com";
  const owner =
    url?.pathname === "/PostView.naver"
      ? url.searchParams.get("blogId")
      : url?.pathname.split("/")[1];
  const date = Date.parse(fields.get("pubDate") ?? "");
  if (
    !title ||
    !url ||
    !validHost ||
    !["http:", "https:"].includes(url.protocol) ||
    url.username ||
    url.password ||
    url.port ||
    owner?.toLowerCase() !== blogId.toLowerCase() ||
    !Number.isFinite(date)
  )
    return invalidFeed();

  const text = decodeEntities(
    (fields.get("description") ?? "").replace(/<[^>]*>/g, " "),
  )
    .replace(/\s+/g, " ")
    .trim();
  return {
    title,
    url: link,
    category: fields.get("category")?.trim() || null,
    published_at: new Date(date).toISOString(),
    excerpt: Array.from(text).slice(0, EXCERPT_MAX).join(""),
  };
}

/** 네이버 RSS 의 닫는 태그와 직접 자식만 읽는다. CDATA 안의 HTML 은 XML 태그로 보지 않는다. */
function parseFeed(xml: string, blogId: string) {
  const token =
    /<!--[^]*?-->|<\?xml\s+[^?]*\?>|<!\[CDATA\[([^]*?)\]\]>|<\/(\w[\w:.-]*)\s*>|<(\w[\w:.-]*)((?:\s+[\w:.-]+\s*=\s*(?:"[^"<]*"|'[^'<]*'))*)\s*(\/?)>|([^<]+)/gy;
  const stack: string[] = [];
  const posts: ReturnType<typeof toPost>[] = [];
  let fields = new Map<string, string>();
  let channelSeen = false;
  let rootSeen = false;
  let offset = 0;

  while (offset < xml.length) {
    const match = token.exec(xml);
    if (!match) return invalidFeed();
    const [raw, cdata, close, open, attrs, empty, plain] = match;
    const depth = stack.length;
    if (open) {
      if (depth === 0) {
        if (
          open !== "rss" ||
          rootSeen ||
          !/\sversion\s*=\s*(?:"2\.0"|'2\.0')/.test(attrs!)
        )
          return invalidFeed();
        rootSeen = true;
      }
      if (depth === 1 && open === "channel") {
        if (channelSeen) return invalidFeed();
        channelSeen = true;
      }
      if (depth === 2 && stack[1] === "channel" && open === "item") {
        fields = new Map();
        if (empty) return invalidFeed();
      }
      if (!empty) stack.push(open);
    } else if (close) {
      if (stack.pop() !== close) return invalidFeed();
      if (depth === 3 && stack[1] === "channel" && close === "item")
        posts.push(toPost(fields, blogId));
    } else if (plain !== undefined || cdata !== undefined) {
      if (!depth && (cdata !== undefined || plain?.trim()))
        return invalidFeed();
      if (depth === 4 && stack[1] === "channel" && stack[2] === "item") {
        const key = stack[3]!;
        fields.set(
          key,
          (fields.get(key) ?? "") + (cdata ?? decodeEntities(plain!)),
        );
      }
    } else if (raw.startsWith("<?") && offset !== 0) {
      return invalidFeed();
    }
    offset = token.lastIndex;
  }
  if (!channelSeen || stack.length) return invalidFeed();
  return posts.sort((a, b) => b.published_at.localeCompare(a.published_at));
}

async function listPublicPosts(
  env: Env,
  count: number,
  fetchFeed: PublicPostsFetch,
) {
  const blogId = env.NAVER_BLOG_ID ?? "";
  if (!BLOG_ID_PATTERN.test(blogId))
    throw new ToolError("NAVER_BLOG_INVALID_INPUT");
  const signal = AbortSignal.timeout(TIMEOUT_MS);
  let xml: string;
  try {
    const response = await fetchFeed(
      `https://rss.blog.naver.com/${blogId}.xml`,
      {
        redirect: "manual",
        signal,
      },
    );
    if (!response.ok) {
      void response.body?.cancel().catch(() => {});
      if (response.status === 404 || response.status === 410)
        throw new ToolError("NAVER_BLOG_RSS_NOT_FOUND");
      throw new ToolError("NAVER_BLOG_UNAVAILABLE");
    }
    xml = await readFeed(response);
  } catch (error) {
    if (
      signal.aborted ||
      (error instanceof Error && error.name === "TimeoutError")
    )
      throw new ToolError("NAVER_BLOG_RSS_TIMEOUT");
    throw error;
  }
  return { posts: parseFeed(xml, blogId).slice(0, count) };
}

export function registerPublicPosts(
  server: McpServer,
  env: Env,
  fetchFeed: PublicPostsFetch,
) {
  server.registerTool(
    "list_public_posts",
    {
      description: manifest.tools.list_public_posts.description,
      inputSchema: z.strictObject({
        count: z
          .number()
          .int()
          .min(1)
          .max(PUBLIC_POSTS_MAX)
          .default(PUBLIC_POSTS_MAX),
      }),
      annotations: { readOnlyHint: true },
    },
    ({ count }) =>
      guard("list_public_posts", () => listPublicPosts(env, count, fetchFeed)),
  );
}
