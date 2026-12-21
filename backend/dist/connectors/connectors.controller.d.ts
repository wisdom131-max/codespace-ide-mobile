import type { Response } from 'express';
import { ConnectorsService } from './connectors.service';
export declare class ConnectorsController {
    private readonly connectors;
    constructor(connectors: ConnectorsService);
    status(req: any): Promise<{
        id: string;
        name: string;
        connected: boolean;
        configured: boolean;
        scope: string | null;
        authType: "oauth" | "pat";
        tokenHelpUrl: string | null;
        tokenHint: string | null;
    }[]>;
    authUrl(req: any, service: string): {
        authUrl: string;
    };
    callback(code: string, state: string, error: string, errorDescription: string, res: Response): Promise<void>;
    savePat(req: any, service: string, body: {
        pat: string;
    }): Promise<{
        ok: boolean;
        message: string;
    }>;
    call(req: any, service: string, body: {
        method: string;
        path: string;
        body?: any;
    }): Promise<{
        status: number;
        data: any;
    }>;
    disconnect(req: any, service: string): Promise<{
        disconnected: boolean;
    }>;
}
