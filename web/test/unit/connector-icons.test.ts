import assert from "node:assert/strict";
import test from "node:test";
import { safeConnectorIcons } from "../../src/lib/connector-icons.ts";

const ICON = "data:image/svg+xml;base64,PHN2Zy8+";

test("플러그인 아이콘 응답은 모양이 맞는 줄만 남기고, data URL 이 아닌 아이콘은 비운다", () => {
  assert.deepEqual(
    safeConnectorIcons([
      { id: "gmail", title: "메일", icon: ICON },
      { id: "notes", title: "메모", icon: "https://evil.example.test/a.svg" },
      { id: "../admin", title: "틀린 id", icon: ICON },
      { id: "no-title", icon: null },
      "글",
      null,
    ]),
    [
      { id: "gmail", title: "메일", icon: ICON },
      { id: "notes", title: "메모", icon: null },
      { id: "no-title", title: "no-title", icon: null },
    ],
  );
  assert.deepEqual(safeConnectorIcons({ id: "gmail" }), []);
});
