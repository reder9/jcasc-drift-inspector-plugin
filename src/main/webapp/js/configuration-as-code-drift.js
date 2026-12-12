(function () {
    "use strict";

    const root = document.getElementById("jdi-root");
    if (!root) {
        return;
    }

    const baseUrl = root.getAttribute("data-base-url") || "/configuration-as-code-drift";
    let state = {
        report: null,
        history: [],
        ignorePatterns: [],
        pendingIgnorePath: null
    };

    const els = {
        warnings: document.getElementById("jdi-warnings"),
        kpiStatusCard: document.getElementById("jdi-kpi-status-card"),
        kpiStatus: document.getElementById("jdi-kpi-status"),
        kpiTimestamp: document.getElementById("jdi-kpi-timestamp"),
        kpiManaged: document.getElementById("jdi-kpi-managed"),
        kpiBreakdown: document.getElementById("jdi-kpi-breakdown"),
        kpiHigh: document.getElementById("jdi-kpi-high"),
        kpiSources: document.getElementById("jdi-kpi-sources"),
        kpiIgnored: document.getElementById("jdi-kpi-ignored"),
        tabCountExplorer: document.getElementById("jdi-tab-count-explorer"),
        tabCountHistory: document.getElementById("jdi-tab-count-history"),
        search: document.getElementById("jdi-search"),
        filterType: document.getElementById("jdi-filter-type"),
        filterSeverity: document.getElementById("jdi-filter-severity"),
        toggleUnmanaged: document.getElementById("jdi-toggle-unmanaged"),
        unmanagedCount: document.getElementById("jdi-unmanaged-count"),
        entriesContainer: document.getElementById("jdi-entries-container"),
        patchCode: document.getElementById("jdi-patch-code"),
        sourcesList: document.getElementById("jdi-sources-list"),
        ignoresList: document.getElementById("jdi-ignores-list"),
        historyBody: document.getElementById("jdi-history-body"),
        btnScan: document.getElementById("jdi-btn-scan"),
        scanIcon: document.getElementById("jdi-scan-icon"),
        btnCopyPatch: document.getElementById("jdi-btn-copy-patch"),
        btnDownloadJson: document.getElementById("jdi-btn-download-json"),
        modalBackdrop: document.getElementById("jdi-modal-backdrop"),
        modalPath: document.getElementById("jdi-modal-path"),
        modalCancel: document.getElementById("jdi-modal-cancel"),
        modalConfirm: document.getElementById("jdi-modal-confirm"),
        toastContainer: document.getElementById("jdi-toast-container")
    };

    function buildPostHeaders() {
        const headers = { "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8" };
        if (window.crumb && typeof window.crumb.wrap === "function") {
            return window.crumb.wrap(headers);
        }
        return headers;
    }

    function showToast(message) {
        const toast = document.createElement("div");
        toast.className = "jdi-toast";
        toast.textContent = message;
        els.toastContainer.appendChild(toast);
        window.setTimeout(function () {
            toast.remove();
        }, 3200);
    }

    function setScanning(active) {
        els.btnScan.disabled = active;
        if (active) {
            els.scanIcon.classList.add("jdi-spin");
        } else {
            els.scanIcon.classList.remove("jdi-spin");
        }
    }

    function fetchReport() {
        setScanning(true);
        fetch(baseUrl + "/report", { credentials: "same-origin" })
            .then(function (resp) {
                if (!resp.ok) {
                    throw new Error("HTTP " + resp.status);
                }
                return resp.json();
            })
            .then(function (data) {
                applyPayload(data);
            })
            .catch(function (err) {
                showToast("Failed to load drift report: " + err.message);
            })
            .finally(function () {
                setScanning(false);
            });
    }

    function triggerScan() {
        setScanning(true);
        fetch(baseUrl + "/scan", {
            method: "POST",
            credentials: "same-origin",
            headers: buildPostHeaders()
        })
            .then(function (resp) {
                if (!resp.ok) {
                    throw new Error("HTTP " + resp.status);
                }
                return resp.json();
            })
            .then(function (data) {
                applyPayload(data);
                showToast("Drift scan completed in " + data.report.durationMs + " ms.");
            })
            .catch(function (err) {
                showToast("Drift scan failed: " + err.message);
            })
            .finally(function () {
                setScanning(false);
            });
    }

    function confirmIgnorePath(path) {
        setScanning(true);
        const body = "path=" + encodeURIComponent(path);
        fetch(baseUrl + "/ignore", {
            method: "POST",
            credentials: "same-origin",
            headers: buildPostHeaders(),
            body: body
        })
            .then(function (resp) {
                if (!resp.ok) {
                    throw new Error("HTTP " + resp.status);
                }
                return resp.json();
            })
            .then(function (data) {
                applyPayload(data);
                showToast("Added ignore rule for " + path);
            })
            .catch(function (err) {
                showToast("Failed to add ignore rule: " + err.message);
            })
            .finally(function () {
                setScanning(false);
            });
    }

    function removeIgnorePath(path) {
        setScanning(true);
        const body = "path=" + encodeURIComponent(path);
        fetch(baseUrl + "/unignore", {
            method: "POST",
            credentials: "same-origin",
            headers: buildPostHeaders(),
            body: body
        })
            .then(function (resp) {
                if (!resp.ok) {
                    throw new Error("HTTP " + resp.status);
                }
                return resp.json();
            })
            .then(function (data) {
                applyPayload(data);
                showToast("Removed ignore rule for " + path);
            })
            .catch(function (err) {
                showToast("Failed to remove ignore rule: " + err.message);
            })
            .finally(function () {
                setScanning(false);
            });
    }

    function applyPayload(data) {
        state.report = data.report;
        state.history = data.history || [];
        state.ignorePatterns = data.ignorePatterns || [];
        renderAll();
    }

    function renderAll() {
        const report = state.report;
        if (!report) {
            return;
        }
        const summary = report.summary;

        // Warnings
        if (report.warnings && report.warnings.length > 0) {
            els.warnings.classList.remove("jdi-hidden");
            els.warnings.innerHTML = "";
            const title = document.createElement("strong");
            title.textContent = "Inspection Notices";
            const ul = document.createElement("ul");
            report.warnings.forEach(function (w) {
                const li = document.createElement("li");
                li.textContent = w;
                ul.appendChild(li);
            });
            els.warnings.appendChild(title);
            els.warnings.appendChild(ul);
        } else {
            els.warnings.classList.add("jdi-hidden");
        }

        // KPIs
        els.kpiStatusCard.classList.remove("jdi-kpi-card--ok", "jdi-kpi-card--drift", "jdi-kpi-card--critical");
        if (!report.cascConfigured) {
            els.kpiStatus.textContent = "Not Configured";
            els.kpiStatusCard.classList.add("jdi-kpi-card--drift");
        } else if (summary.inSync) {
            els.kpiStatus.textContent = "In Sync";
            els.kpiStatusCard.classList.add("jdi-kpi-card--ok");
        } else if (summary.highSeverity > 0) {
            els.kpiStatus.textContent = "High-Risk Drift";
            els.kpiStatusCard.classList.add("jdi-kpi-card--critical");
        } else {
            els.kpiStatus.textContent = "Drift Detected";
            els.kpiStatusCard.classList.add("jdi-kpi-card--drift");
        }

        els.kpiTimestamp.textContent = "Last scan: " + report.timestampIso.replace("T", " ").replace(/\.\d+Z$/, " UTC")
            + " (" + report.durationMs + " ms)";
        els.kpiManaged.textContent = String(summary.totalManaged);
        els.kpiBreakdown.textContent = summary.modified + " modified · "
            + summary.removed + " removed · " + summary.addedInLive + " added";
        els.kpiHigh.textContent = String(summary.highSeverity);
        els.kpiSources.textContent = String((report.sources || []).length);
        els.kpiIgnored.textContent = report.ignoredCount + " path(s) ignored";

        els.tabCountExplorer.textContent = String(summary.totalManaged);
        els.tabCountHistory.textContent = String(state.history.length);
        els.unmanagedCount.textContent = String(summary.unmanagedExtra);

        els.patchCode.textContent = report.reconciliationPatchYaml || "# No reconciliation patch needed.\n";

        renderEntries();
        renderSourcesAndIgnores();
        renderHistory();
    }

    function renderEntries() {
        const report = state.report;
        if (!report) {
            return;
        }
        const query = (els.search.value || "").trim().toLowerCase();
        const typeFilter = els.filterType.value;
        const sevFilter = els.filterSeverity.value;
        const showUnmanaged = els.toggleUnmanaged.checked || typeFilter === "UNMANAGED_EXTRA";

        const filtered = (report.entries || []).filter(function (entry) {
            if (!showUnmanaged && entry.type === "UNMANAGED_EXTRA") {
                return false;
            }
            if (typeFilter !== "ALL" && entry.type !== typeFilter) {
                return false;
            }
            if (sevFilter !== "ALL" && entry.severity !== sevFilter) {
                return false;
            }
            if (query) {
                const hay = [
                    entry.path,
                    entry.section,
                    entry.declaredValue || "",
                    entry.liveValue || "",
                    entry.note || ""
                ].join(" ").toLowerCase();
                if (!hay.includes(query)) {
                    return false;
                }
            }
            return true;
        });

        els.entriesContainer.innerHTML = "";
        if (filtered.length === 0) {
            const empty = document.createElement("div");
            empty.className = "jdi-empty-state";
            empty.innerHTML =
                '<div class="jdi-empty-icon">' +
                '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
                '<path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg></div>' +
                '<h3 class="jdi-empty-title">No Matching Drift Entries</h3>' +
                '<p class="jdi-empty-desc">Your live Jenkins controller matches the declarative JCasC configuration for the active filters.</p>';
            els.entriesContainer.appendChild(empty);
            return;
        }

        filtered.forEach(function (entry, idx) {
            const card = document.createElement("div");
            card.className = "jdi-entry";

            const head = document.createElement("div");
            head.className = "jdi-entry-head";

            const left = document.createElement("div");
            left.className = "jdi-entry-left";

            const typeBadge = document.createElement("span");
            typeBadge.className = "jdi-badge " + typeBadgeClass(entry.type);
            typeBadge.textContent = formatTypeLabel(entry.type);
            left.appendChild(typeBadge);

            const sevBadge = document.createElement("span");
            sevBadge.className = "jdi-badge jdi-badge--" + entry.severity.toLowerCase();
            sevBadge.textContent = entry.severity;
            left.appendChild(sevBadge);

            if (entry.redacted) {
                const redBadge = document.createElement("span");
                redBadge.className = "jdi-badge jdi-badge--redacted";
                redBadge.textContent = "REDACTED";
                left.appendChild(redBadge);
            }

            const pathEl = document.createElement("span");
            pathEl.className = "jdi-entry-path";
            pathEl.textContent = entry.path;
            left.appendChild(pathEl);

            const right = document.createElement("div");
            right.className = "jdi-entry-right";

            const ignoreBtn = document.createElement("button");
            ignoreBtn.type = "button";
            ignoreBtn.className = "jenkins-button jenkins-button--tertiary";
            ignoreBtn.textContent = "Ignore Path";
            ignoreBtn.addEventListener("click", function (ev) {
                ev.stopPropagation();
                openIgnoreModal(entry.path);
            });
            right.appendChild(ignoreBtn);

            head.appendChild(left);
            head.appendChild(right);

            const body = document.createElement("div");
            body.className = "jdi-entry-body";
            // Auto-expand first 5 managed entries for quick inspection
            if (idx >= 5 || entry.type === "UNMANAGED_EXTRA") {
                body.classList.add("jdi-hidden");
            }

            if (entry.note) {
                const noteEl = document.createElement("p");
                noteEl.className = "jdi-entry-note";
                noteEl.textContent = entry.note;
                body.appendChild(noteEl);
            }

            const diffGrid = document.createElement("div");
            diffGrid.className = "jdi-diff-grid";

            const decCol = buildDiffColumn("Declared (JCasC YAML)", entry.declaredValue, "declared");
            const liveCol = buildDiffColumn("Live (Running Controller)", entry.liveValue, "live");
            diffGrid.appendChild(decCol);
            diffGrid.appendChild(liveCol);
            body.appendChild(diffGrid);

            head.addEventListener("click", function () {
                body.classList.toggle("jdi-hidden");
            });

            card.appendChild(head);
            card.appendChild(body);
            els.entriesContainer.appendChild(card);
        });
    }

    function buildDiffColumn(label, value, variant) {
        const col = document.createElement("div");
        col.className = "jdi-diff-col";
        const head = document.createElement("div");
        head.className = "jdi-diff-col-head jdi-diff-col-head--" + variant;
        head.textContent = label;
        const pre = document.createElement("pre");
        pre.className = "jdi-diff-pre";
        pre.textContent = value === null || value === undefined ? "(not set)" : value;
        col.appendChild(head);
        col.appendChild(pre);
        return col;
    }

    function typeBadgeClass(type) {
        switch (type) {
            case "MODIFIED": return "jdi-badge--modified";
            case "REMOVED": return "jdi-badge--removed";
            case "ADDED_IN_LIVE": return "jdi-badge--added";
            default: return "jdi-badge--unmanaged";
        }
    }

    function formatTypeLabel(type) {
        switch (type) {
            case "MODIFIED": return "Modified";
            case "REMOVED": return "Removed";
            case "ADDED_IN_LIVE": return "Added in Live";
            case "UNMANAGED_EXTRA": return "Unmanaged";
            default: return type;
        }
    }

    function renderSourcesAndIgnores() {
        els.sourcesList.innerHTML = "";
        const sources = (state.report && state.report.sources) || [];
        if (sources.length === 0) {
            const li = document.createElement("li");
            li.textContent = "(No JCasC sources loaded)";
            els.sourcesList.appendChild(li);
        } else {
            sources.forEach(function (src) {
                const li = document.createElement("li");
                li.textContent = src;
                els.sourcesList.appendChild(li);
            });
        }

        els.ignoresList.innerHTML = "";
        if (state.ignorePatterns.length === 0) {
            const li = document.createElement("li");
            li.textContent = "(No ignore patterns configured)";
            els.ignoresList.appendChild(li);
        } else {
            state.ignorePatterns.forEach(function (pat) {
                const li = document.createElement("li");
                li.className = "jdi-ignore-item";
                const code = document.createElement("span");
                code.textContent = pat;
                const rmBtn = document.createElement("button");
                rmBtn.type = "button";
                rmBtn.className = "jenkins-button jenkins-button--tertiary jdi-ignore-item-btn";
                rmBtn.textContent = "Remove";
                rmBtn.addEventListener("click", function () {
                    removeIgnorePath(pat);
                });
                li.appendChild(code);
                li.appendChild(rmBtn);
                els.ignoresList.appendChild(li);
            });
        }
    }

    function renderHistory() {
        els.historyBody.innerHTML = "";
        if (state.history.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 8;
            td.textContent = "No scans recorded yet.";
            tr.appendChild(td);
            els.historyBody.appendChild(tr);
            return;
        }
        state.history.forEach(function (snap) {
            const tr = document.createElement("tr");
            const cells = [
                snap.timestampIso.replace("T", " ").replace(/\.\d+Z$/, " UTC"),
                snap.inSync ? "In Sync" : "Drift Detected",
                String(snap.totalManaged),
                String(snap.modified),
                String(snap.removed),
                String(snap.addedInLive),
                String(snap.highSeverity),
                snap.durationMs + " ms"
            ];
            cells.forEach(function (text) {
                const td = document.createElement("td");
                td.textContent = text;
                tr.appendChild(td);
            });
            els.historyBody.appendChild(tr);
        });
    }

    function openIgnoreModal(path) {
        state.pendingIgnorePath = path;
        els.modalPath.textContent = path;
        els.modalBackdrop.classList.remove("jdi-hidden");
    }

    function closeIgnoreModal() {
        state.pendingIgnorePath = null;
        els.modalBackdrop.classList.add("jdi-hidden");
    }

    // Event bindings
    els.btnScan.addEventListener("click", triggerScan);
    els.search.addEventListener("input", renderEntries);
    els.filterType.addEventListener("change", renderEntries);
    els.filterSeverity.addEventListener("change", renderEntries);
    els.toggleUnmanaged.addEventListener("change", renderEntries);

    els.modalCancel.addEventListener("click", closeIgnoreModal);
    els.modalBackdrop.addEventListener("click", function (ev) {
        if (ev.target === els.modalBackdrop) {
            closeIgnoreModal();
        }
    });
    document.addEventListener("keydown", function (ev) {
        if (ev.key === "Escape" && !els.modalBackdrop.classList.contains("jdi-hidden")) {
            closeIgnoreModal();
        }
    });
    els.modalConfirm.addEventListener("click", function () {
        const targetPath = state.pendingIgnorePath;
        closeIgnoreModal();
        if (targetPath) {
            confirmIgnorePath(targetPath);
        }
    });

    els.btnCopyPatch.addEventListener("click", function () {
        if (!state.report) {
            return;
        }
        if (!navigator.clipboard || typeof navigator.clipboard.writeText !== "function") {
            showToast("Clipboard copy unavailable in this browser context.");
            return;
        }
        navigator.clipboard.writeText(state.report.reconciliationPatchYaml || "")
            .then(function () {
                showToast("Reconciliation patch YAML copied to clipboard.");
            })
            .catch(function () {
                showToast("Clipboard copy unavailable in this browser context.");
            });
    });

    els.btnDownloadJson.addEventListener("click", function () {
        if (!state.report) {
            return;
        }
        const blob = new Blob([JSON.stringify(state.report, null, 2)], { type: "application/json" });
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = "configuration-as-code-drift-report.json";
        document.body.appendChild(a);
        a.click();
        a.remove();
        URL.revokeObjectURL(url);
        showToast("Downloaded configuration-as-code-drift-report.json");
    });

    // Tab switching
    const tabs = root.querySelectorAll(".jdi-tab");
    const panels = {
        explorer: document.getElementById("jdi-panel-explorer"),
        patch: document.getElementById("jdi-panel-patch"),
        sources: document.getElementById("jdi-panel-sources"),
        history: document.getElementById("jdi-panel-history")
    };
    tabs.forEach(function (tab) {
        tab.addEventListener("click", function () {
            const target = tab.getAttribute("data-tab");
            tabs.forEach(function (t) {
                const active = t === tab;
                t.classList.toggle("jdi-tab--active", active);
                t.setAttribute("aria-selected", active ? "true" : "false");
            });
            Object.keys(panels).forEach(function (key) {
                panels[key].classList.toggle("jdi-hidden", key !== target);
            });
        });
    });

    // Initial load
    fetchReport();
})();
