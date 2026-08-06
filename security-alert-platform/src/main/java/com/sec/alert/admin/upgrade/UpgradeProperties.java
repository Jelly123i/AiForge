package com.sec.alert.admin.upgrade;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "platform.maintenance.upgrade")
public class UpgradeProperties {
    private String currentVersion = "V1.0.0";
    private boolean requireSignature;
    private String publicKeyPath = "";
    private boolean dispatcherEnabled;
    private boolean databaseBackupEnabled;
    private long maxPackageBytes = 2L * 1024 * 1024 * 1024;
    private long maxWebBytes = 4L * 1024 * 1024 * 1024;
    private int maxWebEntries = 20_000;
    private long minimumFreeBytes = 1024L * 1024 * 1024;
    private String versionFile = "";
    private String heartbeatFile = "";
    private long heartbeatMaxAgeSeconds = 120;
}
