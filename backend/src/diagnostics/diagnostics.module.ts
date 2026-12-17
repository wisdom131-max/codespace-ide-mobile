import { Module } from '@nestjs/common';
import { DiagnosticsController } from './diagnostics.controller';

/** 2026-12-17: the turn ledger's receiving end. No providers: it holds only a bounded ring. */
@Module({ controllers: [DiagnosticsController] })
export class DiagnosticsModule {}
