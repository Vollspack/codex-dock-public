# Working directories, Git worktrees, and archiving

Introduced in app 0.1.22 / broker 0.1.12. The new-session dialog offers:

- Existing directory: real directories from `~/codex`, its immediate subdirectories, `~/codex/worktrees`, and registered Git worktrees. An absolute WSL path may also be entered; it must exist before session creation.
- New project directory: a new subdirectory of `~/codex/worktrees`.
- New Git worktree: select a repository directly under `~/codex`, an existing local starting branch, and a new branch name. `git worktree add -b` creates the directory and branch. There is no force, reset, or reuse of an existing destination.

These are application defaults relative to the current user's home directory. `~/codex/worktrees` is created only when a new directory is requested, not merely when the picker opens. A worktree is a Git working directory; an ordinary new project directory does not automatically become a repository.

The title remains optional and defaults to the directory name. `thread/start` runs only after the filesystem operation succeeds. If later session creation fails, the directory remains and the app suggests selecting it as an existing directory. There is no automatic retry or cleanup that might delete user data created in the meantime.

Validation runs as an embedded Python program in the same WSL distribution and user account as Codex. Parameters arrive only as JSON on standard input. Git receives an argument list without a shell. New names are bounded; path traversal and a symlink creation root are rejected. Git hooks are disabled during creation. Existing branches are not overwritten. A Git timeout or uncertain delivery requires inspection, not an automatic retry.

## Archiving

Each session card has an archive control with confirmation. Active sessions are rejected after the broker rereads their state. `thread/archive` moves conversation history into the Codex archive; it does not delete files, worktrees, or branches. Dock currently has no separate archive view. Restore conversations using a Codex client with archive support. Permanent deletion is not implemented.

Writes remain deduplicated by device/request ID. After confirmed archiving, the app clears the affected selection from phone/car runtimes. `thread/archived` also handles external archiving.

## Verification and limitations

Go tests use real temporary Git repositories to check directory creation, worktrees and branches, missing paths, traversal, symlink roots, existing destinations/branches, and preservation of existing files. Broker tests check that missing directories prevent thread creation, validated paths are used, and active sessions cannot be archived.

Isolated daemon tests exercise a temporary directory, session creation, title persistence, a second connection, the first model response, history, archiving, and preservation of the working directory. Existing user directories, branches, and sessions must not be modified by these tests.

For current automated build and test results, see [Implementation status](../IMPLEMENTATION-STATUS.md). Directory selection, the software keyboard, and archiving still require acceptance on a real Android device.
