import { BadRequestException, Injectable, NotFoundException, UnauthorizedException } from '@nestjs/common';
import { InjectRepository } from '@nestjs/typeorm';
import { Repository } from 'typeorm';
import { JwtService } from '@nestjs/jwt';
import { ConnectorToken } from './connector-token.entity';
import { CONNECTORS } from './connector-registry';
import { encrypt, decrypt } from './crypto.util';
import { createHash, randomBytes } from 'crypto';

const CALLBACK_PATH = '/api/v1/connectors/callback';
const STATE_SECRET = () => process.env.JWT_SECRET || 'dev_secret';

function publicBaseUrl(): string {
  return process.env.PUBLIC_BASE_URL
    || (process.env.RAILWAY_PUBLIC_DOMAIN ? `https://${process.env.RAILWAY_PUBLIC_DOMAIN}` : 'http://localhost:8080');
}

/**
 * PKCE (RFC 7636) verifier store, keyed by the state nonce.
 *
 * Canva requires code_challenge on the authorize URL and code_verifier on the token
 * exchange. The verifier must never travel in the state parameter — Canva's docs say so
 * explicitly, because state is echoed back in the redirect and lands in browser history.
 * It lives here instead, keyed by the nonce that IS in the signed state, and is deleted
 * the moment it is redeemed so a replayed callback cannot reuse it.
 *
 * Ten minutes matches the state token's own lifetime. A server restart inside that window
 * loses the verifier, and the callback then asks the user to connect again rather than
 * failing silently.
 */
const PKCE_TTL_MS = 10 * 60 * 1000;
const PKCE_VERIFIERS = new Map<string, { verifier: string; expires: number }>();

function putVerifier(nonce: string, verifier: string): void {
  const now = Date.now();
  for (const [key, held] of PKCE_VERIFIERS) if (held.expires < now) PKCE_VERIFIERS.delete(key);
  PKCE_VERIFIERS.set(nonce, { verifier, expires: now + PKCE_TTL_MS });
}

function takeVerifier(nonce?: string): string | undefined {
  if (!nonce) return undefined;
  const held = PKCE_VERIFIERS.get(nonce);
  PKCE_VERIFIERS.delete(nonce);
  if (!held || held.expires < Date.now()) return undefined;
  return held.verifier;
}

function pkcePair(): { verifier: string; challenge: string } {
  const verifier = randomBytes(96).toString('base64url');
  const challenge = createHash('sha256').update(verifier).digest('base64url');
  return { verifier, challenge };
}

@Injectable()
export class ConnectorsService {
  constructor(
    @InjectRepository(ConnectorToken) private readonly repo: Repository<ConnectorToken>,
    private readonly jwt: JwtService,
  ) {}

  async statusForUser(ownerId: string) {
    const rows = await this.repo.find({ where: { ownerId } });
    const byService = new Map(rows.map((r) => [r.service, r]));
    return Object.values(CONNECTORS).map((c) => ({
      id: c.id,
      name: c.name,
      connected: byService.has(c.id),
      configured: c.authType === 'pat' ? true : !!(c.clientIdEnv && process.env[c.clientIdEnv]),
      scope: byService.get(c.id)?.scope ?? null,
      authType: c.authType,
      // G23: the listing fields, so the sheet can read like a directory instead of a list.
      description: c.description,
      category: c.category,
      tokenHelpUrl: c.tokenHelpUrl ?? null,
      tokenHint: c.tokenHint ?? null,
    }));
  }

  getAuthUrl(ownerId: string, service: string): string {
    const conn = CONNECTORS[service];
    if (!conn) throw new BadRequestException(`Unknown connector: ${service}`);
    if (conn.authType !== 'oauth' || !conn.authUrl || !conn.clientIdEnv) {
      throw new BadRequestException(
        `${conn.name} connects with an API token — paste it in the app's Connectors Hub instead.`,
      );
    }
    const clientId = process.env[conn.clientIdEnv];
    if (!clientId) {
      throw new BadRequestException(
        `${conn.name} isn't configured on the server yet (missing ${conn.clientIdEnv}). Ask the owner to add it.`,
      );
    }

    const nonce = randomBytes(18).toString('base64url');
    const state = this.jwt.sign(
      { ownerId, service, nonce },
      { secret: STATE_SECRET(), expiresIn: '10m' },
    );

    // Providers that mandate PKCE (Canva) get a fresh verifier per request; the challenge
    // is its SHA-256 in URL-safe base64, and the verifier waits in PKCE_VERIFIERS for the
    // callback to redeem it.
    const pkce = conn.pkce ? pkcePair() : undefined;
    if (pkce) putVerifier(nonce, pkce.verifier);

    const params = new URLSearchParams({
      client_id: clientId,
      redirect_uri: `${publicBaseUrl()}${CALLBACK_PATH}`,
      response_type: 'code',
      scope: conn.defaultScope ?? '',
      state,
      ...(pkce ? { code_challenge: pkce.challenge, code_challenge_method: 'S256' } : {}),
      ...(conn.extraAuthParams ?? {}),
    });
    return `${conn.authUrl}?${params.toString()}`;
  }

  async handleCallback(
    code?: string,
    state?: string,
    error?: string,
    errorDescription?: string,
  ): Promise<{ ok: boolean; message: string }> {
    // 2026-12-16: a refusal's real cause is in error_description. Reporting only the code
    // ('invalid_scope') never names WHICH scope was refused, which is why Canva kept failing
    // blind through several attempts.
    if (error) {
      const detail = errorDescription ? ` — ${errorDescription}` : '';
      return { ok: false, message: `Authorization was denied (${error}${detail}).` };
    }
    if (!code || !state) return { ok: false, message: 'Missing authorization code — please try connecting again from the app.' };

    let payload: any;
    try {
      payload = this.jwt.verify(state, { secret: STATE_SECRET() });
    } catch {
      return { ok: false, message: 'This link expired or is invalid. Please try connecting again from the app.' };
    }
    const { ownerId, service } = payload;
    const conn = CONNECTORS[service];
    if (!conn) return { ok: false, message: `Unknown connector: ${service}` };

    const clientId = conn.clientIdEnv ? process.env[conn.clientIdEnv] : undefined;
    const clientSecret = conn.clientSecretEnv ? process.env[conn.clientSecretEnv] : undefined;
    if (!clientId || !clientSecret || !conn.tokenUrl) {
      return { ok: false, message: `${conn.name} isn't fully configured on the server.` };
    }

    const redirectUri = `${publicBaseUrl()}${CALLBACK_PATH}`;

    // PKCE: the verifier was parked at authorize time under this nonce. One use only.
    const codeVerifier = conn.pkce ? takeVerifier(payload.nonce) : undefined;
    if (conn.pkce && !codeVerifier) {
      return {
        ok: false,
        message: `${conn.name} needs a fresh sign-in — tap Connect again from the app.`,
      };
    }

    // Phase 2: providers differ in how the exchange must be sent.
    //  - form (default): x-www-form-urlencoded body with client credentials
    //  - json (Canva):   JSON body with client credentials in fields
    //  - notion:         Authorization: Basic base64(id:secret) header + JSON body
    let resp: Response;
    if (conn.tokenExchange === 'notion') {
      resp = await fetch(conn.tokenUrl, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json',
          Authorization: `Basic ${Buffer.from(`${clientId}:${clientSecret}`).toString('base64')}`,
        },
        body: JSON.stringify({ grant_type: 'authorization_code', code, redirect_uri: redirectUri }),
      });
    } else if (conn.tokenExchange === 'json') {
      resp = await fetch(conn.tokenUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({
          grant_type: 'authorization_code',
          client_id: clientId,
          client_secret: clientSecret,
          code,
          redirect_uri: redirectUri,
          ...(codeVerifier ? { code_verifier: codeVerifier } : {}),
        }),
      });
    } else {
      const body = new URLSearchParams({
        client_id: clientId,
        client_secret: clientSecret,
        code,
        grant_type: 'authorization_code',
        redirect_uri: redirectUri,
      });
      // PKCE providers on the form path (Canva) need the verifier in the body, same as the
      // JSON path. Without it Canva answers invalid_grant even though the code is good.
      if (codeVerifier) body.set('code_verifier', codeVerifier);
      resp = await fetch(conn.tokenUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' },
        body,
      });
    }
    const json: any = await resp.json().catch(() => ({}));

    // Slack's "Sign in with Slack" nests the user token under authed_user; normalize both shapes.
    const accessToken = json.access_token ?? json.authed_user?.access_token;
    const refreshToken = json.refresh_token ?? null;
    const expiresIn = json.expires_in ?? null;
    const scope = json.scope ?? conn.defaultScope ?? 'oauth';

    if (!resp.ok || !accessToken) {
      return {
        ok: false,
        message: json.error_description || json.error || `Failed to connect ${conn.name} (HTTP ${resp.status}).`,
      };
    }

    const existing = await this.repo.findOne({ where: { ownerId, service } });
    const entity: Partial<ConnectorToken> = {
      ownerId,
      service,
      accessTokenEnc: encrypt(accessToken),
      refreshTokenEnc: refreshToken ? encrypt(refreshToken) : existing?.refreshTokenEnc,
      expiresAt: expiresIn ? new Date(Date.now() + expiresIn * 1000) : undefined,
      scope,
    };
    if (existing) {
      await this.repo.update({ id: existing.id }, entity);
    } else {
      await this.repo.save(this.repo.create(entity));
    }
    return { ok: true, message: `${conn.name} connected! You can close this tab and go back to the app.` };
  }

  /**
   * Phase 1 (Item 4): store a user-pasted personal API token for a PAT-type
   * connector. Encrypted at rest exactly like OAuth tokens. PATs don't expire,
   * so no expiresAt/refresh token is stored; scope is marked 'pat'.
   */
  async savePat(ownerId: string, service: string, pat: string): Promise<{ ok: boolean; message: string }> {
    const conn = CONNECTORS[service];
    if (!conn) throw new BadRequestException(`Unknown connector: ${service}`);
    if (conn.authType !== 'pat') {
      throw new BadRequestException(`${conn.name} connects via OAuth sign-in, not a pasted token.`);
    }
    const trimmed = (pat ?? '').trim();
    if (trimmed.length < 8) {
      throw new BadRequestException('That token looks too short — paste the full API token.');
    }
    const entity: Partial<ConnectorToken> = {
      ownerId,
      service,
      accessTokenEnc: encrypt(trimmed),
      refreshTokenEnc: undefined,
      expiresAt: undefined,
      scope: 'pat',
    };
    const existing = await this.repo.findOne({ where: { ownerId, service } });
    if (existing) {
      await this.repo.update({ id: existing.id }, entity);
    } else {
      await this.repo.save(this.repo.create(entity));
    }
    return { ok: true, message: `${conn.name} connected.` };
  }

  /**
   * Public entry point for other modules (e.g. ReposController) that need a raw, valid access
   * token for a connected service instead of going through proxyCall. Handles refresh
   * transparently, same as proxyCall does internally.
   */
  async getAccessTokenForService(ownerId: string, service: string): Promise<string> {
    return this.getValidAccessToken(ownerId, service);
  }

  private async getValidAccessToken(ownerId: string, service: string): Promise<string> {
    const conn = CONNECTORS[service];
    if (!conn) throw new BadRequestException(`Unknown connector: ${service}`);
    const row = await this.repo.findOne({ where: { ownerId, service } });
    if (!row) throw new NotFoundException(`${conn.name} is not connected. Connect it first.`);

    // PAT-type connectors: token never expires, there is no refresh flow.
    if (conn.authType === 'pat') return decrypt(row.accessTokenEnc);
    const isExpired = row.expiresAt && row.expiresAt.getTime() < Date.now() + 60_000;
    if (!isExpired) return decrypt(row.accessTokenEnc);
    if (!row.refreshTokenEnc) return decrypt(row.accessTokenEnc); // no refresh token available — best effort

    const clientId = conn.clientIdEnv ? process.env[conn.clientIdEnv] : undefined;
    const clientSecret = conn.clientSecretEnv ? process.env[conn.clientSecretEnv] : undefined;
    if (!conn.tokenUrl || !clientId || !clientSecret) {
      throw new UnauthorizedException(`${conn.name} session expired and couldn't be refreshed. Reconnect it.`);
    }
    const refreshToken = decrypt(row.refreshTokenEnc);
    // Phase 2: honor the connector's exchange style on refresh too.
    // (Notion never gets here — its tokens don't expire and no refresh token is stored.)
    let resp: Response;
    if (conn.tokenExchange === 'json') {
      resp = await fetch(conn.tokenUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({
          grant_type: 'refresh_token',
          client_id: clientId,
          client_secret: clientSecret,
          refresh_token: refreshToken,
        }),
      });
    } else if (conn.tokenExchange === 'notion') {
      // Notion has no refresh-token grant — treat like an expiring PAT: return best effort.
      return decrypt(row.accessTokenEnc);
    } else {
      const body = new URLSearchParams({
        client_id: clientId,
        client_secret: clientSecret,
        refresh_token: refreshToken,
        grant_type: 'refresh_token',
      });
      resp = await fetch(conn.tokenUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' },
        body,
      });
    }
    const json: any = await resp.json().catch(() => ({}));
    if (!resp.ok || !json.access_token) {
      throw new UnauthorizedException(`${conn.name} session expired and couldn't refresh. Reconnect it.`);
    }
    // Some providers (Canva, Atlassian) ROTATE refresh tokens — persist the new one.
    await this.repo.update(
      { id: row.id },
      {
        accessTokenEnc: encrypt(json.access_token),
        refreshTokenEnc: json.refresh_token ? encrypt(json.refresh_token) : row.refreshTokenEnc,
        expiresAt: json.expires_in ? new Date(Date.now() + json.expires_in * 1000) : undefined,
      },
    );
    return json.access_token;
  }

  async proxyCall(ownerId: string, service: string, method: string, path: string, body?: any) {
    const conn = CONNECTORS[service];
    if (!conn) throw new BadRequestException(`Unknown connector: ${service}`);
    const token = await this.getValidAccessToken(ownerId, service);

    const upper = method.toUpperCase();
    // 2026-12-17 (owner): "the connectors all returned errors". They did, and it was ours:
    // the model sometimes sends a body alongside a GET, and undici refuses that with
    // "TypeError: Request with GET/HEAD method cannot have body", which surfaced to the owner as
    // our 500 INTERNAL while the copilot blamed the provider. A GET has no body, so the scalar
    // fields of that body become query parameters instead - the intent survives, the request is
    // legal, and a read can no longer fail on how the caller phrased it.
    const hasBody = upper !== 'GET' && upper !== 'HEAD' && !!body;
    let url = path.startsWith('http') ? path : `${conn.apiBase}${path.startsWith('/') ? '' : '/'}${path}`;
    if (!hasBody && body && typeof body === 'object' && upper !== 'HEAD') {
      const qs = new URLSearchParams();
      for (const [k, v] of Object.entries(body as Record<string, unknown>)) {
        if (v === null || v === undefined) continue;
        if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') {
          qs.append(k, String(v));
        }
      }
      const extra = qs.toString();
      if (extra) url += (url.includes('?') ? '&' : '?') + extra;
    }
    const resp = await fetch(url, {
      method: upper,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(hasBody ? { 'Content-Type': 'application/json' } : {}),
      },
      body: hasBody ? JSON.stringify(body) : undefined,
    });
    const text = await resp.text();
    let data: any;
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
    return { status: resp.status, data };
  }

  async disconnect(ownerId: string, service: string) {
    const conn = CONNECTORS[service];
    if (!conn) throw new BadRequestException(`Unknown connector: ${service}`);
    // PAT tokens cannot be revoked remotely by us — deleting the row is the whole
    // disconnect; the user deletes the token in the provider dashboard if desired.
    const row = await this.repo.findOne({ where: { ownerId, service } });
    if (!row) return { disconnected: false };

    if (conn.revokeUrl) {
      try {
        await fetch(conn.revokeUrl, {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({ token: decrypt(row.accessTokenEnc) }),
        });
      } catch {
        /* best-effort revoke — ignore failures */
      }
    }
    await this.repo.delete({ id: row.id });
    return { disconnected: true };
  }
}
