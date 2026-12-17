import { Module } from '@nestjs/common';
import { TypeOrmModule } from '@nestjs/typeorm';
import { User } from '../users/user.entity';
import { RefreshToken } from '../auth/refresh-token.entity';
import { Project } from '../projects/project.entity';

@Module({
  imports: [
    TypeOrmModule.forRootAsync({
      useFactory: () => ({
        type: 'postgres' as const,
        url: process.env.DATABASE_URL,
        entities: [User, RefreshToken, Project],
        // 2026-12-15 (owner): this line took the whole service down, verified from the Render logs.
        // TYPEORM_SYNCHRONIZE=true was set on Render as "safe for this project" and it was not: sync
        // ran on every boot, TypeORM tried to add columns to a table that already held 1,600 (the
        // Postgres hard cap), Nest exited 1, and Render restarted the instance every ~90 seconds.
        // The Connectors Hub and the Connect button both call this backend, which is why both hung.
        // Schema sync now runs in local development only and never in production, whatever the
        // environment variable says; migrations are the path for a production schema change.
        synchronize: process.env.NODE_ENV !== 'production' && process.env.RENDER === undefined,
        autoLoadEntities: true,
        ssl: process.env.NODE_ENV === 'production' ? { rejectUnauthorized: false } : false,
        retryAttempts: 3,
        retryDelay: 2000,
        connectTimeoutMS: 10000,
        keepConnectionAlive: true,
      }),
    }),
  ],
})
export class DatabaseModule {}
