# JCasC Drift Inspector Plugin

Detects, visualizes, and helps reconcile configuration drift between declarative [Jenkins Configuration as Code (JCasC)](https://plugins.jenkins.io/configuration-as-code/) YAML files and the live running Jenkins controller.

## Screenshots

### Drift Explorer — Live Configuration Drift Detected
Expandable side-by-side **Declared (JCasC YAML)** vs **Live (Running Controller)** diffs with type/severity badges, search & filtering, and one-click **Ignore Path** rules:

![JCasC Drift Inspector — Drift Detected](docs/images/drift-detected.png)

### Reconciliation Patch (YAML)
Generates a minimal, copy-pasteable JCasC YAML snippet containing only the drifted managed values (with sensitive fields automatically redacted):

![JCasC Drift Inspector — Reconciliation Patch YAML](docs/images/reconciliation-patch.png)

### Controller In Sync
Clean zero-noise baseline once declarative YAML and live Jenkins state match (implicit live defaults remain inspectable behind the toggle):

![JCasC Drift Inspector — Controller In Sync](docs/images/drift-in-sync.png)

## Features

- **Semantic YAML Drift Engine**:
  - Compares all configured JCasC sources (single file, directory of YAML files, or HTTP/HTTPS URLs) against live controller state via public `RootElementConfigurator` / `CNode` APIs.
  - **Order-independent named-list matching** (`nodes`, `clouds`, `tool` installations, `users`), including JCasC alias normalization (`users[].id` ↔ `users[].name`) and omitted-default awareness (`mode: NORMAL`).
  - **Secret & Placeholder Awareness**: Redacts sensitive fields (`password`, `secret`, `token`, `apiKey`, `privateKey`, encrypted `{AQAA...}` values, and JCasC `Scalar.isSensitiveData()`) while resolving non-sensitive `${ENV:-default}` placeholders cleanly.
  - **Noise Separation**: Separates real managed drift (`MODIFIED`, `REMOVED`, and newly added list items) from implicit live plugin defaults (`UNMANAGED_EXTRA`), with an optional **Strict Mode** toggle for exhaustive auditing.
  - **Risk Severity Classification**: Categorizes drift into `HIGH` (security, authorization, markup formatter, whole node/cloud removal), `MEDIUM`, and `LOW`.
- **Reconciliation Patch Export**: Generates a minimal, valid JCasC YAML snippet (including list-aware identity keys) ready to paste into a Git PR, plus JSON report download.
- **Manage Jenkins Dashboard (`/jcasc-drift-inspector`)**:
  - Theme-aware dark/light Jenkins UI with KPI summary cards, single-row search & type/severity toolbar, expandable side-by-side diffs, inline **Ignore Path** / **Remove** rule management, Reconciliation Patch viewer, Sources & Ignore Rules view, and Scan History table.
- **Background Monitoring & Administrative Alert**:
  - Configurable periodic drift checks (`DriftCheckPeriodicWork`) and optional Manage Jenkins `AdministrativeMonitor` banner (`DriftAdministrativeMonitor`).
  - JCasC-configurable via `unclassified.jcascDriftInspector`.

## Configuration via JCasC

```yaml
unclassified:
  jcascDriftInspector:
    ignorePatterns: |
      jenkins.crumbIssuer
      unclassified.location.url
    checkIntervalMinutes: 60
    enableAdministrativeMonitor: true
    normalizeLineEndings: true
    strictExtraProperties: false
    maxHistoryEntries: 25
```

## REST API (Requires `Jenkins.ADMINISTER`)

| Method | Endpoint | Description |
| --- | --- | --- |
| `GET` | `/jcasc-drift-inspector/report` | Returns the latest cached JSON drift report (runs an initial scan if empty), history, and ignore patterns. |
| `POST` | `/jcasc-drift-inspector/scan` | Triggers a fresh drift scan and returns the updated JSON payload. |
| `GET` | `/jcasc-drift-inspector/patch` | Returns the minimal YAML reconciliation patch (`?download=true` for file download). |
| `POST` | `/jcasc-drift-inspector/ignore?path=<yaml.path>` | Adds a path pattern to the global ignore list, re-scans, and returns the updated JSON payload. |
| `POST` | `/jcasc-drift-inspector/unignore?path=<yaml.path>` | Removes a path pattern from the global ignore list, re-scans, and returns the updated JSON payload. |

## Building & Testing

```bash
mvn clean verify
```

Requires Java 21+ and Maven 3.9+.
