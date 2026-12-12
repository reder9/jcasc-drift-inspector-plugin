package io.jenkins.plugins.jcascdrift.monitoring;

import hudson.Extension;
import hudson.model.AsyncPeriodicWork;
import hudson.model.TaskListener;
import io.jenkins.plugins.jcascdrift.configuration.JcascDriftGlobalConfiguration;
import io.jenkins.plugins.jcascdrift.model.DriftReport;
import io.jenkins.plugins.jcascdrift.service.JcascDriftService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Periodically inspects JCasC configuration drift in the background.
 */
@Extension
public class DriftCheckPeriodicWork extends AsyncPeriodicWork {

    private static final Logger LOGGER = Logger.getLogger(DriftCheckPeriodicWork.class.getName());
    private volatile long lastRunEpochMillis;

    public DriftCheckPeriodicWork() {
        super("Configuration as Code Drift Periodic Check");
    }

    @Override
    public long getRecurrencePeriod() {
        // Wake up every 5 minutes and check whether the configured interval has elapsed.
        return TimeUnit.MINUTES.toMillis(5);
    }

    @Override
    public long getInitialDelay() {
        return TimeUnit.MINUTES.toMillis(2);
    }

    @Override
    protected void execute(TaskListener listener) {
        JcascDriftGlobalConfiguration cfg = JcascDriftGlobalConfiguration.get();
        int intervalMinutes = cfg.getCheckIntervalMinutes();
        if (intervalMinutes <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        long intervalMs = TimeUnit.MINUTES.toMillis(intervalMinutes);
        if (lastRunEpochMillis > 0 && (now - lastRunEpochMillis) < intervalMs) {
            return;
        }
        lastRunEpochMillis = now;
        DriftReport report = JcascDriftService.get().runScan();
        if (report.isCascConfigured() && !report.getSummary().isInSync()) {
            LOGGER.info(() -> "Configuration as Code Drift detected "
                    + report.getSummary().getTotalManaged()
                    + " managed drift item(s).");
        }
    }
}
