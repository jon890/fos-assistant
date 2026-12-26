[한국어](README.md) | English

# fos-assistant

fos-assistant is a self-hosted AI assistant for families and small groups. Each person manages their own agents and memories and uses a single conversation with their default assistant to ask questions or hand off work. The assistant can delegate tasks to specialist agents. [Product overview](docs/prd.md)

## What you can do

- **Chat** with your default assistant and follow its tool calls and work handed off to other agents. [Chat](docs/features/chat/chat/README.md)
- **To-dos** shows what the assistant has brought to your attention and what needs your input. [Notifications and to-dos](docs/features/proactive/attention/README.md)
- **Connections** lets you link external service accounts and choose which agents can use each connection. Available plugins include Gmail, Google Calendar, GitHub, and Toss Securities. [Plugin connections](docs/features/connectors/connector/README.md)
- **Settings** lets you manage agents and memories and read past conversations in the archive. [Feature documentation](docs/features/README.md)

## Working in the browser

The assistant uses general-purpose browser tools to read and interact with websites. It consults shared recipes and site-specific playbooks in its task knowledge to decide what to do next. [Browser playbook](docs/features/browser/browser-playbook/README.md), [Task knowledge](docs/features/memory/task-knowledge/README.md)

When a step needs your input, such as signing in or authenticating a payment, the assistant shows a card in the conversation. You can take over the browser, complete the step, and hand it back so the assistant can continue. [Browser handoff](docs/features/browser/handoff-screen/README.md)

The final choice card in the purchase flow is where you choose the product, options, and other order details. The card and server handling are implemented. Routing purchase requests from regular chat into this flow is still pending. [Purchase flow and implementation status](docs/features/connectors/purchase-flow/README.md)

## Architecture

| Directory | Responsibility |
| --- | --- |
| `web/` | Provides the chat and management screens in Next.js. |
| `backend/` | Runs the Spring Boot Control Plane, which manages user permissions, runs, approvals, and access to memory. |
| `hermes/` | Contains plugins and profile templates for Hermes Agent, the runtime. |
| `connectors/` | Contains plugins that connect to external services. |

The Control Plane starts runs using the Hermes profile bound to the requester. Hermes Agent uses the model and tools to carry out the work. [Code architecture](docs/code-architecture.md)

## Local verification

Follow the [local verification guide](infra/local/README.md) to run the real Control Plane and Hermes Agent with model calls. For browser flows, use Chromium against the actual website.

Before pushing changes, run the lightweight checks with `node scripts/dev/check-local.ts --fast` from the repository root. After pushing, open the PR as ready for review so the full CI and the review run together. Open it as a draft only when it needs real-world verification before merging. The full CI runs the backend and Hermes tests, so you do not need to run them locally first. See [AGENTS.md](AGENTS.md) for development rules and where to start reading, and the [plugin contribution guide](connectors/README.md) for adding an external service plugin.

## License

[Apache License 2.0](LICENSE)
