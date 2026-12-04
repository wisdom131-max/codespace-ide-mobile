# Arguments by how hard they are to guess

Generated 2026-12-04 from `docs/ARGUMENTS-TODO.md`, which was itself parsed from every `ToolSpec`
in `ToolRegistry.kt`. Same 233 arguments, same 104 tools, sorted into three buckets so you can
choose which ones are worth describing.

| Bucket | Arguments | Tools with at least one |
|---|---|---|
| Easy | 152 | 48 (entirely easy) |
| Medium | 45 | 25 |
| Hard | 36 | 31 |

The rule used, so you can disagree with a specific row rather than the whole list:

- **Easy**: The name states the thing, and any sensible value works. A wrong value shows up immediately in the result, so a description saves nothing.
- **Medium**: The name hints, but the accepted form is a choice: regex versus glob, an exact version versus a range, which session, a number range, a boolean whose default changes behaviour. A guess usually costs one retry.
- **Hard**: The value comes from somewhere else (an id or key another tool returned), is a closed set whose members change behaviour, decides which records or files are touched, must be a JSON string, or has a default that does the opposite of what the name suggests.

Difficulty is assigned by argument name, because the same name means the same thing wherever it
appears in this codebase: 101 distinct names cover all 233 rows. A tool counts as hard if any one
of its arguments is hard.

## Hard (36 arguments)

The value comes from somewhere else (an id or key another tool returned), is a closed set whose members change behaviour, decides which records or files are touched, must be a JSON string, or has a default that does the opposite of what the name suggests.

| Tool | Argument | Required | Type |
|---|---|---|---|
| `base64_codec` | `op` | yes | string |
| `connect_service` | `service` | yes | string |
| `coverage_read` | `filter` | no | string |
| `debug_breakpoints` | `action` | no | string |
| `debug_step` | `action` | yes | string |
| `debug_variables` | `filter` | no | string |
| `delegate` | `steps` | yes | array |
| `entity_schema_read` | `entity` | no | string |
| `get_secret` | `key` | yes | string |
| `git_branch` | `action` | yes | string |
| `git_conflict_resolve` | `action` | no | string |
| `git_stash` | `action` | no | string |
| `git_tag` | `action` | no | string |
| `github_repo` | `state` | no | string |
| `github_repo` | `what` | no | string |
| `insert_edit_into_file` | `replace_all` | no | string |
| `job_status` | `id` | no | string |
| `json_query` | `json` | no | string |
| `manage_todo_list` | `todos` | no | string |
| `multi_replace_string_in_file` | `replace_all` | no | string |
| `plan` | `steps` | yes | array |
| `read_entities` | `entity` | yes | string |
| `read_entities` | `filter` | no | string |
| `recall_output` | `id` | yes | string |
| `request_connector` | `service` | yes | string |
| `save_memory` | `key` | yes | string |
| `save_secret` | `key` | yes | string |
| `service_read` | `service` | yes | string |
| `service_read` | `vars` | no | object |
| `task_plan` | `action` | yes | string |
| `task_plan` | `id` | no | string |
| `task_plan` | `steps` | no | array |
| `terminal_kill` | `id` | yes | string |
| `update_identity` | `section` | yes | string |
| `zip_create` | `overwrite` | no | boolean |
| `zip_extract` | `overwrite` | no | boolean |

## Medium (45 arguments)

The name hints, but the accepted form is a choice: regex versus glob, an exact version versus a range, which session, a number range, a boolean whose default changes behaviour. A guess usually costs one retry.

| Tool | Argument | Required | Type |
|---|---|---|---|
| `checksum` | `algorithm` | no | string |
| `connect_service` | `scopes` | no | array |
| `create_and_run_task` | `task` | no | string |
| `csv_parse` | `columns` | no | string |
| `debug_attach` | `session` | yes | string |
| `debug_evaluate` | `expression` | yes | string |
| `debug_evaluate` | `session` | no | string |
| `debug_stack` | `session` | no | string |
| `debug_step` | `session` | no | string |
| `debug_variables` | `session` | no | string |
| `disk_usage` | `include_git` | no | boolean |
| `edit_notebook_file` | `cell_type` | no | string |
| `edit_notebook_file` | `clear_outputs` | no | string |
| `entity_schema_read` | `sample` | no | integer |
| `get_task_output` | `task` | no | string |
| `git_diff` | `staged` | no | boolean |
| `git_restore` | `confirm` | no | boolean |
| `git_restore` | `ref` | yes | string |
| `github_repo` | `repo` | no | string |
| `grep_replace_all` | `dry_run` | no | boolean |
| `grep_replace_all` | `replace` | yes | string |
| `grep_replace_all` | `search` | yes | string |
| `grep_search` | `pattern` | yes | string |
| `image_convert` | `quality` | no | integer |
| `install_package` | `manager` | yes | string |
| `json_query` | `expr` | yes | string |
| `lockfile_parse` | `dev_only` | no | boolean |
| `lockfile_parse` | `direct_only` | no | boolean |
| `lockfile_parse` | `format` | no | string |
| `lockfile_parse` | `production_only` | no | boolean |
| `multi_replace_string_in_file` | `replacements` | yes | string |
| `npm_info` | `version` | no | string |
| `pypi_info` | `version` | no | string |
| `run_task` | `task` | no | string |
| `save_memory` | `scope` | no | string |
| `save_memory` | `value` | yes | string |
| `save_secret` | `value` | yes | string |
| `search_files` | `pattern` | yes | string |
| `session_log` | `session` | no | string |
| `stop_subagents` | `reason` | no | string |
| `task_plan` | `reason` | no | string |
| `vncode_askQuestions` | `allowFreeText` | no | string |
| `vncode_askQuestions` | `options` | no | string |
| `vncode_get_confirmation_with_options` | `options` | no | string |
| `web_fetch` | `headers` | no | string |

## Easy (152 arguments)

The name states the thing, and any sensible value works. A wrong value shows up immediately in the result, so a description saves nothing.

| Tool | Argument | Required | Type |
|---|---|---|---|
| `base64_codec` | `path` | no | string |
| `base64_codec` | `text` | no | string |
| `checksum` | `path` | yes | string |
| `copilot_getNotebookSummary` | `path` | yes | string |
| `copy_path` | `from` | yes | string |
| `copy_path` | `to` | yes | string |
| `coverage_read` | `path` | no | string |
| `create_directory` | `path` | yes | string |
| `create_file` | `content` | yes | string |
| `create_file` | `path` | yes | string |
| `create_new_jupyter_notebook` | `path` | yes | string |
| `create_skill` | `description` | no | string |
| `create_skill` | `instructions` | yes | string |
| `create_skill` | `name` | yes | string |
| `csv_parse` | `delimiter` | no | string |
| `csv_parse` | `header` | no | boolean |
| `csv_parse` | `limit` | no | integer |
| `csv_parse` | `offset` | no | integer |
| `csv_parse` | `path` | no | string |
| `csv_parse` | `text` | no | string |
| `debug_breakpoints` | `file` | no | string |
| `debug_breakpoints` | `line` | no | integer |
| `debug_variables` | `name` | no | string |
| `detect_secrets` | `path` | no | string |
| `detect_secrets` | `text` | no | string |
| `diff_files` | `context` | no | integer |
| `diff_files` | `path_a` | yes | string |
| `diff_files` | `path_b` | yes | string |
| `disk_usage` | `max_entries` | no | integer |
| `disk_usage` | `path` | no | string |
| `docx_create` | `content` | yes | string |
| `docx_create` | `path` | yes | string |
| `docx_create` | `title` | no | string |
| `docx_edit` | `content` | yes | string |
| `docx_edit` | `path` | yes | string |
| `edit_notebook_file` | `index` | no | string |
| `edit_notebook_file` | `path` | yes | string |
| `edit_notebook_file` | `source` | no | string |
| `file_search` | `path` | no | string |
| `file_search` | `query` | yes | string |
| `file_stat` | `path` | yes | string |
| `get_changed_files` | `repo_dir` | no | string |
| `get_errors` | `path` | no | string |
| `get_terminal_output` | `runs` | no | string |
| `git_branch` | `name` | no | string |
| `git_branch` | `repo_dir` | no | string |
| `git_checkpoint` | `message` | no | string |
| `git_checkpoint` | `repo_dir` | no | string |
| `git_conflict_resolve` | `file` | no | string |
| `git_conflict_resolve` | `files` | no | array |
| `git_conflict_resolve` | `repo_dir` | no | string |
| `git_diff` | `repo_dir` | no | string |
| `git_log` | `limit` | no | integer |
| `git_log` | `path` | no | string |
| `git_log` | `repo_dir` | no | string |
| `git_pull_rebase` | `repo_dir` | no | string |
| `git_restore` | `files` | yes | array |
| `git_restore` | `repo_dir` | no | string |
| `git_stash` | `message` | no | string |
| `git_stash` | `repo_dir` | no | string |
| `git_status` | `repo_dir` | no | string |
| `git_tag` | `message` | no | string |
| `git_tag` | `name` | no | string |
| `git_tag` | `repo_dir` | no | string |
| `github_repo` | `path` | no | string |
| `grep_replace_all` | `paths` | no | string |
| `grep_replace_all` | `root` | no | string |
| `grep_search` | `path` | yes | string |
| `image_convert` | `max_dimension` | no | integer |
| `image_convert` | `out_path` | yes | string |
| `image_convert` | `path` | yes | string |
| `image_ocr` | `max_dimension` | no | integer |
| `image_ocr` | `path` | yes | string |
| `insert_edit_into_file` | `new_string` | yes | string |
| `insert_edit_into_file` | `old_string` | yes | string |
| `insert_edit_into_file` | `path` | yes | string |
| `install_package` | `package` | yes | string |
| `install_package` | `project_dir` | no | string |
| `job_status` | `limit` | no | integer |
| `journal_write` | `note` | yes | string |
| `json_query` | `path` | no | string |
| `list_dir` | `path` | yes | string |
| `list_files` | `path` | yes | string |
| `lockfile_parse` | `limit` | no | integer |
| `lockfile_parse` | `offset` | no | integer |
| `lockfile_parse` | `package` | no | string |
| `lockfile_parse` | `path` | no | string |
| `media_info` | `path` | yes | string |
| `memory_search` | `limit` | no | integer |
| `memory_search` | `query` | no | string |
| `multi_replace_string_in_file` | `path` | yes | string |
| `npm_info` | `name` | yes | string |
| `plan` | `title` | no | string |
| `pptx_create` | `content` | yes | string |
| `pptx_create` | `path` | yes | string |
| `pypi_info` | `name` | yes | string |
| `read_file` | `path` | yes | string |
| `read_notebook_cell_output` | `index` | no | string |
| `read_notebook_cell_output` | `path` | yes | string |
| `read_project_structure` | `depth` | no | string |
| `read_project_structure` | `path` | no | string |
| `read_skill` | `name` | yes | string |
| `recall_context` | `limit` | no | integer |
| `recall_context` | `query` | no | string |
| `recall_output` | `limit` | no | integer |
| `recall_output` | `offset` | no | integer |
| `runTests` | `limit` | no | string |
| `runTests` | `query` | no | string |
| `run_in_terminal` | `command` | yes | string |
| `run_in_terminal` | `workdir` | no | string |
| `run_notebook_cell` | `index` | no | string |
| `run_notebook_cell` | `path` | yes | string |
| `run_vncode_command` | `command` | yes | string |
| `save_memory` | `category` | no | string |
| `save_memory` | `citation` | no | string |
| `search_conversation` | `limit` | no | integer |
| `search_conversation` | `query` | yes | string |
| `search_files` | `path` | yes | string |
| `search_history` | `limit` | no | integer |
| `search_history` | `query` | yes | string |
| `search_workspace_symbols` | `path` | no | string |
| `search_workspace_symbols` | `query` | yes | string |
| `semantic_search` | `path` | no | string |
| `semantic_search` | `query` | yes | string |
| `session_log` | `page` | no | integer |
| `task_plan` | `criteria` | no | array |
| `task_plan` | `evidence` | no | string |
| `task_plan` | `objective` | no | string |
| `task_plan` | `observations` | no | array |
| `task_plan` | `recovery` | no | string |
| `test_search` | `query` | yes | string |
| `tool_search` | `query` | yes | string |
| `update_identity` | `content` | yes | string |
| `upload_file` | `path` | yes | string |
| `video_frames` | `count` | no | integer |
| `video_frames` | `max_dimension` | no | integer |
| `video_frames` | `path` | yes | string |
| `view_image` | `path` | yes | string |
| `vncode_askQuestions` | `question` | yes | string |
| `vncode_get_confirmation` | `message` | yes | string |
| `vncode_get_confirmation_with_options` | `message` | yes | string |
| `web_fetch` | `url` | yes | string |
| `web_search` | `query` | yes | string |
| `xlsx_write` | `content` | yes | string |
| `xlsx_write` | `path` | yes | string |
| `zip_create` | `dest` | yes | string |
| `zip_create` | `sources` | yes | array |
| `zip_extract` | `archive` | yes | string |
| `zip_extract` | `dest` | no | string |
| `zip_list` | `archive` | yes | string |
| `zip_list` | `limit` | no | integer |
| `zip_list` | `offset` | no | integer |

## Suggested batches

If you want to spend the least prompt budget for the most reliability, take them in this order:

1. The 36 hard arguments. These are the ones a model cannot infer, and every one of them sits on a
   path that can touch the wrong file, record or account.
2. The 45 medium arguments, only for tools that are actually offered in the mode you use most.
3. The 152 easy arguments last, or never: 40 of them are `path`, which needs no help.

## Status 2026-12-04: the hard bucket is implemented

All 36 hard arguments across 31 tools now carry a description in `ToolRegistry.kt`, verified by
`ArgumentDescriptionCoverageTest`. The easy (152) and medium (45) buckets stay bare on purpose: the
measured cost is about a third of the declarations payload for blanket coverage, and only the hard
ones buy correctness. The 40 `path` arguments are the clearest example of a name that needs no help.
