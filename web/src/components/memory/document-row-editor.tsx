"use client";

import { useEffect, useState } from "react";
import { openDocument, type MemoryDocumentDetail } from "@/lib/memory-document";
import { DocumentEditor } from "./document-editor";

/**
 * 목록의 문서 줄을 고칠 때 문서를 열어 편집기를 보인다.
 *
 * <p>보내는 판 번호는 목록의 값이 아니라 문서를 연 때의 값이다. 목록이 다시 읽혀도 본문과 판이 어긋나지 않는다.
 */
export function DocumentRowEditor({
  id,
  onCancel,
  onSaved,
}: {
  id: number;
  onCancel(): void;
  onSaved(): Promise<void>;
}) {
  const [opened, setOpened] = useState<MemoryDocumentDetail | null>(null);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let current = true;
    void openDocument(id).then((result) => {
      if (!current) return;
      if (result.ok) setOpened(result.data);
      else setError(result.message);
    });
    return () => {
      current = false;
    };
  }, [id]);

  if (error)
    return (
      <p role="alert" className="mt-2 text-sm text-destructive">
        {error}
      </p>
    );
  if (opened === null)
    return <p className="mt-3 text-sm text-muted-foreground">여는 중이에요</p>;
  return (
    <DocumentEditor opened={opened} onCancel={onCancel} onSaved={onSaved} />
  );
}
