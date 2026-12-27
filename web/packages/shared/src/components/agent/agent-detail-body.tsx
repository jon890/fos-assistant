"use client";

import { useState, type ReactNode } from "react";
import { Notice } from "../ui/notice.tsx";
import { PageFrame } from "../ui/page-frame.tsx";
import { AgentConnectionsSection } from "./agent-connections-section";
import { AgentDeleteSection } from "./agent-delete-section";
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
  type AgentToolsView,
  type PersonaView,
} from "../../lib/agent.ts";
import type { AgentConnectionsList } from "../../lib/agent-connection.ts";
import type { ProactiveCheckStatus } from "../../lib/proactive-check.ts";
import { PAGE_HEADS } from "../../lib/page-head.ts";
import type { SkillListView } from "../../lib/skill.ts";

/** 서버가 읽어 온 값이거나, 읽지 못했을 때 화면에 보일 안내다. */
export type Loaded<T> = { ok: true; data: T } | { ok: false; message: string };

export type AgentDetailProps = {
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
  /** 요청자가 이 에이전트를 관리할 수 있으면 참이다. 「지우기」 절을 그릴지와 소개를 고칠 수 있는지 정한다. */
  canManage: boolean;
  /** 이 에이전트가 요청자의 기본 비서이면 참이다. 「지우기」 절이 단추를 감춘다. */
  primary?: boolean;
  /** 비서 모습으로 그린다. 요청자의 기본 비서이거나 관리자가 연 다른 사용자의 비서다. 소개 절이 고르기를 숨긴다. */
  assistant?: boolean;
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

/** 에이전트 상세 화면의 절을 한곳에서 그린다. 일반 화면과 관리자 영역이 함께 쓴다. */
export function AgentDetailBody({
  code,
  name: initialName,
  initialPersona,
  tools,
  skills,
  proactiveCheck,
  connections = null,
  extraSections,
  canManage,
  primary = false,
  assistant = false,
  adminError,
  listHref,
  admin,
  introduction,
  connectorRemoved = false,
}: AgentDetailProps & {
  /** 「지우기」 절 바로 위에 그릴 절이다. 관리자 영역이 관리 절을 넘긴다. */
  extraSections?: ReactNode;
}) {
  // 「소개」 절에서 이름을 바꾸면 제목도 함께 바꾼다.
  const [name, setName] = useState(initialName);
  // 연결 절이 켜진 도구에 따른 위험을 알린다. 도구 절이 켜진 도구를 알려 준다.
  const [toolState, setToolState] = useState<AgentToolsView | null>(
    tools?.ok ? tools.data.initialTools : null,
  );
  const adminNotice =
    initialPersona !== null && adminError ? (
      <Notice variant="error" role="alert" className="mb-8">
        관리 정보를 불러오지 못했어요. {adminError}
      </Notice>
    ) : null;
  // 절 부품은 폭을 갖지 않는다. 폭과 제목은 아래에서 영역에 맞게 감싼다.
  const sections = (
    <>
      {connectorRemoved ? (
        <Notice variant="warning" className="mb-8">
          {CONNECTOR_REMOVED_NOTICE}.
          {canManage && !primary
            ? " 필요 없으면 아래 「지우기」 에서 지워 주세요."
            : null}
        </Notice>
      ) : null}
      {initialPersona === null ? (
        <Notice variant="info">
          이 에이전트의 성격은 주인만 볼 수 있어요.
        </Notice>
      ) : (
        <>
          {admin ? null : adminNotice}
          <PersonaEditor
            code={code}
            name={name}
            initialPersona={initialPersona}
          />
        </>
      )}
      {introduction ? (
        <AgentIntroductionSection
          code={code}
          initial={introduction}
          editable={canManage}
          primary={primary}
          assistant={assistant}
          onSaved={setName}
        />
      ) : null}
      {connections === null ? null : connections.ok ? (
        <AgentConnectionsSection
          code={code}
          initialConnections={connections.data.connections}
          blockedReason={connections.data.blockedReason}
          toolState={toolState}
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
      {extraSections}
      {canManage ? (
        <AgentDeleteSection
          code={code}
          name={name}
          primary={primary}
          listHref={listHref}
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
          className={`text-xl font-semibold ${initialPersona ? "mb-2" : "mb-4"}`}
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
