#!/usr/bin/env node
// 기존 작업 지시서의 명령은 새 로컬 스택 진입점으로 넘긴다.
import { runLocalStack } from "../../infra/local/local-stack.ts";

if (import.meta.main) runLocalStack();
