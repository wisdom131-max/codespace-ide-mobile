# Arguments still to be described

Generated 2026-12-04 from `ToolRegistry.kt`: every `ToolSpec` schema was parsed and each property
checked for a `description`. The counts below come from that parse, not from memory.

| Measure | Count |
|---|---|
| Tools in the registry | 136 |
| Tools with every argument described | 26 |
| Tools with at least one bare argument | 104 |
| Arguments in total | 273 |
| Arguments with no description | 233 |
| Hidden specs with no schema at all | 6 |

"To be added" means one `description` per listed argument, of the kind already shipped on
`write_file`, `replace_string_in_file`, `git_commit_push`, `run_command`, `delete_entity`,
`schedule_task`, `create_entity`, `update_entity`, `apply_patch`, `move_path`, `delete_memory`,
`use_connector`, `service_write`, `delete_skill`, `cancel_task` and `test_failure`: what the
value is, where it comes from, and the mistake the model would otherwise make.

## Git and version control (10 tools)

| Tool | Arguments needing a description |
|---|---|
| `git_branch` | action (required, string), name (optional, string), repo_dir (optional, string) |
| `git_checkpoint` | message (optional, string), repo_dir (optional, string) |
| `git_conflict_resolve` | action (optional, string), file (optional, string), files (optional, array), repo_dir (optional, string) |
| `git_diff` | staged (optional, boolean), repo_dir (optional, string) |
| `git_log` | limit (optional, integer), path (optional, string), repo_dir (optional, string) |
| `git_pull_rebase` | repo_dir (optional, string) |
| `git_restore` | ref (required, string), files (required, array), confirm (optional, boolean), repo_dir (optional, string) |
| `git_stash` | action (optional, string), message (optional, string), repo_dir (optional, string) |
| `git_status` | repo_dir (optional, string) |
| `git_tag` | action (optional, string), name (optional, string), message (optional, string), repo_dir (optional, string) |

## Archive and compression (3 tools)

| Tool | Arguments needing a description |
|---|---|
| `zip_create` | sources (required, array), dest (required, string), overwrite (optional, boolean) |
| `zip_extract` | archive (required, string), dest (optional, string), overwrite (optional, boolean) |
| `zip_list` | archive (required, string), offset (optional, integer), limit (optional, integer) |

## Media: image, video, audio, OCR (4 tools)

| Tool | Arguments needing a description |
|---|---|
| `image_convert` | path (required, string), out_path (required, string), max_dimension (optional, integer), quality (optional, integer) |
| `image_ocr` | path (required, string), max_dimension (optional, integer) |
| `media_info` | path (required, string) |
| `video_frames` | path (required, string), count (optional, integer), max_dimension (optional, integer) |

## Documents, office and notebooks (10 tools)

| Tool | Arguments needing a description |
|---|---|
| `copilot_getNotebookSummary` | path (required, string) |
| `create_new_jupyter_notebook` | path (required, string) |
| `csv_parse` | path (optional, string), text (optional, string), delimiter (optional, string), header (optional, boolean), offset (optional, integer), limit (optional, integer), columns (optional, string) |
| `docx_create` | path (required, string), title (optional, string), content (required, string) |
| `docx_edit` | path (required, string), content (required, string) |
| `edit_notebook_file` | path (required, string), index (optional, string), cell_type (optional, string), source (optional, string), clear_outputs (optional, string) |
| `pptx_create` | path (required, string), content (required, string) |
| `read_notebook_cell_output` | path (required, string), index (optional, string) |
| `run_notebook_cell` | path (required, string), index (optional, string) |
| `xlsx_write` | path (required, string), content (required, string) |

## Search, web and inspection (17 tools)

| Tool | Arguments needing a description |
|---|---|
| `get_changed_files` | repo_dir (optional, string) |
| `get_errors` | path (optional, string) |
| `get_secret` | key (required, string) |
| `get_task_output` | task (optional, string) |
| `get_terminal_output` | runs (optional, string) |
| `grep_replace_all` | search (required, string), replace (required, string), paths (optional, string), root (optional, string), dry_run (optional, boolean) |
| `grep_search` | path (required, string), pattern (required, string) |
| `list_dir` | path (required, string) |
| `list_files` | path (required, string) |
| `read_project_structure` | path (optional, string), depth (optional, string) |
| `read_skill` | name (required, string) |
| `search_conversation` | query (required, string), limit (optional, integer) |
| `search_files` | path (required, string), pattern (required, string) |
| `search_history` | query (required, string), limit (optional, integer) |
| `search_workspace_symbols` | query (required, string), path (optional, string) |
| `web_fetch` | url (required, string), headers (optional, string) |
| `web_search` | query (required, string) |

## Files and editing (15 tools)

| Tool | Arguments needing a description |
|---|---|
| `base64_codec` | op (required, string), text (optional, string), path (optional, string) |
| `checksum` | path (required, string), algorithm (optional, string) |
| `coverage_read` | filter (optional, string), path (optional, string) |
| `create_directory` | path (required, string) |
| `create_file` | path (required, string), content (required, string) |
| `detect_secrets` | text (optional, string), path (optional, string) |
| `diff_files` | path_a (required, string), path_b (required, string), context (optional, integer) |
| `disk_usage` | path (optional, string), include_git (optional, boolean), max_entries (optional, integer) |
| `file_stat` | path (required, string) |
| `insert_edit_into_file` | path (required, string), old_string (required, string), new_string (required, string), replace_all (optional, string) |
| `journal_write` | note (required, string) |
| `json_query` | expr (required, string), path (optional, string), json (optional, string) |
| `multi_replace_string_in_file` | path (required, string), replacements (required, string), replace_all (optional, string) |
| `upload_file` | path (required, string) |
| `view_image` | path (required, string) |

## Entities (2 tools)

| Tool | Arguments needing a description |
|---|---|
| `entity_schema_read` | entity (optional, string), sample (optional, integer) |
| `update_identity` | section (required, string), content (required, string) |

## Connectors and services (3 tools)

| Tool | Arguments needing a description |
|---|---|
| `connect_service` | service (required, string), scopes (optional, array) |
| `request_connector` | service (required, string) |
| `service_read` | service (required, string), vars (optional, object) |

## Agent state, tasks and control (27 tools)

| Tool | Arguments needing a description |
|---|---|
| `create_and_run_task` | task (optional, string) |
| `debug_attach` | session (required, string) |
| `debug_breakpoints` | action (optional, string), file (optional, string), line (optional, integer) |
| `debug_evaluate` | expression (required, string), session (optional, string) |
| `debug_stack` | session (optional, string) |
| `debug_step` | action (required, string), session (optional, string) |
| `debug_variables` | session (optional, string), name (optional, string), filter (optional, string) |
| `delegate` | steps (required, array) |
| `file_search` | query (required, string), path (optional, string) |
| `github_repo` | repo (optional, string), what (optional, string), path (optional, string), state (optional, string) |
| `job_status` | id (optional, string), limit (optional, integer) |
| `manage_todo_list` | todos (optional, string) |
| `memory_search` | query (optional, string), limit (optional, integer) |
| `plan` | steps (required, array), title (optional, string) |
| `recall_context` | query (optional, string), limit (optional, integer) |
| `recall_output` | id (required, string), offset (optional, integer), limit (optional, integer) |
| `runTests` | query (optional, string), limit (optional, string) |
| `save_memory` | key (required, string), value (required, string), scope (optional, string), category (optional, string), citation (optional, string) |
| `save_secret` | key (required, string), value (required, string) |
| `semantic_search` | query (required, string), path (optional, string) |
| `stop_subagents` | reason (optional, string) |
| `task_plan` | action (required, string), objective (optional, string), id (optional, string), evidence (optional, string), reason (optional, string), recovery (optional, string), steps (optional, array), criteria (optional, array), observations (optional, array) |
| `test_search` | query (required, string) |
| `tool_search` | query (required, string) |
| `vncode_askQuestions` | question (required, string), options (optional, string), allowFreeText (optional, string) |
| `vncode_get_confirmation` | message (required, string) |
| `vncode_get_confirmation_with_options` | message (required, string), options (optional, string) |

## Runtime and shell (5 tools)

| Tool | Arguments needing a description |
|---|---|
| `run_in_terminal` | command (required, string), workdir (optional, string) |
| `run_task` | task (optional, string) |
| `run_vncode_command` | command (required, string) |
| `session_log` | session (optional, string), page (optional, integer) |
| `terminal_kill` | id (required, string) |

## Packages and dependencies (4 tools)

| Tool | Arguments needing a description |
|---|---|
| `install_package` | manager (required, string), package (required, string), project_dir (optional, string) |
| `lockfile_parse` | path (optional, string), format (optional, string), package (optional, string), direct_only (optional, boolean), production_only (optional, boolean), dev_only (optional, boolean), offset (optional, integer), limit (optional, integer) |
| `npm_info` | name (required, string), version (optional, string) |
| `pypi_info` | name (required, string), version (optional, string) |

## Other tools (4 tools)

| Tool | Arguments needing a description |
|---|---|
| `copy_path` | from (required, string), to (required, string) |
| `create_skill` | name (required, string), description (optional, string), instructions (required, string) |
| `read_entities` | entity (required, string), filter (optional, string) |
| `read_file` | path (required, string) |

## Hidden specs with no schema

No schema and `modes = NONE`, so no model ever sees them. Not description work.

| Spec | Why it has no schema |
|---|---|
| `runSubagent` | Owner instruction 2026-10-31: subagents stay out. There is also no subagent runtime in the |
| `search_subagent` | Owner instruction 2026-10-31: subagents stay out. |
| `execution_subagent` | Owner instruction 2026-10-31: subagents stay out. |
| `vscode_get_terminal_confirmation` | run_in_terminal already passes the same gate as every other command. |
| `resolve_memory_file_uri` | Memories are keyed and stored as files under the app's own directory. A URI form would nee |
| `get_vscode_api` | No extension host exists to introspect, so there is no API surface to describe. |
