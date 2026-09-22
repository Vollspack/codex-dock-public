# Channel protocol

Base functionality: broker 0.1.9 / app 0.1.15. Later actions are documented in the feature-specific pages.

All actions use the existing registered mTLS channel. There is no new unauthenticated route or generic RPC/shell passthrough.

| Action | Codex API / result |
| --- | --- |
| `list` | `thread/loaded/list` plus `thread/read`; 30 entries with `cursor`/`nextCursor` |
| `recent` | `thread/list`; non-archived interactive conversations, newest first, 30 entries |
| `subscribe` | Validate ID with `thread/read`, then `thread/resume` with `excludeTurns`; also supports saved, unloaded threads |
| `usage` | `account/rateLimits/read`; only permitted window/reset fields |
| `metadata` | `thread/read` for the selected session only |
| `command` | Allowlisted slash commands for the selected session only |

List responses report `commands`, `settings`, `savedSessions`, and `brokerVersion`. Subscription responses also include `thread`, `model`, `reasoningEffort`, and `attachments`. Only required session metadata is forwarded, not the complete configuration.

Changing lists or sessions releases the old subscription. The app displays the actual source and `threadSource`; it does not infer open terminal windows. Ephemeral threads are labelled temporary. Codex may retain released threads in memory for a grace period without offering deletion for those threads. Empty titles use a short distinct ID. Sessions are not artificially deduplicated. A failed thread read is an error, not an apparently empty list.

## Slash commands

- `/status`: `thread/read` and optionally `account/rateLimits/read`; not AI-generated text or an exact copy of the CLI status card.
- `/model`: paginated `model/list`. `/model ID`: validate against the catalog, require no active work, apply model/effort using `thread/settings/update`, then repeat `thread/read` until confirmed, for up to roughly two seconds. Preserve the previous reasoning effort if supported; otherwise use the catalog default.
- `/reasoning [LEVEL]`: values from the current model's `supportedReasoningEfforts`; write only permitted values and only while the session is inactive.
- `/settings`: metadata, model/reasoning catalog, and permitted usage data for the app menu.
- `/rename NAME`: `thread/name/set`, at most 200 bytes.
- `/compact`: `thread/compact/start`, only while no work is active.
- `/stop`: obtain the current turn ID from `thread/turns/list`, then call `turn/interrupt`.
- `/help`: fixed local list of supported commands.

Command names are case-insensitive; arguments are preserved. Unknown slash commands are rejected, never forwarded as chat text. Older clients cannot accidentally send leading slash input to the model through `send`/`steer`. Commands are deduplicated by device/request ID like other writes, with no automatic retries. Attachments are not allowed with `command`. Model changes do not alter global configuration. Raw Codex error messages are not forwarded unfiltered to devices.

## Voice input

The phone uses Android `RecognizerIntent.ACTION_RECOGNIZE_SPEECH`, with the system language or a locally selected language (German/English). Recognition results are appended to the draft for the session selected when recognition started. Cancellation, an empty result, or a missing provider sends nothing. Excessively long text does not overwrite the draft. `speechThread` survives activity recreation.

No audio passes through the broker and Dock does not continuously record. Online/offline processing depends on the installed speech recognition provider.

## Verification and limitations

Automated TLS, revocation, and replay checks are supplemented by command, selection-binding, slash-rejection, resume-metadata, and saved-session tests. Live diagnostics must use isolated test sessions rather than alter user conversations. Newly created empty persistent sessions may have metadata without a rollout; Codex can reject resume in that state. See [Questions and new sessions](questions-and-new-sessions.md) for the legacy-history behavior used for new sessions.

Protocol references:

- [App server](https://learn.chatgpt.com/docs/app-server)
- [Developer commands](https://learn.chatgpt.com/docs/developer-commands?surface=cli)
- [Android RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent)

## Android history and settings

Display preferences are stored in local SharedPreferences separately from pairing and keys. Opening settings preserves the underlying session and scroll state. The connection opts into `experimentalApi`. The experimental `ThreadSettingsUpdateParams` field is `effort`, not `reasoningEffort`; updates use `ThreadSettingsUpdatedNotification`.

The `refresh` event uses `thread` rather than `params.threadId`, so it is handled before ordinary event filtering. Completion/idle events and idle polling merge the latest history. Entries with an event revision newer than the refresh start must not be overwritten by that snapshot. Older unfinished reveal buffers are removed during authoritative reconciliation. Responses are not inferred from executed commands; summary history can contain `final_answer` entries.

Account limits are queried when opening or refreshing settings. Token statistics are transient live snapshots for the selected session since connection and are discarded on disconnect or session change. Missing data is not invented. The app does not read billing files, credentials, or global configuration for this display.

The opt-in settings live test creates its own empty persistent diagnostic session, changes reasoning and model, and deletes only that session afterwards. It does not run a model turn or modify user sessions. Phone layout, keyboard, and menu behavior still require device acceptance.

## Credits

`limits[].credits` contains only `balance` (nullable decimal string), `hasCredits`, and `unlimited`. Credit snapshots without a rate-limit window are retained. If the bucket representation has no credits, the legacy snapshot supplements it. Customer data and account IDs are not forwarded. Android shows the remaining proportion, readable window labels, and credit balance.
