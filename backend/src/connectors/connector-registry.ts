export interface ConnectorDef {
  id: string;
  name: string;
  /**
   * 'oauth' (default) — browser consent flow, backend holds client_id/secret.
   * 'pat' — user pastes a personal API token; no OAuth app, no env vars needed.
   */
  authType: 'oauth' | 'pat';
  /**
   * G23 (2026-12-21): Codex's AppInfo carries a category, a developer, a website and a one-line
   * description, so its directory reads like a catalog rather than a list of names
   * (codex-rs/connectors/src/app_info.rs). These two are the part of that listing that is ours to
   * fill honestly: what the connector does, and the shelf it belongs on.
   */
  description: string;
  category: string;
  authUrl?: string;   // oauth only
  tokenUrl?: string;  // oauth only
  revokeUrl?: string; // oauth only
  defaultScope?: string; // oauth only; PAT rows store scope='pat'
  apiBase: string;
  clientIdEnv?: string;    // oauth only
  /** True when the provider requires PKCE (RFC 7636) on the authorize request. */
  pkce?: boolean;
  clientSecretEnv?: string; // oauth only
  extraAuthParams?: Record<string, string>;
  /**
   * How the code-for-token exchange (and refresh) talks to tokenUrl:
   * 'form'  — x-www-form-urlencoded body with client_id/secret (RFC 6749 default) — all standard providers.
   * 'json'  — JSON body with client_id/secret fields (Canva).
   * 'notion' — Authorization: Basic base64(id:secret) header + minimal JSON body (Notion).
   */
  tokenExchange?: 'form' | 'json' | 'notion';
  /** pat only — where the user creates the token */
  tokenHelpUrl?: string;
  /** pat only — expected token format hint shown in the paste dialog */
  tokenHint?: string;
}

/**
 * Real, working OAuth 2.0 config per connector. The backend is the confidential client — it
 * holds the client_secret and does the code-for-token exchange server-side, so the Android app
 * never touches a client secret. One shared redirect URI (/api/v1/connectors/callback) is used
 * for all of them; the target service is embedded in the signed `state` param, so only ONE
 * redirect URI needs registering per provider console.
 */
export const CONNECTORS: Record<string, ConnectorDef> = {
  gmail: {
    id: 'gmail',
    description: 'Read, search, send and label mail.', category: 'Communication', authType: 'oauth', name: 'Gmail',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    revokeUrl: 'https://oauth2.googleapis.com/revoke',
    defaultScope: 'https://www.googleapis.com/auth/gmail.modify https://www.googleapis.com/auth/userinfo.email',
    apiBase: 'https://gmail.googleapis.com/gmail/v1',
    clientIdEnv: 'GOOGLE_OAUTH_CLIENT_ID',
    clientSecretEnv: 'GOOGLE_OAUTH_CLIENT_SECRET',
    extraAuthParams: { access_type: 'offline', prompt: 'consent' },
  },
  gcalendar: {
    id: 'gcalendar',
    description: 'Read and create events and calendars.', category: 'Productivity', authType: 'oauth', name: 'Google Calendar',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    revokeUrl: 'https://oauth2.googleapis.com/revoke',
    defaultScope: 'https://www.googleapis.com/auth/calendar',
    apiBase: 'https://www.googleapis.com/calendar/v3',
    clientIdEnv: 'GOOGLE_OAUTH_CLIENT_ID',
    clientSecretEnv: 'GOOGLE_OAUTH_CLIENT_SECRET',
    extraAuthParams: { access_type: 'offline', prompt: 'consent' },
  },
  gdrive: {
    id: 'gdrive',
    description: 'List, search, download and upload files.', category: 'Files', authType: 'oauth', name: 'Google Drive',
    authUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenUrl: 'https://oauth2.googleapis.com/token',
    revokeUrl: 'https://oauth2.googleapis.com/revoke',
    defaultScope: 'https://www.googleapis.com/auth/drive',
    apiBase: 'https://www.googleapis.com/drive/v3',
    clientIdEnv: 'GOOGLE_OAUTH_CLIENT_ID',
    clientSecretEnv: 'GOOGLE_OAUTH_CLIENT_SECRET',
    extraAuthParams: { access_type: 'offline', prompt: 'consent' },
  },
  slack: {
    id: 'slack',
    description: 'Post messages, read channels and manage a workspace bot.', category: 'Communication', name: 'Slack', authType: 'oauth',
    authUrl: 'https://slack.com/oauth/v2/authorize',
    tokenUrl: 'https://slack.com/api/oauth.v2.access',
    // 2026-12-16 (owner request: "no limits, make it whole"): the full bot scope set —
    // every read and write Slack exposes to a bot token, not a curated subset. Channel and
    // private-channel management, DM and group-DM history, files, reactions, pins, bookmarks,
    // links, reminders, user groups and profiles are all requested.
    //
    // Two things a bot token cannot reach, so they are absent by nature rather than by choice:
    //  - search:read is a USER-token scope; this flow only asks for bot scopes.
    //  - admin.* scopes require an Enterprise Grid admin app, not a workspace OAuth app.
    //
    // EVERY scope below must also be ticked on the Slack app's Bot Token Scopes page. Slack
    // rejects an authorize request that asks for a scope the app was not granted, with
    // invalid_scope, before the consent screen is ever shown.
    defaultScope: 'app_mentions:read,bookmarks:read,bookmarks:write,channels:history,channels:manage,channels:read,chat:write,chat:write.customize,chat:write.public,dnd:read,emoji:read,files:read,files:write,groups:history,groups:read,groups:write,im:history,im:read,im:write,links:read,links:write,mpim:history,mpim:read,mpim:write,pins:read,pins:write,reactions:read,reactions:write,reminders:read,reminders:write,team:read,usergroups:read,usergroups:write,users:read,users:read.email,users.profile:read',
    apiBase: 'https://slack.com/api',
    clientIdEnv: 'SLACK_CLIENT_ID',
    clientSecretEnv: 'SLACK_CLIENT_SECRET',
  },
  github: {
    id: 'github',
    description: 'Repos, issues, pull requests, releases and Actions.', category: 'Developer tools', name: 'GitHub', authType: 'oauth',
    authUrl: 'https://github.com/login/oauth/authorize',
    tokenUrl: 'https://github.com/login/oauth/access_token',
    // GitHub classic OAuth Apps have no revoke-by-POST endpoint like Google/Slack — revoking
    // requires an authenticated DELETE to /applications/{client_id}/grant, which is a different
    // shape (Basic auth with client_id:client_secret) than the other connectors' revokeUrl flow.
    // Skip it: disconnect() will just delete our local row; the grant stays valid GitHub-side
    // until the user revokes it themselves from github.com/settings/applications.
    defaultScope: 'repo read:user codespace',
    apiBase: 'https://api.github.com',
    clientIdEnv: 'GITHUB_OAUTH_CLIENT_ID',
    clientSecretEnv: 'GITHUB_OAUTH_CLIENT_SECRET',
  },

  // ── Phase 1 PAT connectors (Item 4, approved 2026-09-07) ────────────────────
  // User-pasted personal API tokens. No OAuth app, no server env vars — the
  // user brings their own token; it is encrypted at rest like OAuth tokens.
  // All seven use 'Authorization: Bearer <token>' so proxyCall works unchanged.
  sentry: {
    id: 'sentry',
    description: 'Read issues, events and release health.', category: 'Monitoring', name: 'Sentry', authType: 'pat',
    apiBase: 'https://sentry.io/api/0',
    tokenHelpUrl: 'https://sentry.io/settings/account/api/auth-tokens/',
    tokenHint: 'sntrys_… (create with read scope)',
  },
  vercel: {
    id: 'vercel',
    description: 'Deployments, projects, domains and environment variables.', category: 'Deployment', name: 'Vercel', authType: 'pat',
    apiBase: 'https://api.vercel.com',
    tokenHelpUrl: 'https://vercel.com/account/tokens',
    tokenHint: 'personal access token',
  },
  cloudflare: {
    id: 'cloudflare',
    description: 'Zones, DNS records, Workers and cache.', category: 'Infrastructure', name: 'Cloudflare', authType: 'pat',
    apiBase: 'https://api.cloudflare.com/client/v4',
    tokenHelpUrl: 'https://dash.cloudflare.com/profile/api-tokens',
    tokenHint: 'API token (scoped, not the Global Key)',
  },
  posthog: {
    id: 'posthog',
    description: 'Events, insights, persons and feature flags.', category: 'Analytics', name: 'PostHog', authType: 'pat',
    // PostHog is regional; us is the default base — EU users pass full URLs in calls.
    apiBase: 'https://us.posthog.com',
    tokenHelpUrl: 'https://us.posthog.com/settings/personal-api-keys',
    tokenHint: 'phx_… personal API key',
  },
  stripe: {
    id: 'stripe',
    description: 'Customers, payments, invoices and products.', category: 'Payments', name: 'Stripe', authType: 'pat',
    apiBase: 'https://api.stripe.com',
    tokenHelpUrl: 'https://dashboard.stripe.com/apikeys',
    tokenHint: 'sk_test_… / sk_live_… restricted key',
  },
  railway: {
    id: 'railway',
    description: 'Projects, services, deployments and variables.', category: 'Deployment', name: 'Railway', authType: 'pat',
    // Railway's API is GraphQL: POST { "query": "..." } to /graphql.
    apiBase: 'https://backboard.railway.com',
    tokenHelpUrl: 'https://railway.com/account/tokens',
    tokenHint: 'personal access token',
  },
  render: {
    id: 'render',
    description: 'Services, deploys, logs and environment groups.', category: 'Deployment', name: 'Render', authType: 'pat',
    apiBase: 'https://api.render.com',
    tokenHelpUrl: 'https://dashboard.render.com/settings/api-keys',
    tokenHint: 'API key (rnd_…)',
  },

  // ── Phase 2 (Group A) OAuth2 connectors — approved 2026-09-07 ─────────────
  // Standard authorization-code flow against the shared redirect URI
  // https://codespace-ide-backend.onrender.com/api/v1/connectors/callback
  // Rows stay "Not set up yet" until the client id/secret env vars are set.
  gitlab: {
    id: 'gitlab',
    description: 'Projects, merge requests, pipelines and issues.', category: 'Developer tools', name: 'GitLab', authType: 'oauth',
    authUrl: 'https://gitlab.com/oauth/authorize',
    tokenUrl: 'https://gitlab.com/oauth/token',
    revokeUrl: 'https://gitlab.com/oauth/revoke',
    defaultScope: 'api',
    apiBase: 'https://gitlab.com/api/v4',
    clientIdEnv: 'GITLAB_OAUTH_CLIENT_ID',
    clientSecretEnv: 'GITLAB_OAUTH_CLIENT_SECRET',
  },
  notion: {
    id: 'notion',
    description: 'Search pages, read and write databases and blocks.', category: 'Productivity', name: 'Notion', authType: 'oauth',
    // Notion uses no scope param (integration capabilities are set in the
    // Notion console) and a NONSTANDARD exchange: Basic-auth header + JSON body.
    authUrl: 'https://api.notion.com/v1/oauth/authorize',
    tokenUrl: 'https://api.notion.com/v1/oauth/token',
    apiBase: 'https://api.notion.com/v1',
    defaultScope: '',
    clientIdEnv: 'NOTION_OAUTH_CLIENT_ID',
    clientSecretEnv: 'NOTION_OAUTH_CLIENT_SECRET',
    tokenExchange: 'notion',
  },
  figma: {
    id: 'figma',
    description: 'Read files, comments and exported assets.', category: 'Design', name: 'Figma', authType: 'oauth',
    authUrl: 'https://www.figma.com/oauth',
    // 2026-12-16: www.figma.com/api/oauth/token returns "Not Found" for every request, so the
    // code exchange could never succeed even after consent. The real endpoint is on the API host.
    tokenUrl: 'https://api.figma.com/v1/oauth/token',
    defaultScope: 'current_user:read file_content:read file_metadata:read '
      + 'file_comments:read file_comments:write file_versions:read '
      + 'file_dev_resources:read file_dev_resources:write '
      + 'folders:read folder_metadata:read '
      + 'library_assets:read library_content:read team_library_content:read '
      + 'webhooks:read webhooks:write',
    apiBase: 'https://api.figma.com/v1',
    clientIdEnv: 'FIGMA_OAUTH_CLIENT_ID',
    clientSecretEnv: 'FIGMA_OAUTH_CLIENT_SECRET',
  },
  linear: {
    id: 'linear',
    description: 'Issues, projects, cycles and teams.', category: 'Project management', name: 'Linear', authType: 'oauth',
    authUrl: 'https://linear.app/oauth/authorize',
    tokenUrl: 'https://api.linear.app/oauth/token',
    // 2026-12-16: Linear has only six scopes: read, write, issues:create, comments:create,
    // timeSchedule:write, admin. The previous list asked for issues:read/update/delete and
    // comments:read/update/delete, none of which exist, and joined them with spaces where
    // Linear documents a comma-separated list. `read` and `write` already cover reading,
    // creating, updating and deleting issues and comments.
    defaultScope: 'read,write',
    apiBase: 'https://api.linear.app', // GraphQL — POST { "query": "…" } to /
    clientIdEnv: 'LINEAR_OAUTH_CLIENT_ID',
    clientSecretEnv: 'LINEAR_OAUTH_CLIENT_SECRET',
  },
  jira: {
    id: 'jira',
    description: 'Issues, sprints, boards and comments.', category: 'Project management', name: 'Jira', authType: 'oauth',
    // Atlassian 3LO: audience param required on authorize; Bearer works for calls.
    authUrl: 'https://auth.atlassian.com/authorize',
    tokenUrl: 'https://auth.atlassian.com/oauth/token',
    defaultScope: 'read:jira-user read:jira-work write:jira-work '
      + 'manage:jira-project offline_access',
    apiBase: 'https://api.atlassian.com',
    clientIdEnv: 'JIRA_OAUTH_CLIENT_ID',
    clientSecretEnv: 'JIRA_OAUTH_CLIENT_SECRET',
    extraAuthParams: { audience: 'api.atlassian.com', prompt: 'consent' },
  },
  discord: {
    id: 'discord',
    description: 'Send messages, read channels and manage a bot.', category: 'Communication', name: 'Discord', authType: 'oauth',
    authUrl: 'https://discord.com/oauth2/authorize',
    tokenUrl: 'https://discord.com/api/oauth2/token',
    revokeUrl: 'https://discord.com/api/oauth2/token/revoke',
    defaultScope: 'identify email guilds guilds.members.read',
    apiBase: 'https://discord.com/api/v10',
    clientIdEnv: 'DISCORD_OAUTH_CLIENT_ID',
    clientSecretEnv: 'DISCORD_OAUTH_CLIENT_SECRET',
    extraAuthParams: { prompt: 'consent' }, // refresh tokens need re-consent on Discord
  },
  canva: {
    id: 'canva',
    description: 'Read designs and export them as files.', category: 'Design', name: 'Canva', authType: 'oauth',
    // 2026-12-16: the Connect API lives under /rest/v1, not /api/v1, and its token endpoint
    // takes a FORM body. Probed directly against Canva:
    //   POST /api/v1/oauth/token  -> 404 endpoint_not_found
    //   POST /rest/v1/oauth/token with application/json -> 400 invalid_header_value
    //   POST /rest/v1/oauth/token form-encoded          -> 401 on bad credentials, i.e. accepted
    // The old JSON comment here was simply wrong and produced the 404 after consent.
    authUrl: 'https://www.canva.com/api/oauth/authorize',
    tokenUrl: 'https://api.canva.com/rest/v1/oauth/token',
    // 2026-12-16: settled from the Developer Portal's own Authorization URL generator, which
    // builds an authorize URL from this client's configuration. Its scope= parameter is the
    // authoritative list of what the client may request, and it does NOT contain openid or
    // email. Those two were the whole cause of "invalid_scope — Requested scopes are not
    // allowed for this client": a Canva REST integration is not an OpenID Connect client.
    //
    // The generator does list comment:read/write and design:content:read/write, so the earlier
    // trims are reverted here — they were guesses at a grant problem that never existed.
    // Every scope below appears verbatim in the generated URL.
    defaultScope: 'profile:read design:meta:read design:content:read design:content:write '
      + 'asset:read asset:write folder:read folder:write comment:read comment:write',
    apiBase: 'https://api.canva.com/rest/v1',
    // Canva's docs are explicit: the authorize URL MUST carry code_challenge and
    // code_challenge_method. Without them Canva answers 400 before any consent screen.
    pkce: true,
    clientIdEnv: 'CANVA_OAUTH_CLIENT_ID',
    clientSecretEnv: 'CANVA_OAUTH_CLIENT_SECRET',
    tokenExchange: 'form',
  },
  huggingface: {
    id: 'huggingface',
    description: 'Models, datasets and Spaces metadata.', category: 'AI', name: 'Hugging Face', authType: 'oauth',
    authUrl: 'https://huggingface.co/oauth/authorize',
    tokenUrl: 'https://huggingface.co/oauth/token',
    revokeUrl: 'https://huggingface.co/oauth/revoke',
    // 2026-12-16: read-mcp IS valid. Hugging Face's docs page lists 19 scopes and omits it,
    // but the HF app settings page shows "Read your MCP settings" as a grantable scope, and
    // the owner's CodeSpace IDE Connect app has it enabled. Restored so the request matches
    // the app configuration exactly; an unrequested-but-enabled scope is harmless, a
    // requested-but-unsupported one fails the whole authorize.
    defaultScope: 'openid profile email manage-repos write-discussions '
      + 'write-collections inference-api jobs write-endpoints webhooks '
      + 'read-billing read-memberships read-mcp',
    apiBase: 'https://huggingface.co/api',
    clientIdEnv: 'HUGGINGFACE_OAUTH_CLIENT_ID',
    clientSecretEnv: 'HUGGINGFACE_OAUTH_CLIENT_SECRET',
  },
};
