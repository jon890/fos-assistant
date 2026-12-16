# fos-assistant

English | [한국어](README.ko.md)

A personal AI assistant that belongs to the person using it, not to a model vendor or to any one product.
It is a self-hosted Control Plane and web app on top of [Hermes Agent](https://github.com/NousResearch/hermes-agent) by Nous Research, where you connect general-purpose plugins and your own agents into an agentic workflow of your own, backed by a memory that only keeps what you said, wrote, or accepted yourself.
Agents can look ahead and make suggestions before you ask, but how far they may act is decided by Control Plane rules, not by the model.
People who share a purpose, a family for example, use it together as a group, each with their own agents.

The product name is not final. For now it is called `fos-assistant`.

## A quick tour

The screens are in Korean, the only UI language for now.
Everything shown is made-up demo data: the pictures are taken by a script against the same local stack the browser tests use, never from a real deployment.
**Talk to your assistant.** There is one conversation, with your default assistant. A side bar on wide screens and a bottom tab bar on phones move between five places: conversation, to-dos, tasks to hand off, connections, and settings. Type or tap a suggested question, and pick a model tier from Instant to Pro.

![First conversation screen with the four places in the side bar, the five tiers from Instant to Pro opened above the composer, and four suggested questions](docs/images/tour-01-conversation.png)

**Watch the work.** While an answer is being made, each tool call and each helper agent gets a line of its own.

![A running answer with one line per step: memory read, web search, two helper agents, and a web page being read](docs/images/tour-02-working.png)

**Approve before anything is written.** A plugin call that writes to an outside service waits on a card that shows exactly what will be sent. The card sits in the delegated work tab of the side panel.

![Approval card for a plugin write in the side panel's delegated work tab, showing the title and body of the note with approve and reject buttons](docs/images/tour-04-approval.png)

**See what is remembered.** The assistant saves what is worth reusing right away and shows where it learned it. You can edit or undo it under the answer, and secrets such as card numbers are never stored. Once a day finished tasks and past deadlines are archived, and you can bring any of them back.

![Memory screen inside settings with personal and group memories under what it knows, and an archived moving plan below](docs/images/tour-05-memory.png)

<details>
<summary>More screens: phone, run tree, documents, agent settings, external service connections, tasks to hand off, usage and cost</summary>

**Phone.** On a phone the four places sit in a bottom tab bar.

![Phone conversation screen with a question about a weekend outing and the assistant's answer, above the bottom tab bar](docs/images/tour-09-phone.png)

**Run tree.** Open a finished answer to see what it did, step by step, in a side panel.

![Finished answer with a table, and a side panel listing the run's tool calls and helper agents](docs/images/tour-03-run-tree.png)

**Documents and collections.** Longer notes live in collections. Every document is encrypted at rest.

![Memory screen listing two documents from the health and home collections together with memories](docs/images/tour-08-documents.png)

**Agent settings.** Write the agent's persona and introduction.

![Agent detail screen with a persona text area and, below it, an introduction section with the name and a one-line introduction](docs/images/tour-06-agent.png)

**External service connections.** Connect an account of a service you use, one plugin at a time.

![Connections screen with two available services, notes and family calendar, each with a connect button](docs/images/tour-10-connections.png)

**Tasks to hand off.** See what you can hand off right now as cards, open one to see the steps the assistant will take, and start it to hand it over.

![Tasks to hand off screen with cards by category, such as a weekly weather summary, a dinner menu, and a weekend outing plan](docs/images/tour-11-use-cases.png)

**Usage and cost.** An administrator sees runs per agent, with subscription runs converted to API prices.

![Usage screen with monthly totals and a per-agent table of runs, converted cost, and tokens](docs/images/tour-07-usage.png)

</details>

The script that takes the pictures is `web/test/screenshots/tour.shots.ts` (`pnpm screenshots` in `web/`).
The scheduled tasks screen is not in this tour yet.

## Why this exists

We want any individual to be free to have an assistant of their own, without depending on a particular model or product.
To get there, the goal is to let you connect general-purpose plugins into an agentic workflow that is yours.

- **Independent of the model.** A conversation picks a tier (Instant, Medium, High, Extra High, or Pro), and the Control Plane database holds the policy that maps a tier to an actual model. The runtime is separate too: Hermes Agent runs the agents, and this repository decides who may use what, provides the web UI, and records what was used.
- **Independent of any product.** A plugin is declared by its `assistant.json`, and the Control Plane only has the generic flow. Service-specific behavior lives in the plugin. The Control Plane gets remote server addresses from the dashboard catalog. Add a plugin by declaring its `assistant.json` and listing it in the Hermes dashboard ([ADR-20261204 / connector-generic-connection](backend/docs/adr/ADR-20261204-connector-generic-connection.md)).
- **Yours.** You decide which tools and memory an agent has and which tier a conversation uses.
- **It is the source of truth for long-term knowledge about you.** Agents read only the collections they are allowed to, and the title and body of every entry are encrypted at rest.

General-purpose plugins live in this repository under `connectors/` and are maintained here ([ADR-20261203 / general-purpose-plugins](hermes/docs/adr/ADR-20261203-general-purpose-plugins.md)).
They are:

- **GitHub**: it searches and reads the issues of your repositories, and creates issues, comments and changes labels through the GitHub API instead of driving a browser. It does not create a second open issue with the same title, never closes or deletes issues, and never changes code.
- **Gmail**: it searches and reads your mail and filters without asking, and creates drafts, sends, replies, manages labels and changes filters only after you approve. It moves mail to the trash and restores it only after you approve each time, and never deletes mail permanently or marks it as spam.
- **Naver Blog**: it uses the Naver account you signed in to in your browser and, after you approve, saves a post with your chat photos as a Naver Blog draft. It never publishes.
- **Naver Shopping**: it uses the Naver account you signed in to in your browser to search products, read product details and find your past purchases, and fills the Naver order sheet for one product you approve. It never presses the payment button; you pay yourself, and it then checks that the order went through.
- **Toss Securities**: it reads your own holdings, quotes, buying power, order history and conditional orders, along with sectors, rankings and market indicators. It places or cancels only the regular and conditional orders you approve, one at a time, and never modifies orders. One connection attaches to a single agent that has an execution space.

A plugin for a service that only one household or organization uses, such as the household account book attached today, stays in its own repository.
The Career plugin is the one exception: it is specific to this service, yet it lives here under `connectors/career/`. It reads your GitHub profile README and your Wanted résumé and updates them after you approve, and its skills help you prepare job applications ([`docs/features/connectors/connector/flow.md`](docs/features/connectors/connector/flow.md), [Career ADR index](connectors/career/docs/adr/INDEX.md)).
When a service opens its own MCP server, its repository's plugin is attached as a remote MCP plugin. Financial Workbench works this way: it reads investment decisions and evidence chains, and writes only the trade records and proposals you approve. Attach it to the same agent as Toss Securities to see your holdings next to the reasons you bought them ([ADR-20261026 / remote-mcp-plugin](hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md)).
Growing the set of general-purpose plugins is where the work is headed. It is not done yet.

## How it compares

Other tools do some of this already, and several are far more mature.
The table says what each one is, in its own documentation's words where possible, and what this project does differently.

| Option | What it is | What is different here |
| --- | --- | --- |
| Hosted assistant apps, such as ChatGPT or Claude | Run by the model vendor, with nothing to install. Claude, for example, [saves memory as you chat](<https://support.claude.com/en/articles/11817273-using-claude-s-chat-search-and-memory-to-build-on-previous-context>) and lets you read, edit, and delete it in settings. | It runs on your own server. Which model a tier means is a policy row in your database. The only memory an agent keeps right away is a fact you stated yourself in a conversation. Everything else is used only after a person accepts it. |
| Self-hosted chat UIs, such as [Open WebUI](https://docs.openwebui.com/) or [LibreChat](https://www.librechat.ai/docs) | Open WebUI calls itself "a self-hosted AI platform" with "support for Ollama and OpenAI-compatible APIs". LibreChat is "a self-hosted web application" with agents, MCP, and custom endpoints. | This project does not call model APIs itself. It sits on an agent runtime and adds one isolated Hermes profile per person, collections that decide which agent receives which memory, an approval step for plugin writes, delegation between agents with a run tree, and a ledger that converts usage to API prices. |
| [Hermes Agent](https://hermes-agent.nousresearch.com/docs/) on its own | An autonomous agent you reach from the CLI or a messaging gateway, with its own persistent memory, skills, and subagents. | It adds a web app for a group of people. The profile a run uses comes from the requester's binding. Memory goes through the Control Plane only, and Hermes' built-in memory tool is not given to agents. Every memory entry is encrypted. Plugins follow one generic structure ([ADR-20261204 / connector-generic-connection](backend/docs/adr/ADR-20261204-connector-generic-connection.md)). |

### Who it is for

It fits you if:

- you run your own server and want a family or another small group to share one assistant, each person with their own agents and memory,
- you want to change the model behind a conversation without changing the product you use,
- you want agents and plugins to do recurring work, with a person approving what gets written outside and memory keeping only what a person said or accepted.

It does not fit you yet if:

- you want something that works without installing anything,
- you want a service anyone can sign up for,
- you are not ready to set up and operate Hermes Agent yourself. There is no step-by-step self-hosting guide yet, and the API and schema can still change. See [Status](#status).

## Principles

1. **Yours.** The person owns the agent's tools, memory, and model choice.
2. **Not mixed.** Someone else's memory and credentials never enter your run.
3. **Orchestrated.** Work is split across several agents and merged, rather than queued behind a single one. The agent decides what to split. The Control Plane decides who can see what.
4. **It remembers.** What was learned once is not asked again in the next conversation.

And one more that holds the others together: **it grows by adding people the same way every time.**
Adding a user is a single decision by an administrator, and it must not slow anyone else down or expose anything to them.

## What it does

### Conversations and agents

- **One conversation with your assistant.** On a phone and on a computer alike, you keep one conversation with your default assistant. A tab bar at the bottom of a phone, or a side bar on a wider screen, holds the same five places: the conversation, to-dos, tasks to hand off, connections, and settings. Earlier conversations stay readable in an archive under settings ([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md), [`docs/features/chat/chat/README.md`](docs/features/chat/chat/README.md)).
- **The assistant hands work to specialists.** You always talk to your default assistant. Specialist agents, the ones you build and the ones created when you connect a service, get their work from it. The assistant waits up to a set time for a delegated result and puts it into the same answer; if the work takes longer, the next answer brings the result. Delegated work that takes long or needs you shows up as a card, and a line under the assistant's name counts work in progress and things to check ([`docs/features/chat/assistant-hub/README.md`](docs/features/chat/assistant-hub/README.md), [`docs/features/agent/agent-team/README.md`](docs/features/agent/agent-team/README.md), [`docs/features/chat/mobile-default-chat/README.md`](docs/features/chat/mobile-default-chat/README.md)).
- **Agents you build.** Create an agent from the web UI, write its persona, and choose its tools and skills. Child runs execute with the requester's permissions only, and each person's memory and conversations stay private ([`docs/features/agent/agent-skill/README.md`](docs/features/agent/agent-skill/README.md)).
- **Skills and `/commands`.** Upload skills to an agent. Typing `/` in the composer lists your skills together with those of the specialists the assistant can hand work to ([`docs/features/agent/agent-skill/README.md`](docs/features/agent/agent-skill/README.md)).
- **Model tiers.** Pick Instant, Medium, High, Extra High, or Pro per conversation. Only the tiers an administrator has filled in appear, and the tier you pick becomes your default for the next conversation. There is no way to pick a provider or model directly ([`docs/features/admin/model-usage/README.md`](docs/features/admin/model-usage/README.md)).
- **Use the product by talking.** Ask in plain words for a scheduled task, a memory, a follow-up, or a connection, and the assistant does it or points you to the right screen. Deleting a scheduled task or a memory still waits on an approval card ([`docs/features/agent/service-concepts/README.md`](docs/features/agent/service-concepts/README.md)).
- **Reply to a message.** Pick a message or a picture in the conversation and reply to it, and the assistant answers with that in view ([`docs/features/chat/chat-reference/README.md`](docs/features/chat/chat-reference/README.md)).
- **Photos, pictures, and HTML results.** Attach photos for an agent to read. Ask for a picture and the assistant draws it in the answer, using photos it found on the web as a reference when that helps. Open the HTML pages an agent produces in a side panel; scripts in those pages do not run ([`docs/features/chat/attachment/README.md`](docs/features/chat/attachment/README.md), [`docs/features/chat/generated-image/README.md`](docs/features/chat/generated-image/README.md), [`docs/features/chat/agent-found-image/README.md`](docs/features/chat/agent-found-image/README.md)).
- **Your files.** Files the assistant made for you are kept in "My files", and you can open the files in an agent's working folder ([`docs/features/agent/workspace/README.md`](docs/features/agent/workspace/README.md)).
- **Run tree and cost.** Every run is recorded, including the ones that fail. Open a run to see its tool calls and child runs as a tree. Runs made on a subscription are also shown converted to API prices, so an administrator can compare settings. The price table is refreshed once a day ([`docs/features/agent/execution/README.md`](docs/features/agent/execution/README.md), [ADR-004](backend/docs/adr/ADR-004-구독제에서도-실행-비용을-api-가격으로-환산해-보인다.md), [ADR-20261201 / pricing-sync](backend/docs/adr/ADR-20261201-pricing-sync.md)).

### Plugins and approval

- **Connect once, and a specialist takes it.** A plugin hands an agent the tools of an outside service and widens what that agent can do. Connect your account once on the external service connections screen, by pasting a key or, where the plugin supports it, by signing in with a button. When the connection is ready, a private "<service> specialist" agent is created and the connection is attached to it, so the assistant can hand that service's work to it. You can also ask for a connection in the conversation ([`docs/features/connectors/connector/flow.md`](docs/features/connectors/connector/flow.md), [`docs/features/connectors/connector-oauth/README.md`](docs/features/connectors/connector-oauth/README.md), [`docs/features/connectors/chat-service-connection/README.md`](docs/features/connectors/chat-service-connection/README.md)).
- **Attaching needs no restart.** A newly attached plugin is picked up by runs shortly afterwards, without restarting the shared gateway, so nobody else's conversation is cut off in the meantime ([ADR-20261204 / connector-apply](docs/adr/ADR-20261204-connector-apply.md)).
- **Plugin cards.** The external service connections screen shows each plugin as a card with its icon, an about link, and a summary of its tools. Icons come only from files inside the plugin, and no outside address is fetched ([ADR-20261008 / connector-card](docs/adr/ADR-20261008-connector-card.md), [`docs/prd.md`](docs/prd.md)).
- **Writes wait on an approval card.** A call that writes to an outside service waits on a card that shows exactly what will be sent, and runs only after you approve it, once, with exactly the arguments you approved. A tool that allows a standing grant runs without a card while the grant you gave lasts, and tools that send data out have standing grants closed. Approvals for the same tool are grouped ([`docs/features/connectors/connector-policy/flow.md`](docs/features/connectors/connector-policy/flow.md)).

### Proactive work and follow-ups

- **Morning briefing.** Every day at 07:00 the assistant leaves a short briefing in your default conversation. It is on by default and you can change the time or turn it off in settings. Specialists only read for it, and the model picks what goes in ([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md)).
- **Proactive checks.** Without being asked, an agent looks at your context and makes a suggestion, asks a question, or stays silent. You start a check with a button, or turn on a daily wake-up that runs it at a time you choose. The daily wake-up is off by default. Unless an administrator allows write tools for the agent, a check only reads, and the Control Plane enforces that boundary ([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md)).
- **Event watch.** Turn it on for an attached plugin and the agent looks on its own when something new arrives. The first source is new Gmail mail. It is off by default, and checking for new items does not call a model ([`docs/features/proactive/proactive/README.md`](docs/features/proactive/proactive/README.md), [ADR-20261105 / event-watch](docs/adr/ADR-20261105-event-watch.md)).
- **Scheduled tasks.** Your default assistant runs at a set time with your permissions, in your default conversation. You create and change tasks on the screen or by asking in the conversation. If a run tries to write to an outside service, an approval card and a notification appear ([`docs/features/proactive/schedule/README.md`](docs/features/proactive/schedule/README.md)).
- **Context assembly.** Context gathered from Memory, delegated results, results of approved plugin calls, run state, and follow-ups is assembled into a bundle where every item carries its source, permissions, and freshness ([`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md)).
- **Everything lands in one place.** Results that arrive while you are away, briefings, follow-up proposals, and notices land in your one default conversation, and a follow-ups button opens the side panel. For proactive notices, things shown without being asked, the default is not to notify, and only signals defined from Control Plane records are shown ([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md), [`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md)).
- **Follow-ups.** An agent proposes things you need to do or are waiting on, and only the ones a person accepts are tracked ([`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md)).
- **Tasks to hand off.** The tasks tab lists what you can hand to the assistant now, and below that what you could hand over after connecting a service. Opening a card shows the goal and steps, and starting it sends the goal with numbered steps to the default conversation ([`docs/features/chat/single-chat-ui/README.md`](docs/features/chat/single-chat-ui/README.md)).
- **Web push and a home screen app.** Notifications such as approval requests reach each device you registered as web push, including the app added to a phone's home screen ([`docs/features/proactive/attention/README.md`](docs/features/proactive/attention/README.md), [ADR-20261120 / web-push](docs/adr/ADR-20261120-web-push.md)).

### Memory

- **Kept at once, with its source marked.** The agent keeps only what will be useful again (facts about you, tastes, goals, deadlines, work style) without asking you to approve it, and the answer shows "remembered" with edit and undo. What comes from a conversation that read mail or web pages, or from a run no person sent (such as a delegated task), is kept too but marked with where it came from. IDs, account and card numbers, and passwords are never kept, even on request. Memory is only reference material: it cannot change approvals, the memory areas an agent gets, or sharing ([ADR-20261204 / memory-auto-save](docs/adr/ADR-20261204-memory-auto-save.md), [`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md)).
- **Collections.** Entries belong to collections, and each agent receives only the collections it is allowed to. An admin changes that allowance on the agent page in the admin area. The title and body of every entry are encrypted at rest with the owner's data key. Earlier revisions are kept when an entry is edited or deleted ([ADR-053](backend/docs/adr/ADR-053-에이전트는-허용된-collection-의-memory-만-받는다.md), [ADR-20261103 / memory-encryption](backend/docs/adr/ADR-20261103-memory-encryption.md)).

Some Memory screens, such as editing the collection list and viewing earlier revisions of an entry, are not built yet. The current list is in the "Memory 에서 아직 만들지 않은 것" section of [`docs/features/memory/memory/README.md`](docs/features/memory/memory/README.md).

### Execution spaces and the browser

- **An execution space per user, in docker.** For profiles registered in the operator's policy, the shell, file, and code execution tools run in an execution space in docker. There is one container per profile, and each user gets a separate working directory. Inside it, other users' files, other profiles' secrets, and the Hermes settings are out of reach. The only exception is paths the operator mounts read-only. A profile not registered in the policy cannot use the shell and file tools at all, and the operator can isolate every profile with the `isolate_unlisted` setting ([ADR-086](docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md), [ADR-20261120 / no-local-shell](docs/adr/ADR-20261120-no-local-shell.md), [`hermes/README.md`](hermes/README.md), [`hermes/docs/contract/sandbox.md`](hermes/docs/contract/sandbox.md)).
- **Scripts do the arithmetic.** When a plugin writes the full list for a period as a read-only file in that agent's execution space and returns only the path, totals and statistics are computed by a script instead of being estimated by the model. This needs a plugin that declares file output, a profile registered in an execution space policy that sets an output path, and an agent with the code execution tool on. No plugin in this repository declares file output yet ([ADR-20261008 / connector-output-files](hermes/docs/adr/ADR-20261008-connector-output-files.md)).
- **A browser per user.** The Control Plane manages one browser per user, and the user signs in to services directly on the browser screen the assistant hands over in the conversation. Plugins reach that browser only through the Control Plane's relay. When you turn it on, an agent can read your tabs and fill in forms only on screens you approved. When a task stops at a sign-in or a payment, a card in the conversation hands the screen to you, and the work continues after you finish ([`docs/features/browser/user-browser/README.md`](docs/features/browser/user-browser/README.md), [`docs/features/browser/agent-browser/README.md`](docs/features/browser/agent-browser/README.md), [`docs/features/browser/in-chat-login/README.md`](docs/features/browser/in-chat-login/README.md), [`docs/features/chat/mobile-default-chat/README.md`](docs/features/chat/mobile-default-chat/README.md)).

### Quality and development

- **Quality evaluation.** After a deployment, per-feature checks and question sets run as a dedicated evaluation user, never as a real person. An administrator reads the results and runs a set on demand on the quality screen. A weekly evaluation and reactions to answers come later ([`docs/features/admin/agent-quality/README.md`](docs/features/admin/agent-quality/README.md)).
- **Developer documents in the app.** Signed-in users can read this repository's development documents and roadmap on the developer documents screen ([`docs/features/admin/dev-overview/README.md`](docs/features/admin/dev-overview/README.md)).
- **A runtime boundary (experimental).** The Control Plane calls Hermes through one runtime port, and an ACP runtime can be attached to compare another agent runtime. It is off by default ([`docs/features/platform/runtime-abstraction/README.md`](docs/features/platform/runtime-abstraction/README.md)).
- **Published images.** Each commit on main, except ones that change only documents, publishes the backend, web, and plugin bundle images to GHCR with build provenance ([ADR-20261201 / publish-images](docs/adr/ADR-20261201-publish-images.md)).

The full scope, with how each item is verified, is in [`docs/prd.md`](docs/prd.md).

## What it does not do

- **It does not modify Hermes core.** Only the official extension points are used: profiles, the API server, and plugin hooks.
- **It does not remember right away what you did not say.** The only thing stored at once is a fact you stated yourself in a conversation a person sent. Everything else is used only after a person accepts it. Hermes' built-in memory tool is not given to agents. The Control Plane is the only path to memory.
- **It does not widen what it does on a model's judgment alone.** What it starts on its own is limited to the morning briefing, the daily wake-ups and event watch you turned on, and your scheduled tasks. A plugin write call always goes through an approval card or a standing grant you gave ([ADR-20261101 / proactive-suggestion](docs/adr/ADR-20261101-proactive-suggestion.md), [ADR-20261130 / morning-briefing](docs/adr/ADR-20261130-morning-briefing.md)).
- **It does not store secrets in the database as plain text.** Server secrets are wrapped with a KEK and kept in `server_secret` ([ADR-20261120 / server-secret](docs/adr/ADR-20261120-server-secret.md)). Plugin connection values are wrapped with the connection owner's data key in the database and handed out only to tool calls in that owner's running run ([ADR-20261202 / connector-secrets](docs/adr/ADR-20261202-connector-secrets.md)). Subscription login files stay on the Hermes side. Browser login sessions are not stored in the database either. Separate profiles do not by themselves mean separate AI accounts: an OAuth login can be shared across profiles. How credentials are separated or shared is in the "OAuth credential 은 여기서 빠진다" section of [`hermes/docs/contract/extension-points.md`](hermes/docs/contract/extension-points.md#oauth-credential-은-여기서-빠진다).
- **It is not an open sign-up service.** An administrator adds people to a group.
- **It does not run scripts in agent-made pages.**
- **It does not carry operating procedures.** Deployment and host-specific values belong to whoever runs it.

## Architecture

```mermaid
flowchart LR
    U[User] --> W["Web (web/)"]
    W --> C["Control Plane (backend/)"]
    C --> DB[(Database)]
    C --> A
    C --> G
    subgraph H[Hermes Agent]
        A[API server]
        P[Profile per user]
        G["Hermes plugins and general-purpose plugins (hermes/)"]
    end
    P -. "MCP calls, signed by a plugin" .-> C
    P --> S["Execution space per user (docker)"]
```

| Layer | Responsibility |
| --- | --- |
| Hermes Agent | Agent execution, tool calls, subagents, sessions |
| Control Plane (`backend/`) | Users, agent access, Memory access, model routing, plugin approvals, scheduled tasks and proactive checks, notifications, usage accounting |
| Web (`web/`) | The default conversation, run status, approval cards, connections, Memory review, administration |
| Hermes add-ons (`hermes/`) | The plugins and profile template installed into your Hermes, and the general-purpose plugins |
| Execution space per user | Runs the shell, file, and code execution tools. Profiles outside the operator's policy get no shell or file tools |

The profile a run uses is always taken from the requester's binding.
The request body cannot choose it.

## Status

This is an early-stage project.
One family actually uses it, and that is the only deployment so far.

- The public API and the database schema can still change without notice.
- Some decisions are recorded but not implemented yet. The [ADR index](docs/adr/INDEX.md) marks them.
- What is being worked on now and next is in the 「로드맵」 section of [`docs/prd.md`](docs/prd.md): improving the Naver Shopping purchase agent, answer quality (fresh search with sources, research progress, quality evaluation), the ACP implementation of the runtime boundary, and next, watching and taking over the browser while a task runs.
- There is no step-by-step self-hosting guide yet.

## Getting started

### Requirements

Java, Node.js, pnpm, Bun, and Python versions are pinned in [`.tool-versions`](.tool-versions) at the repository root, and CI reads the same file.
Run `mise install` (or `asdf install`) in the repository root to match them.

| Tool | Version |
| --- | --- |
| Java, Node.js, pnpm, Bun, Python | [`.tool-versions`](.tool-versions). Python runs the Hermes plugin tests and only its major.minor is pinned |
| Hermes Agent | the version in `HERMES_VERSION` of [`hermes/tests/hermes_contract.py`](hermes/tests/hermes_contract.py) |

### See the whole flow without a server

`test/e2e` starts a stand-in for the Hermes Runs API in the same process, so no Hermes installation is needed.
It boots the backend itself, so Java is still required.

```bash
node test/e2e/run.ts
```

It goes from issuing a login token to registering an agent, holding a conversation, and recording usage and cost.
The scenarios live one per file under `test/e2e/scenarios/`.

### Build the Hermes install bundle

`hermes/bundle.sh` builds an install bundle with the plugins and the profile template.

```bash
hermes/bundle.sh --out <directory> --mcp-url <Control Plane MCP URL>
```

[`hermes/README.md`](hermes/README.md) describes the bundle and the values it needs at install time.
Environment variables and the tech stack are in [`docs/self-hosting.md`](docs/self-hosting.md).

## Contributing

Issues and pull requests are welcome in English or Korean.
The internal documents (`docs/`, `AGENTS.md`, commit messages) are written in Korean, so the documents linked from this page are in Korean too.
How this project uses Hermes is described in [`hermes/docs/contract/INDEX.md`](hermes/docs/contract/INDEX.md).

- [`AGENTS.md`](AGENTS.md) has the rules of the repository, including what must never be written into a public repository.
- The reading order of the documents is in the 「읽기 순서」 section of [`AGENTS.md`](AGENTS.md). Each module keeps its documents in its own `docs/` directory.
- [`docs/adr/INDEX.md`](docs/adr/INDEX.md) lists the decisions that are hard to reverse.
- Run `node scripts/dev/check-local.ts --fast` before pushing. It runs only the quick checks, including the public-safety check, and leaves the heavy checks to the PR CI. Without `--fast` it runs everything; pass browser specs to limit the browser suite. Merge decisions use the required PR CI checks; they must pass against the current main unless nothing that main gained since the CI run can affect the PR (see `AGENTS.md`). If CI cannot run, run the full local checks. See the "확인" and "머지는 PR 로 한다" sections of [`AGENTS.md`](AGENTS.md); the merge call is made by the merge queue of orch, a tool outside this repository.

### Contributing a plugin

A general-purpose plugin is one directory, `connectors/<id>/`. A pull request that adds one needs the following.

- An `assistant.json` with `schema: 2` that declares every tool the MCP server exposes, each with a risk and a reason for it in the plugin's document.
- Calls that write require approval. Tools that send data to people outside the account also declare `"grant": false`, so each call is approved by a person. Tools that delete user data are not exposed. A tool that deletes a setting you can recreate, such as a Gmail filter, asks for approval every time.
- Secrets come in only through environment variables declared in `fields`, and the smallest OAuth scope or permission that works.
- An MCP server in TypeScript, bundled with its dependencies into one JavaScript file for Bun during checks and packaging. Generated entry files are not committed. Plugin tests live alongside the source and use a local fake of the service.
- A setup guide in `connectors/<id>/README.md` and an owner line in `.github/CODEOWNERS`.

`hermes/tests/test_connectors_contract.py` checks the contract for every directory under `connectors/`, so a new plugin is checked as soon as it is added.
The full guide is [`connectors/README.md`](connectors/README.md) (Korean), and [`connectors/gmail/`](connectors/gmail) is the reference to copy from.

## License

[Apache License 2.0](LICENSE)
