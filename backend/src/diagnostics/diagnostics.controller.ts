import {
  BadRequestException,
  Body,
  Controller,
  ForbiddenException,
  Get,
  Header,
  Logger,
  Post,
  Query,
} from '@nestjs/common';

/**
 * 2026-12-17 (owner decision "C"): the receiving end of the app's turn ledger.
 *
 * The app writes one JSON object per turn. This controller keeps the newest few in memory and logs
 * a one-line summary, so behaviour can be watched as it happens and the full record can be pulled
 * as one document for the comparison.
 *
 * Deliberate choices:
 *  - POST is unauthenticated. The whole point is to observe the app when something else is broken,
 *    and a trace that only arrives while auth works would miss exactly the failures worth seeing.
 *    It is bounded instead: 8 KB per line, 500 lines kept, and the app-wide throttle still applies.
 *  - GET is NOT open. A trace carries the owner's own messages, so reading it requires a token that
 *    lives in the environment. With no token configured, GET refuses rather than exposing anything.
 *  - The ring is in memory, so a deploy clears it. That is the honest limit of this route: the
 *    device keeps seven days, and this is the live window, not the archive.
 */
@Controller('diagnostics')
export class DiagnosticsController {
  private readonly log = new Logger('TurnTrace');

  private static readonly MAX_LINES = 500;
  private static readonly MAX_LINE_BYTES = 8_192;
  private static ring: string[] = [];

  @Post('trace')
  accept(@Body() body: unknown): { accepted: boolean; kept: number } {
    const line = typeof body === 'string' ? body : JSON.stringify(body ?? null);
    if (!line || line === 'null' || line === '{}') {
      throw new BadRequestException('trace line missing');
    }
    if (Buffer.byteLength(line, 'utf8') > DiagnosticsController.MAX_LINE_BYTES) {
      throw new BadRequestException('trace line too large');
    }
    const t = (body ?? {}) as Record<string, unknown>;
    const cost = (t.cost ?? {}) as Record<string, unknown>;
    // A summary, not the whole line: the logs stay readable and the content stays retrievable.
    this.log.log(
      'turn=' +
        String(t.turn ?? '?') +
        ' finish=' +
        String(t.finish ?? '?') +
        ' tools=' +
        String(cost.toolCalls ?? 0) +
        ' chars=' +
        String(cost.replyChars ?? 0),
    );
    DiagnosticsController.ring.push(line);
    while (DiagnosticsController.ring.length > DiagnosticsController.MAX_LINES) {
      DiagnosticsController.ring.shift();
    }
    return { accepted: true, kept: DiagnosticsController.ring.length };
  }

  @Get('trace')
  @Header('Content-Type', 'application/x-ndjson')
  all(@Query('token') token?: string): string {
    const expected = process.env.DIAG_TRACE_TOKEN ?? '';
    if (expected.length < 16) {
      throw new ForbiddenException('trace read is not configured on this server');
    }
    if (token !== expected) {
      throw new ForbiddenException('trace read requires the token');
    }
    return DiagnosticsController.ring.length
      ? DiagnosticsController.ring.join('\n') + '\n'
      : '';
  }
}
