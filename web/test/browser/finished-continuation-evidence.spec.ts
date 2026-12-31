import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import { clearPrimary, isolatedUser, usePrimary } from "./helpers.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET } from "./settings.ts";

type Message = { id: number; role: string; executionId: number | null };
type Seed = { publicId: string; questionId: number | null; continuationOrigins: string[] };

test("로그인 후속 실행의 완료 기록은 원 질문으로 묶이고 별도 질문은 분리된다 @both", async ({ page, context }, testInfo) => {
  test.setTimeout(90_000);
  const user = isolatedUser(testInfo, "finished-continuation");
  await setSession(context, user);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const agent = await page.request.post("/api/agents", { data: { name: "완료 기록 검사 비서" } });
  expect(agent.status(), await agent.text()).toBe(201);
  const { code } = await agent.json() as { code: string };
  await usePrimary(user.email, code);
  try {
    const token = await new SignJWT({ name: user.name })
      .setProtectedHeader({ alg: "HS256" })
      .setSubject(user.email)
      .setIssuedAt()
      .setExpirationTime("10m")
      .sign(new TextEncoder().encode(JWT_SECRET));
    const text = "검사용 청구서 확인해 줘";
    const first = await page.request.post("/api/chat", { data: { text, agentCode: code } });
    expect(first.ok(), await first.text()).toBeTruthy();
    const { conversationId, executionId: original } = await first.json() as { conversationId: string; executionId: number };
    const support = `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/chat/conversations/${conversationId}`;
    const headers = { Authorization: `Bearer ${token}` };
    async function seed(id: number, result: "FAILED" | "DONE"): Promise<Seed> {
      const response = await page.request.post(`${support}/synthetic-work-log`, { headers, data: { executionId: id, result } });
      expect(response.ok(), await response.text()).toBeTruthy();
      return await response.json();
    }
    async function messages(): Promise<Message[]> {
      const response = await page.request.get(`/api/chat/conversations/${conversationId}/messages/page`);
      expect(response.ok(), await response.text()).toBeTruthy();
      return (await response.json()).messages;
    }
    await expect.poll(async () => (await messages()).filter(m => m.role === "ASSISTANT").length, { timeout: 20_000 }).toBe(1);
    const a = await seed(original, "FAILED");
    expect(a.questionId).not.toBeNull();
    expect(a.continuationOrigins).toEqual([]);
    const resumed = await page.request.post(`${support}/continuations`, {
      headers, data: { text: "로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.", originExecutionId: original }
    });
    expect(resumed.status(), await resumed.text()).toBe(202);
    await expect.poll(async () => (await messages()).filter(m => m.role === "ASSISTANT").length, { timeout: 20_000 }).toBe(2);
    const continued = (await messages()).filter(m => m.role === "ASSISTANT").find(m => m.executionId !== original)?.executionId;
    expect(continued).toBeTruthy();
    const b = await seed(continued!, "DONE");
    expect(b.continuationOrigins).toEqual([String(original)]);
    expect(b.questionId).toBeNull();
    expect((await messages()).filter(m => m.role === "USER")).toHaveLength(1);
    const separate = await page.request.post("/api/chat", { data: { conversationId, text } });
    expect(separate.ok(), await separate.text()).toBeTruthy();
    const { executionId: independent } = await separate.json();
    await expect.poll(async () => (await messages()).filter(m => m.role === "ASSISTANT").length, { timeout: 20_000 }).toBe(3);
    const c = await seed(independent, "DONE");
    expect(c.questionId).not.toBeNull();
    expect(c.questionId).not.toEqual(a.questionId);
    expect(c.continuationOrigins).toEqual([]);
    const read = await page.request.get("/api/finished-work");
    expect(read.ok(), await read.text()).toBeTruthy();
    const { items } = await read.json();
    const rows = items.filter((item: { kind: string }) => item.kind === "AGENT");
    expect(rows).toHaveLength(2);
    const grouped = rows.find((item: { key: string }) => item.key === `logs:${a.publicId}`);
    const other = rows.find((item: { key: string }) => item.key === `log:${c.publicId}`);
    expect(grouped?.detail.ask).toBe(text);
    expect(grouped?.chat.executionId).toBe(continued);
    expect(grouped?.detail.lines.map((line: { state: string }) => line.state)).toEqual(["FAILED", "DONE"]);
    expect(other?.detail.ask).toBe(text);
    expect(other?.detail.lines).toHaveLength(1);
    await testInfo.attach("settled-source-and-live-response.json", {
      body: JSON.stringify({ original, continued, independent, a, b, c, rows }, null, 2),
      contentType: "application/json",
    });
    // No page.route for /api/finished-work. The actual page consumes the same live endpoint.
    await page.goto("/todo");
    const cards = page.getByTestId("todo-finished").locator('[data-testid="finished-row"][data-kind="AGENT"]');
    await expect(cards).toHaveCount(2);
    const groupedCard = cards.filter({ has: page.getByTestId("finished-state").filter({ hasText: "실패" }) });
    await expect(groupedCard).toHaveCount(1);
    await expect(groupedCard).toContainText(text);
    await expect(groupedCard.getByTestId("finished-lines")).toHaveCount(0);
    await groupedCard.getByRole("button").click();
    const lines = groupedCard.getByTestId("finished-lines").getByRole("listitem");
    await expect(lines).toHaveCount(2);
    await expect(lines.nth(0)).toHaveText(/fixture\.example.* · 실패했어요$/);
    await expect(lines.nth(1)).toHaveText(/fixture\.example.* · 했어요$/);
    await expect(groupedCard.getByRole("link", { name: "작업 기록 보기" })).toHaveAttribute("href", "/settings/work-log");
    await testInfo.attach("grouped-card.png", { body: await page.screenshot(), contentType: "image/png" });
    await groupedCard.getByRole("link", { name: "작업 기록 보기" }).click();
    await expect(page).toHaveURL(/\/settings\/work-log$/);
    await expect(page.getByRole("main").getByRole("article").filter({ hasText: "fixture.example" })).toHaveCount(3);
    await testInfo.attach("raw-audit-rows.png", { body: await page.screenshot(), contentType: "image/png" });
  } finally {
    await clearPrimary(user.email);
    expect((await page.request.delete(`/api/agents/${code}`)).status()).toBe(204);
  }
});
