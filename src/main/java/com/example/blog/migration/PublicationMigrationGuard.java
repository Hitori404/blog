package com.example.blog.migration;

import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.stereotype.Component;

/** Spring 启动迁移与离线 init 必须保持同一事务边界，防止配置覆盖后单独提交 V7。 */
@Component
public class PublicationMigrationGuard implements FlywayConfigurationCustomizer {
    /** 在执行任何迁移前拒绝可能丢失 V6 公开清单的启动参数。 */
    @Override
    public void customize(FluentConfiguration configuration) {
        if (!configuration.isGroup() || !configuration.isExecuteInTransaction()
                || !configuration.isValidateOnMigrate() || configuration.isSkipDefaultCallbacks()
                || configuration.getTarget().compareTo(MigrationVersion.fromVersion("8")) < 0) {
            throw new IllegalStateException("文章迁移要求校验历史、启用回调并在同一事务内升级至 V8 或以上");
        }
    }
}
