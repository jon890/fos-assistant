"use client";

import { useState } from "react";
import { describeError } from "@/components/error-message";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { AgentAccessSection } from "./agent-access-section";
import { AgentAdminSection } from "./agent-admin-section";
import { AgentConnectionsSection } from "./agent-connections-section";
import { AgentMemorySection } from "./agent-memory-section";
import { AgentProactiveCheckSection } from "./agent-proactive-check-section";
import { AgentEventWatchSection } from "./agent-event-watch-section";
import { AgentProactiveScheduleSection } from "./agent-proactive-schedule-section";
import { AgentSkillsSection } from "./agent-skills-section";
import { AgentToolsSection } from "./agent-tools-section";
import { PersonaEditor } from "./persona-editor";
import {
  AgentIntroductionSection,
  type AgentIntroductionValue,
} from "./agent-introduction-section";
import {
  CONNECTOR_REMOVED_NOTICE,
  GROUP_VISIBILITY,
  HERMES_RUNTIME,
  runtimeLabel,
  type AdminAgent,
  type AgentToolsView,
  type PersonaView,
} from "@/lib/agent";
import { fetchPersona } from "@/lib/agent-api";
import type { AgentConnectionsList } from "@/lib/agent-connection";
import type { ProactiveCheckStatus } from "@/lib/proactive-check";
import { PAGE_HEADS } from "@/lib/page-head";
import type { SkillListView } from "@/lib/skill";

/** 서버가 읽어 온 값이거나, 읽지 못했을 때 화면에 보일 안내다. */
export type Loaded<T> = { ok: true; data: T } | { ok: false; message: string };

type Props = {
  code: string;
  name: string;
  /** 요청자가 읽을 수 없는 성격이면 null 이다. 관리자가 다른 사람의 비공개 에이전트를 열 때다. */
  initialPersona: PersonaView | null;
  /** 도구 절을 그리지 않으면 null 이다. */
  tools: Loaded<{ initialTools: AgentToolsView; admin: boolean }> | null;
  /** 스킬 절을 그리지 않으면 null 이다. 관리자가 다른 사람의 비공개 에이전트를 열 때다. */
  skills: Loaded<SkillListView> | null;
  /** 먼저 살펴보기 절을 그리지 않으면 null 이다. 관리자가 읽지 못하는 다른 사람의 비공개 에이전트다. */
  proactiveCheck: Loaded<ProactiveCheckStatus> | null;
  /** 「이 에이전트가 쓰는 연결」 절을 그리지 않으면 null 이다. 주인에게만 그린다. */
  connections?: Loaded<AgentConnectionsList> | null;
  initialVisibility: AdminAgent["visibility"] | undefined;
  adminAgent?: AdminAgent;
  /** 요청자가 이 에이전트의 공개 범위를 바꾸고 지울 수 있으면 참이다. 「공개와 삭제」 절을 그릴지 정한다. */
  canManageAccess: boolean;
  /** 이 에이전트가 요청자의 기본 비서이면 참이다. 「공개와 삭제」 절이 지우기 단추를 감춘다. */
  primary?: boolean;
  adminError: string | null;
  /** 에이전트를 지운 뒤 돌아갈 목록 주소다. 일반 화면의 뒤로 가기도 여기로 간다. */
  listHref: string;
  /** 관리자 영역에서 그리면 참이다. 관리자 영역은 화면 머리 틀을 쓰지 않고 지금 폭으로 감싼다. */
  admin: boolean;
  /** 「소개」 절의 처음 값이다. 목록에서 찾지 못하면 없고 절을 그리지 않는다. */
  introduction?: AgentIntroductionValue;
  /** 붙은 플러그인이 모두 없어져 이 에이전트를 쓸 수 없으면 참이다. 맨 위에 안내를 보인다. */
  connectorRemoved?: boolean;
};

type ErrorPayload = { code: string; message: string };

async function readPersona(code: string): Promise<Loaded<PersonaView>> {
  try {
    const response = await fetchPersona(code);
    if (response.ok)
      return { ok: true, data: (await response.json()) as PersonaView };
    const payload = (await response.json()) as ErrorPayload;
    return { ok: false, message: describeError(payload.code, payload.message) };
  } catch {
    return {
      ok: false,
      message: describeError("HERMES_UNAVAILABLE", "불러오지 못했어요."),
    };
  }
}

/**
 * 에이전트 상세 화면에서 공개 범위에 따라 달라지는 절을 한곳에서 그린다.
 *
 * <p>「공개와 삭제」 절이 공개 범위를 바꾸면 그 응답으로 이웃 절을 곧바로 바꾼다. 다른 사람의 비공개 에이전트를 그룹에
 * 공개하면 성격을 여기서 다시 읽는다. 전에는 `router.refresh()` 로 서버가 다시 그리게 했는데,
 * 빌드한 서버에서 refresh 에 대한 서버 응답이 맞게 나와도 화면에 반영되지 않은 채 옛 안내가 남는 일이
 * 있었다(Next 16.0.10). refresh 에 기대지 않고 이 화면이 가진 상태로 바꾼다.
 */
export function AgentDetailBody({
  code,
  name: initialName,
  initialPersona,
  tools,
  skills,
  proactiveCheck,
  connections = null,
  initialVisibility,
  adminAgent,
  canManageAccess,
  primary = false,
  adminError,
  listHref,
  admin,
  introduction,
  connectorRemoved = false,
}: Props) {
  const [visibility, setVisibility] = useState(initialVisibility);
  // 「소개」 절에서 이름을 바꾸면 제목도 함께 바꾼다.
  const [name, setName] = useState(initialName);
  // 도구 절과 연결 절이 서로의 위험을 알린다. 도구 절이 켜진 도구를, 연결 절이 붙은 연결이 있는지를 알려 준다.
  const [toolState, setToolState] = useState<AgentToolsView | null>(
    tools?.ok ? tools.data.initialTools : null,
  );
  const [hasConnections, setHasConnections] = useState(
    connections?.ok === true &&
      connections.data.connections.some((item) => item.bound),
  );
  const [persona, setPersona] = useState<Loaded<PersonaView> | null>(
    initialPersona ? { ok: true, data: initialPersona } : null,
  );
  // 관리 절에서 런타임을 바꾸면 아래 안내도 함께 바꾼다. 관리자 응답에만 있는 값이라 일반 화면에는 없다
  const [runtime, setRuntime] = useState(adminAgent?.runtime);

  async function changeVisibility(next: AdminAgent["visibility"]) {
    setVisibility(next);
    // 그룹에 공개하면 관리자도 성격을 읽을 수 있다. 비공개로 되돌리면 요청자가 주인이 되므로 그대로 읽힌다.
    if (persona !== null || next !== GROUP_VISIBILITY) return;
    setPersona(await readPersona(code));
  }

  const adminNotice =
    persona !== null && adminError ? (
      <Notice variant="error" role="alert" className="mb-8">
        관리 정보를 불러오지 못했어요. {adminError}
      </Notice>
    ) : null;
  // 절 부품은 폭을 갖지 않는다. 폭과 제목은 아래에서 영역에 맞게 감싼다.
  const sections = (
    <>
      {runtime !== undefined && runtime !== HERMES_RUNTIME ? (
        <Notice variant="warning" className="mb-8" data-testid="hermes-only">
          이 에이전트는 {runtimeLabel(runtime)} 에서 돌아요. 성격, 연결, 도구,
          스킬은 Hermes 에서만 쓰여 지금은 실행에 들어가지 않아요. 런타임을
          Hermes 로 되돌리면 다시 쓰여요.
        </Notice>
      ) : null}
      {connectorRemoved ? (
        <Notice variant="warning" className="mb-8">
          {CONNECTOR_REMOVED_NOTICE}. 지난 대화는 그대로 볼 수 있어요.
          {canManageAccess && !primary
            ? " 필요 없으면 아래 「공개와 삭제」 에서 지워 주세요."
            : null}
        </Notice>
      ) : null}
      {persona === null ? (
        <Notice variant="info">
          이 에이전트의 성격은 주인만 볼 수 있어요.
        </Notice>
      ) : (
        <>
          {admin ? null : adminNotice}
          {persona.ok ? (
            <PersonaEditor
              code={code}
              name={name}
              initialPersona={persona.data}
            />
          ) : (
            <Notice variant="error" role="alert">
              {persona.message}
            </Notice>
          )}
        </>
      )}
      {introduction ? (
        <AgentIntroductionSection
          code={code}
          initial={introduction}
          editable={canManageAccess}
          onSaved={setName}
        />
      ) : null}
      {connections === null ? null : connections.ok ? (
        <AgentConnectionsSection
          code={code}
          initialConnections={connections.data.connections}
          initialBlockedReason={connections.data.blockedReason}
          visibility={visibility}
          toolState={toolState}
          onBoundChange={setHasConnections}
        />
      ) : (
        <section
          aria-label="이 에이전트가 쓰는 연결"
          className="mt-8 rounded-md border border-border p-4"
        >
          <h2 className="font-semibold">이 에이전트가 쓰는 연결</h2>
          <Notice variant="error" role="alert" className="mt-3">
            {connections.message}
          </Notice>
        </section>
      )}
      {tools === null ? null : tools.ok ? (
        <AgentToolsSection
          code={code}
          initialTools={tools.data.initialTools}
          admin={tools.data.admin}
          visibility={visibility}
          hasConnections={hasConnections}
          onToolsChange={setToolState}
        />
      ) : (
        <section
          aria-label="도구"
          className="mt-8 rounded-md border border-border p-4"
        >
          <h2 className="font-semibold">도구</h2>
          <Notice variant="error" role="alert" className="mt-3">
            {tools.message}
          </Notice>
        </section>
      )}
      {skills === null ? null : skills.ok ? (
        <AgentSkillsSection code={code} initialSkills={skills.data} />
      ) : (
        <section
          aria-label="스킬"
          className="mt-8 rounded-md border border-border p-4"
        >
          <h2 className="font-semibold">스킬</h2>
          <Notice variant="error" role="alert" className="mt-3">
            {skills.message}
          </Notice>
        </section>
      )}
      {proactiveCheck === null ? null : proactiveCheck.ok ? (
        <AgentProactiveCheckSection
          code={code}
          initialStatus={proactiveCheck.data}
        />
      ) : (
        <section
          aria-label="먼저 살펴보기"
          className="mt-8 rounded-md border border-border p-4"
        >
          <h2 className="font-semibold">먼저 살펴보기</h2>
          <Notice variant="error" role="alert" className="mt-3">
            {proactiveCheck.message}
          </Notice>
          <AgentProactiveScheduleSection code={code} />
          <AgentEventWatchSection code={code} />
        </section>
      )}
      {adminAgent ? <AgentMemorySection code={code} /> : null}
      {adminAgent && visibility ? (
        <AgentAdminSection
          initialAgent={adminAgent}
          visibility={visibility}
          onRuntimeChange={setRuntime}
        />
      ) : null}
      {canManageAccess && visibility ? (
        <AgentAccessSection
          code={code}
          name={name}
          visibility={visibility}
          primary={primary}
          listHref={listHref}
          onVisibilityChange={(next) => void changeVisibility(next)}
        />
      ) : null}
    </>
  );

  if (admin)
    return (
      <div className="mx-auto w-full max-w-2xl">
        {/* 관리자 영역은 전처럼 관리 정보 오류가 제목 위다. */}
        {adminNotice}
        <h1
          className={`text-xl font-semibold ${persona?.ok ? "mb-2" : "mb-4"}`}
        >
          {name}
        </h1>
        {sections}
      </div>
    );
  return (
    <PageFrame
      title={name}
      back={{ href: listHref, label: PAGE_HEADS.agents.title }}
    >
      {sections}
    </PageFrame>
  );
}
