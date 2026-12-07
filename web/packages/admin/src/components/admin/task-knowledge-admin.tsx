"use client";

import { useState } from "react";
import {
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
} from "@fos/shared/components/ui/tabs.tsx";
import { PlaybookEditor } from "./playbook-editor.tsx";
import { TaskProposalList } from "./task-proposal-list.tsx";

export function TaskKnowledgeAdmin() {
  const [refresh, setRefresh] = useState(0);
  const [proposalRefresh, setProposalRefresh] = useState(0);
  return (
    <Tabs defaultValue="files">
      <TabsList aria-label="공용 작업 지식 관리">
        <TabsTrigger value="files">공용 파일</TabsTrigger>
        <TabsTrigger value="proposals">공용 제안</TabsTrigger>
      </TabsList>
      <TabsContent value="files" forceMount>
        <PlaybookEditor refresh={refresh} proposalRefresh={proposalRefresh} />
      </TabsContent>
      <TabsContent value="proposals" forceMount>
        <TaskProposalList
          onApplied={() => setRefresh((value) => value + 1)}
          onClosed={() => setProposalRefresh((value) => value + 1)}
        />
      </TabsContent>
    </Tabs>
  );
}
