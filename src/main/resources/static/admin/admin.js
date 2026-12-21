document.addEventListener('DOMContentLoaded', async () => {
    const adminLabel = document.getElementById('admin-email-label');
    const tbody = document.getElementById('logs-tbody');
    const refreshBtn = document.getElementById('refreshLogsBtn');
    const filterInput = document.getElementById('logFilterInput');

    let allLogs = [];

    // 1. Verify Admin Clearance on Load
    try {
        const res = await fetch('/api/me');
        if (!res.ok) {
            window.location.replace('/login');
            return;
        }
        const user = await res.json();
        if (!user.isAdmin) {
            alert("Access Denied: Administrator privileges are required.");
            window.location.replace('/');
            return;
        }
        adminLabel.textContent = user.email;
    } catch (e) {
        window.location.replace('/login');
        return;
    }

    // 2. Fetch Logs from AdminController
    async function loadAuditLogs() {
        try {
            const res = await fetch('/api/admin/logs');
            if (res.status === 403 || res.status === 401) {
                alert("Unauthorized access.");
                window.location.replace('/');
                return;
            }
            if (!res.ok) throw new Error("Failed to fetch logs");

            allLogs = await res.json();
            renderLogs(allLogs);
        } catch (err) {
            tbody.innerHTML = `<tr><td colspan="7" style="text-align: center; color: var(--error); padding: 2rem;">Failed to load audit logs.</td></tr>`;
        }
    }

    function renderLogs(logsList) {
        tbody.innerHTML = '';

        if (logsList.length === 0) {
            tbody.innerHTML = `<tr><td colspan="7" style="text-align: center; color: var(--muted-color); padding: 2rem;">No matching audit logs found.</td></tr>`;
            return;
        }

        logsList.forEach(log => {
            const tr = document.createElement('tr');

            const dateStr = new Date(log.createdAt).toLocaleString([], {
                month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit'
            });

            // Color-code event pill
            let pillClass = 'evt-info';
            if (log.eventType.includes('SUCCESS') || log.eventType.includes('PROMOTED') || log.eventType.includes('ENABLED')) {
                pillClass = 'evt-success';
            } else if (log.eventType.includes('FAILED') || log.eventType.includes('LOCKED') || log.eventType.includes('UNAUTHORIZED') || log.eventType.includes('INVALID')) {
                pillClass = 'evt-danger';
            } else if (log.eventType.includes('EXPIRED') || log.eventType.includes('DUPLICATE') || log.eventType.includes('RESENT') || log.eventType.includes('DELETED')) {
                pillClass = 'evt-warn';
            }

            const shortUa = log.userAgent ? log.userAgent.substring(0, 45) + (log.userAgent.length > 45 ? '...' : '') : 'N/A';

            tr.innerHTML = `
                <td style="color: var(--muted-color);">#${log.id}</td>
                <td style="white-space: nowrap; color: var(--muted-color);">${dateStr}</td>
                <td><span class="event-pill ${pillClass}">${escapeHtml(log.eventType)}</span></td>
                <td><strong>${escapeHtml(log.userEmail)}</strong></td>
                <td style="font-family: monospace;">${escapeHtml(log.ipAddress || 'unknown')}</td>
                <td style="text-align: center; font-weight: bold; color: ${log.failedAttempts > 0 ? 'var(--error)' : 'var(--muted-color)'};">${log.failedAttempts}</td>
                <td style="font-size: 0.75rem; color: var(--muted-color);" title="${escapeHtml(log.userAgent || '')}">${escapeHtml(shortUa)}</td>
            `;
            tbody.appendChild(tr);
        });
    }

    // Live Client-Side Filtering
    filterInput.addEventListener('input', () => {
        const q = filterInput.value.toLowerCase().trim();
        if (!q) {
            renderLogs(allLogs);
            return;
        }
        const filtered = allLogs.filter(l =>
            l.eventType.toLowerCase().includes(q) ||
            l.userEmail.toLowerCase().includes(q) ||
            (l.ipAddress && l.ipAddress.toLowerCase().includes(q))
        );
        renderLogs(filtered);
    });

    refreshBtn.addEventListener('click', loadAuditLogs);

    loadAuditLogs();

    function escapeHtml(str) {
        return str.replace(/[&<>'"]/g, t => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[t] || t));
    }
});