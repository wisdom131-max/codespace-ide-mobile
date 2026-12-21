export interface ConnectorDef {
    id: string;
    name: string;
    authType: 'oauth' | 'pat';
    authUrl?: string;
    tokenUrl?: string;
    revokeUrl?: string;
    defaultScope?: string;
    apiBase: string;
    clientIdEnv?: string;
    pkce?: boolean;
    clientSecretEnv?: string;
    extraAuthParams?: Record<string, string>;
    tokenExchange?: 'form' | 'json' | 'notion';
    tokenHelpUrl?: string;
    tokenHint?: string;
}
export declare const CONNECTORS: Record<string, ConnectorDef>;
