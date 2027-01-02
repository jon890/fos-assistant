[한국어](README.md) | English

# fos-assistant

**An AI assistant that runs on your server and belongs to you.**
It does more than answer. It reads your mail and calendar, opens a browser, fills in order forms, and sees the job through. It asks before money leaves your account, and it never shows your passwords to the model.

![A chat where the assistant compares three lunch places in a table](docs/images/tour-01-conversation.png)

It is a Control Plane and web app on top of [Hermes Agent](https://github.com/NousResearch/hermes-agent). People who are close to each other, such as a family, share one server while each keeps their own assistant and memory.

- [Why we build it](#why-we-build-it)
- [What it takes off your hands](#what-it-takes-off-your-hands)
- [A look around](#a-look-around)
- [How it differs from other assistants](#how-it-differs-from-other-assistants)
- [Why it is open source](#why-it-is-open-source)
- [Getting started](#getting-started)

## Why we build it

**We want anyone to be able to have an assistant of their own, without depending on a particular model or product.**

An assistant becomes more useful the longer you use it. It learns your tastes, remembers what you bought last time, and gets better at the sites you visit often.

If all of that lives inside one company's app, you cannot take it with you when a better model appears, and you lose it when the service changes.

So we turned the order around. Your memory, connections, and know-how stay on your server, and the model is the part you swap. A conversation you had with Claude yesterday can continue on another model today, and the assistant still knows you.

The other reason is everyday life in Korea. Many of the shops, ticketing sites, and portals we use daily have no API an assistant can call. This assistant opens a browser and works on the page, the way a person does.

## What it takes off your hands

The leverage is that one sentence turns into many steps of work. You choose and approve. The assistant searches, compares, fills in, and checks.

| What you say | What the assistant does | What is left for you |
| --- | --- | --- |
| "Buy that detergent again from wherever it's cheap" | Finds the past order, compares sellers, and takes your pick to the order form | Picking the product, approving the amount, verifying your identity |
| "Sort out my week and tell me what overlaps" | Reads your calendar and mail together and points out conflicts and free time | Deciding which one to move |
| "Every Monday morning, summarize last week's spending" | Creates a scheduled task, runs it on time, and leaves the result in the conversation | Reading it |
| "Tell me when tickets for the exhibition open up" | Checks the condition at a set interval and alerts you when it is met | Deciding whether to buy |

It takes on more the longer you use it, which is where it parts ways with a one-off chat.

- **You don't repeat yourself.** It remembers preferences and facts from your conversations and uses them in the next one. You can see where each one came from, and edit or delete it.
- **Know-how sticks.** When it finds its way through a tricky site, it saves the route as task knowledge and goes straight there next time. Routes an administrator accepts are shared by everyone's assistant on the server.
- **It splits up the work.** For a large job, the assistant hands parts to specialist agents and combines what comes back into one answer.
- **It looks ahead.** A morning briefing and regular check-ins bring up what you might have missed, including yesterday's unfinished work.

## A look around

The interface is in Korean only for now. Every name, shop, and amount below is made up.

**See what it is doing.** While it works, each search, page, and handed-off task appears on its own line. You can open the list again afterwards.

![The assistant's steps listed line by line while it plans a trip](docs/images/tour-02-working.png)

**It speaks first.** In the morning it gathers what needs your attention and leaves suggestions you can start right away.

![A morning briefing the assistant posted on its own, with a suggested task](docs/images/tour-03-briefing.png)

**You only choose.** Ask it to find a product and it compares sellers and prices on a card. Pick one and the assistant takes it to the order form.

![A card comparing total prices across stores](docs/images/tour-04-product-offer.png)

**It asks before money moves.** The product, options, address, and total are on one card, waiting for your approval. If the price goes above what you approved, it stops and asks again.

![An approval card showing order details and the amount before payment](docs/images/tour-05-purchase-approval.png)

**Passwords never reach the model.** When a site needs you to sign in, a card appears in the conversation. The server types the values into the site's fields itself, and if you save them, it keeps them encrypted with a separate key for each user. They do not appear in model input or run records.

![A sign-in card for a website inside the chat](docs/images/tour-06-login-card.png)

**Know what it remembers.** Everything the assistant knows about you is on one screen, where you can edit or delete it. It does not remember values such as national ID or card numbers.

![The memory screen, grouped by area](docs/images/tour-07-memory.png)

<details>
<summary>More screens: connections, phone, usage and cost</summary>

**Connect the services you already use.** Connect an account once and the assistant can use that service. Before you connect, it shows what it can do and what it will not do.

![The connections screen with services and saved sign-ins](docs/images/tour-08-connections.png)

**The same conversation on your phone.** Add it to your home screen to use it like an app, and get a notification when something is waiting for your approval.

![A dinner idea chat at phone width](docs/images/tour-09-phone.png)

**No hidden costs.** An administrator can see the model, tokens, and API-equivalent cost of every run.

![The admin screen showing usage and cost per agent](docs/images/tour-10-usage.png)

</details>

The pictures are taken by [`web/test/screenshots/tour.shots.ts`](web/test/screenshots/tour.shots.ts).

## How it differs from other assistants

Several assistants already do work on your behalf, and most are far more mature than this project. This table is about what we chose to do differently, not about which is better. We checked the other assistants' features against their official pages in December 2026.

| Assistant | What it does well | What this project chose instead |
| --- | --- | --- |
| Pickle | Makes phone calls for you and [arranges plans with a friend's assistant](https://pickle.com/help/friends/pass-message) | Focuses on the browser instead of the phone. What the assistant did is recorded on your own server |
| [OpenAI dots](https://learn.chatgpt.com/docs/dots) | Looks through connected apps to suggest things first, and [tells you when something you bought drops in price](https://openai.com/index/bringing-dots-to-more-people-in-chatgpt/) | Lets you view, edit, delete, and restore each thing the assistant remembers |
| Meta Muse | [Lets assistants arrange plans with each other, with sharing rules for each person](https://muse.ai/blog/how-we-built-muse-network) | One server shared by a family, with memory, accounts, and permissions kept separate for each person |
| xAI Grok Bot | [Several bots with different roles work together](https://docs.grok.com/grok-bot/chat-and-collaboration), and [new mail or a changed web page can start a job](https://docs.grok.com/grok-bot/routine-triggers) | Keeps the assistant's role separate from the model it uses. Memory and connections stay when you switch models |

The biggest difference is where the assistant lives. Those four run inside their makers' services, and this one runs on your server. The code is open for you to change, but installing and running it is also up to you. It cannot make phone calls or arrange plans with other assistants yet.

Among self-hosted tools, [Open WebUI](https://docs.openwebui.com/) and [LibreChat](https://www.librechat.ai/docs) are strong at chatting with many models. This project builds on [Hermes Agent](https://hermes-agent.nousresearch.com/docs/), adding per-person permissions and memory, approvals, and a web interface, and is built around finishing the job.

### The model decides, the server holds the line

This is the principle we have thought about the most.

The model decides what to look for, in what order, and which button to press on a page. We do not hard-code rules for each site, so the assistant can work on sites it has never seen, and it improves as models improve.

The server holds the lines the model cannot cross.

- Spending stays within the details and amount you approved. The assistant never presses a transfer button; it hands the screen to you.
- The assistant finishes everything it can. It hands over only the steps that need you, and picks up again when you are done. For a payment password or payment verification it hands you the screen; for a login code it asks in a card in the chat.
- Saved passwords are encrypted with a different key for each user. The server types them into the site itself and never shows them to the model. The key that unlocks them is kept outside the database.
- Other people's memories and accounts never enter your assistant's runs. The permissions of a run come only from the person who asked for it.
- Failed work is recorded too. If it cannot tell whether a payment went through, it says so instead of trying again.

### Who it is for, and who it is not for yet

It is a good fit if you:

- run your own server and want to share an assistant with family or people close to you
- want to change models while keeping your assistant and its memory
- want an assistant that works on Korean services, and are happy to shape it yourself

It is not a good fit if you want something that works without installation, or if you want to run a service that strangers can sign up for.

## Why it is open source

**This assistant reads your mail, signs in as you, and orders with your money.** We think anyone should be able to look inside a program like that. "We don't send your password to the model" is better checked in code than taken as a promise.

**Having your own assistant should not depend on its maker's circumstances.** If this project stops, the assistant you installed keeps running, and you can change it as you need.

**No one can connect everything alone.** Everyone uses different services. A plugin is a single folder, and adding one does not touch the Control Plane or the web app. A service one person connects is ready for the next.

**We leave the process in the open too.** Most of the code is written together with AI agents. What we decided and why is in the [decision records](docs/adr/INDEX.md), and what each feature does and how it flows is in the [feature documentation](docs/features/README.md).

We hope the record is useful to others who build products with agents. These documents are in Korean.

## Where it stands

This is an early-stage project, built while being used every day. The API and database schema can change without notice.

| Works today | In progress |
| --- | --- |
| Conversation and memory, handing off work, scheduled tasks, morning briefing, condition watching | Completing purchases on more sites, following up on delivery and cancellation |
| Browser control and handover, sign-in inside the conversation | Finding, reading, and downloading files in Google Drive, plus editing and deleting in Google Sheets |
| Plugins for Gmail, Google Calendar, Google Sheets (reading and adding rows), GitHub, Naver Mail (search and read only), and Toss Securities | Connecting your own ChatGPT and Grok subscriptions |
| Shared AI accounts and personal Claude subscriptions | A step-by-step guide for self-hosting |

Korean shopping and ticketing sites change often, and some block automated access. When that happens, the assistant does not work around the block; it hands the step to you. See the [feature documentation](docs/features/README.md) for the status of each feature and the [roadmap](docs/prd.md#로드맵) for what comes next.

## Architecture

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
    U["People<br/>web and phone"] --> W["web/<br/>conversation and cards"]
    W --> C["backend/<br/>Control Plane<br/>permissions, approvals, memory, records"]
    C --> H["Hermes Agent<br/>model calls and tools"]
    H --> C
    C --> B["browser/<br/>a separate browser per person"]
    C --> P["connectors/<br/>external service plugins"]
    classDef person fill:#ffe8cc,stroke:#e8590c,color:#1f2328
    classDef ours fill:#e5dbff,stroke:#6741d9,color:#1f2328
    classDef runtime fill:#d3f9d8,stroke:#2b8a3e,color:#1f2328
    class U person
    class W,C,B,P ours
    class H runtime
```

| Location | Role |
| --- | --- |
| [`web/`](web/) | Conversation and admin screens, built with Next.js |
| [`backend/`](backend/) | The Control Plane, built with Spring Boot. Decides who can do what, and handles approvals, memory, and run records |
| [`browser/`](browser/) | Runs and operates the browser that the assistant and the person take turns using |
| [`hermes/`](hermes/README.md) | Plugins and profile templates to install into Hermes Agent. Hermes itself is not modified |
| [`connectors/`](connectors/README.md) | Plugins for external services such as Gmail |

See [code architecture](docs/code-architecture.md) for details.

## Getting started

Versions of Java, Node.js, pnpm, Bun, and Python are set in [`.tool-versions`](.tool-versions). Run `mise install` to match them.

**Develop in isolation.** Start with a fresh clone free of secrets and local configuration. For local development, run these commands from the repository root with Docker and the Dev Containers CLI.

GitHub Codespaces uses the same [dev container configuration](.devcontainer/devcontainer.json) on that branch. Creating a codespace may incur charges.

```bash
# cwd: repository root
devcontainer up --workspace-folder .
devcontainer exec --workspace-folder . bash
```

The image build installs the tools from `.tool-versions`. Container creation installs web dependencies from the lockfile. Inside the container, run `pnpm --dir web typecheck`, then run the flow check below. The check populates temporary H2 databases inside the container with synthetic data only.

Keep personal home directories and host sockets unmounted and disable secret forwarding. No production data or deployment configuration is needed. Run the full stack described below separately on the host.

**Just see it flow.** You don't need Hermes for this. It runs sign-in, one conversation, and usage recording against a fake Hermes.

```bash
# cwd: repository root
node test/e2e/run.ts
```

**Run everything on your computer.** This starts the real Hermes and browser in Docker. Create the settings file first by following the [local setup guide](infra/local/README.md). The first run takes about 30 minutes to build the images.

```bash
# cwd: repository root
node infra/local/local-stack.ts up
```

To run it on a server, see [self-hosting](docs/self-hosting.md) for the environment variables and requirements.

## Contributing

Issues and pull requests are welcome in Korean or English. Internal documents and commit messages are in Korean.

- **To connect a service you use,** see [writing a plugin](connectors/README.md). [`connectors/gmail/`](connectors/gmail) is the example to follow.
- **To change the code,** start with the reading order and rules in [`AGENTS.md`](AGENTS.md). Run `node scripts/dev/check-local.ts --fast` from the repository root before you push.
- **If you got stuck while using it,** open an issue saying what you were trying to do and where it stopped. Leave out personal details such as accounts and orders.

## License

[Apache License 2.0](LICENSE)
