import { Module } from '@nestjs/common';
import { GithubService } from './github.service';
import { ReposController } from './repos.controller';
import { ConnectorsModule } from '../connectors/connectors.module';

@Module({
  imports: [ConnectorsModule],
  providers: [GithubService],
  controllers: [ReposController],
})
export class ReposModule {}
