# Questions and new sessions

Feature baseline: app 0.1.23 / broker 0.1.14.

## Asynchronous questions

`request_user_input_async` does not produce a pending `item/tool/requestUserInput` RPC. It produces an `agentMessage` with `delivery=async` and structured `questions` containing titles and options. Treating it as plain text loses its interactive controls; summary history may omit the item entirely.

Dock reads structured questions and displays a question card with choices, custom text, send, and dismiss controls. Selecting an option alone sends nothing. A notice can navigate to the pending question without automatically overriding a manually chosen reading position. Plain question-like text is not interpreted as an interactive question.

Live questions trigger a refresh; cards use stored item IDs. This matters for legacy sessions, where live IDs differ from saved `item-N` IDs. The key also includes the turn ID so identical item IDs in separate turns do not collide.

Paginated history uses `thread/items/list`. Only an explicit unsupported-method response activates the legacy fallback, `thread/turns/list(itemsView=full)`. The existing summary presentation is retained, supplemented by structured questions. Legacy pages are reused within a request, not permanently cached. Questions in loaded history are reconstructed on reconnection; older ones appear when the corresponding history page is loaded. There is no independent complete queue of all historical questions.

Before accepting an answer, the broker verifies the original structured item in the matching thread/turn and checks that all questions have answers. Asynchronous questions have no answer RPC, so the choices are sent as a **user reply containing the question and question ID** through `turn/start`. This can also supplement an active turn. Model and permission settings are not overridden.

A send is reserved first in the existing encrypted, atomic DPAPI identity store. Only identity mapping and state are persisted, not additional question or answer text. `answered`, `dismissed`, and `uncertain` states survive broker restarts and device changes. Uncertain delivery is not retried: inspect the conversation and dismiss the question if appropriate. Dismissing sends no answer to Codex. Concurrent devices cannot send the same question again. Other connected views refresh state no later than their next 15-second poll.

A manually typed CLI response cannot reliably be attributed to a particular asynchronous question. Dismiss its card explicitly instead of guessing from reply text. The optional phone background service also reports these questions with a low-detail notification when enabled. Android Auto directs question handling to the phone. There is no offline answer queue.

## Pending RPC questions

`item/tool/requestUserInput` remains a server request. Its card shows descriptions, custom input, and masked secret fields. Sending answers completes the associated RPC; it does not create a new chat message.

Answers stay bound to the original socket, session, and subscription epoch. Session changes, disconnection, and server-side resolution invalidate the request. These pending RPCs have no persistent reconstruction mechanism.

## Create a session

The new-session control in the overview opens a dialog. Existing directories and worktrees are offered; creating one performs the filesystem operation before starting the session. See [Working directories](workspaces-and-archive.md). An absolute WSL path can also be entered. Paths are passed to Codex as JSON data, never executed as shell commands.

Broker 0.1.10 and later advertise `createSessions=true` and accept:

```json
{"action":"create","id":"<unique request id>","cwd":"/absolute/wsl/path","title":"Optional title"}
```

Creation is allowed only without an active subscription. The broker validates the path and calls `thread/start` with `ephemeral=false`; broker 0.1.11 and later also specify `historyMode=legacy`. Permissions, model, and other configuration are not overridden. A model turn starts only after a message is sent. The app opens the new session after confirmed creation.

Creation is deduplicated by device/request ID. Missing acknowledgement does not trigger an automatic retry; the app directs the user to the overview. Older brokers show an upgrade notice instead of an enabled control. Replacing the broker preserves existing pairing when its identity store is retained.

## First message and session title

New sessions explicitly use supported legacy history. This avoids a daemon limitation where a newly named empty session in paginated format cannot be reopened because its source rollout is missing. Existing conversations are not converted. Failed resume/history requests remain errors, not successful empty sessions.

The title is optional and defaults to the basename of the WSL directory or worktree. It is stored using `thread/name/set`. Errors appear in full in a scrollable, selectable dialog; tapping the status line reopens the details.

## Verification

JVM coverage includes descriptions, custom and secret answers, completeness, length limits, distinct question IDs, and thread/epoch/single-use checks. Go coverage includes session creation without a model turn or permission override, invalid paths, and no retries after backend failures, alongside TLS and write-protection tests.

Asynchronous regressions cover structured/custom answers, legacy and paginated history, turn binding, concurrent reservations, persistence, storage failures, uncertain delivery, dismissal, and preventing answered questions from reappearing. Isolated daemon tests have exercised creation, reopening, titles, the first response, history, question reconstruction, answering, identity reload, and duplicate rejection. Test conversations are isolated and archived afterwards.

Device acceptance remains necessary for multiple questions, custom answers, questions during ongoing work, returning from the background, CLI resolution, session changes, network loss, and a new session's first message. Do not answer real user questions as unattended tests. Screenshot protection remains disabled pending complete device acceptance.

Protocol basis: generated app-server schemas for `ToolRequestUserInputParams`, `ToolRequestUserInputResponse`, and `thread/start`, plus the [app-server documentation](https://learn.chatgpt.com/docs/app-server).
