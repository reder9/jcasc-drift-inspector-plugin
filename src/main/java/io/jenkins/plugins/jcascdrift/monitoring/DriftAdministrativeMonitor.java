package io.jenkins.plugins.jcascdrift.monitoring;

import hudson.Extension;
import hudson.model.AdministrativeMonitor;
import io.jenkins.plugins.jcascdrift.configuration.JcascDriftGlobalConfiguration;
import io.jenkins.plugins.jcascdrift.model.DriftReport;
import io.jenkins.plugins.jcascdrift.service.JcascDriftService;

/**
 * Surfaces a non-intrusive Manage Jenkins administrative alert when managed JCasC
 * configuration drift is detected.
 */
@Extension
public class DriftAdministrativeMonitor extends AdministrativeMonitor {

    public DriftAdministrativeMonitor() {
        super("configurationAsCodeDrift");
    }

    @Override
    public String getDisplayName() {
        return "Configuration as Code Drift";
    }

    @Override
    public boolean isActivated() {
        if (!JcascDriftGlobalConfiguration.get().isEnableAdministrativeMonitor()) {
            return false;
        }
        DriftReport latest = JcascDriftService.get().getLatestReport();
        return latest != null
                && latest.isCascConfigured()
                && !latest.getSummary().isInSync();
    }

    public int getManagedDriftCount() {
        DriftReport latest = JcascDriftService.get().getLatestReport();
        return latest != null ? latest.getSummary().getTotalManaged() : 0;
    }

    public int getHighSeverityCount() {
        DriftReport latest = JcascDriftService.get().getLatestReport();
        return latest != null ? latest.getSummary().getHighSeverity() : 0;
    }
}
