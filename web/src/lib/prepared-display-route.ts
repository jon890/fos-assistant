import type { PreparedDisplay } from "@/lib/prepared-display";

function fields(value: unknown): Record<string, unknown> {
  if (value === null || typeof value !== "object" || Array.isArray(value)) {
    throw new Error();
  }
  return value as Record<string, unknown>;
}

function text(value: unknown, maximum: number) {
  if (
    typeof value !== "string" ||
    !value.length ||
    value.length > maximum ||
    /[\p{Cc}\p{Cf}]/u.test(value)
  ) {
    throw new Error();
  }
  return value;
}

function entries(value: unknown, maximum: number) {
  if (!Array.isArray(value) || value.length > maximum) throw new Error();
  return value.map(fields);
}

export function safePreparedDisplay(value: unknown): PreparedDisplay {
  try {
    const item = fields(value);
    if (item.available !== true) throw new Error();
    const scope = entries(item.scope, 8).map(({ label, value }) => ({
      label: text(label, 128),
      value: text(value, 128),
    }));
    if (!scope.length) throw new Error();
    return {
      available: true,
      scope,
      title: text(item.title, 40),
      rows: entries(item.rows, 16).map(({ label, value }) => ({
        label: text(label, 30),
        value: text(value, 100),
      })),
      notices: entries(item.notices, 4).map(({ tone, text: message }) => {
        if (tone !== "warning" && tone !== "info") throw new Error();
        return { tone, text: text(message, 200) };
      }),
    };
  } catch {
    return { available: false, scope: [], title: null, rows: [], notices: [] };
  }
}
