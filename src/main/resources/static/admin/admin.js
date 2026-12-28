document.addEventListener('DOMContentLoaded', async () => {
    const adminLabel = document.getElementById('admin-email-label');
    const tbody = document.getElementById('logs-tbody');
    const refreshBtn = document.getElementById('refreshLogsBtn');
    const filterInput = document.getElementById('logFilterInput');

    const usersTbody = document.getElementById('users-tbody');
    const refreshUsersBtn = document.getElementById('refreshUsersBtn');

    const deletedTbody = document.getElementById('deleted-posts-tbody');
    const refreshDeletedBtn = document.getElementById('refreshDeletedBtn');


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

    async function loadUsers() {
        try {
            const res = await fetch('/api/admin/users');
            if (!res.ok) return;

            const users = await res.json();
            usersTbody.innerHTML = '';

            users.forEach(u => {
                const tr = document.createElement('tr');
                const dateStr = new Date(u.createdAt).toLocaleDateString([], { month: 'short', day: 'numeric', year: 'numeric' });

                const roleBadge = u.isAdmin
                    ? '<span class="event-pill evt-warn">ADMIN</span>'
                    : '<span class="event-pill evt-info">USER</span>';

                let statusBadge = '<span class="event-pill evt-success">ACTIVE</span>';
                if (u.isBanned) {
                    statusBadge = '<span class="event-pill evt-danger">BANNED</span>';
                } else if (!u.isActivated) {
                    statusBadge = '<span class="event-pill" style="background: rgba(148,163,184,0.15); color: #94a3b8;">UNACTIVATED</span>';
                }

                let actionBtnHtml = '<span style="color: var(--muted-color); font-size: 0.75rem;">Protected</span>';
                if (!u.isAdmin) {
                    if (u.isBanned) {
                        actionBtnHtml = `<button type="button" class="btn-share btn-unban" data-id="${u.id}" style="color: var(--success); border-color: var(--success);">Unban</button>`;
                    } else {
                        actionBtnHtml = `<button type="button" class="btn-revoke btn-ban" data-id="${u.id}">Ban User</button>`;
                    }
                }

                tr.innerHTML = `
                    <td style="color: var(--muted-color);">#${u.id}</td>
                    <td><strong>${escapeHtml(u.email)}</strong></td>
                    <td>${roleBadge}</td>
                    <td>${statusBadge}</td>
                    <td style="color: var(--muted-color);">${dateStr}</td>
                    <td>${actionBtnHtml}</td>
                `;
                usersTbody.appendChild(tr);
            });

            // Wire Ban buttons
            document.querySelectorAll('.btn-ban').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const id = btn.dataset.id;
                    if (!confirm("Ban this user? Their active sessions will be terminated immediately.")) return;

                    const res = await fetch(`/api/admin/users/${id}/ban`, { method: 'POST' });
                    if (res.ok) {
                        loadUsers();
                        loadAuditLogs();
                    } else {
                        alert(await res.text());
                    }
                });
            });

            // Wire Unban buttons
            document.querySelectorAll('.btn-unban').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const id = btn.dataset.id;
                    const res = await fetch(`/api/admin/users/${id}/unban`, { method: 'POST' });
                    if (res.ok) {
                        loadUsers();
                        loadAuditLogs();
                    } else {
                        alert(await res.text());
                    }
                });
            });

        } catch (err) {
            usersTbody.innerHTML = '<tr><td colspan="6" style="text-align: center; color: var(--error);">Failed to load users.</td></tr>';
        }
    }

    if (refreshUsersBtn) refreshUsersBtn.addEventListener('click', loadUsers);
    loadUsers();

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

            const countColor = (pillClass === 'evt-danger' && log.failedAttempts > 0)
                ? 'var(--error)'
                : 'var(--muted-color)';

            tr.innerHTML = `
                <td style="color: var(--muted-color);">#${log.id}</td>
                <td style="white-space: nowrap; color: var(--muted-color);">${dateStr}</td>
                <td><span class="event-pill ${pillClass}">${escapeHtml(log.eventType)}</span></td>
                <td><strong>${escapeHtml(log.userEmail)}</strong></td>
                <td style="font-family: monospace;">${escapeHtml(log.ipAddress || 'unknown')}</td>
                <td style="text-align: center; font-weight: bold; color: ${countColor};">${log.failedAttempts}</td>
                <td style="font-size: 0.75rem; color: var(--muted-color);" title="${escapeHtml(log.userAgent || '')}">${escapeHtml(shortUa)}</td>
            `;
            tbody.appendChild(tr);
        });
    }

    async function loadDeletedPosts() {
        try {
            const res = await fetch('/api/admin/posts/deleted');
            if (!res.ok) return;

            const posts = await res.json();
            deletedTbody.innerHTML = '';

            if (posts.length === 0) {
                deletedTbody.innerHTML = '<tr><td colspan="6" style="text-align: center; padding: 1.5rem; color: var(--muted-color);">No deleted posts found.</td></tr>';
                return;
            }

            posts.forEach(p => {
                const tr = document.createElement('tr');
                const originBadge = p.isPromoted
                    ? '<span class="event-pill evt-warn">MAIN</span>'
                    : '<span class="event-pill" style="background: rgba(148,163,184,0.15); color: #94a3b8;">WAITING</span>';

                const reasonText = p.adminJustification
                    ? escapeHtml(p.adminJustification)
                    : '<span style="color: var(--muted-color); font-style: italic;">No reason (Owner / Waiting)</span>';

                const isImagePurged = p.imagePath === '[REMOVED]';
                const purgeBtnHtml = isImagePurged
                    ? '<span style="color: var(--error); font-size: 0.75rem; font-weight: bold;">[File Shredded]</span>'
                    : `<button type="button" class="btn-revoke btn-purge-image" data-id="${p.id}" style="padding: 0.25rem 0.5rem; font-size: 0.75rem;" title="Hard delete file from disk">
                       🔥 Purge File
                   </button>`;

                tr.innerHTML = `
                <td style="color: var(--muted-color);">#${p.id}</td>
                <td><a href="/posts/${p.id}" style="color: var(--primary); text-decoration: none; font-weight: 600;">${escapeHtml(p.title)}</a></td>
                <td>${escapeHtml(p.authorEmail)}</td>
                <td>${originBadge}</td>
                <td style="font-size: 0.8rem;">${reasonText}</td>
                <td style="display: flex; gap: 0.4rem; align-items: center;">
                    <button type="button" class="btn-share btn-restore-post" data-id="${p.id}" style="color: var(--success); border-color: var(--success); padding: 0.25rem 0.5rem; font-size: 0.75rem;">
                        ↺ Restore
                    </button>
                    ${purgeBtnHtml}
                </td>
            `;

                deletedTbody.appendChild(tr);
            });

            document.querySelectorAll('.btn-purge-image').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const postId = btn.dataset.id;
                    if (!confirm("Permanently shred this file from disk? This cannot be undone!")) return;

                    btn.disabled = true;
                    btn.textContent = "Shredding...";

                    try {
                        const res = await fetch(`/api/admin/posts/${postId}/image`, { method: 'DELETE' });
                        if (res.ok) {
                            loadDeletedPosts();
                            loadAuditLogs();
                        } else {
                            alert(await res.text() || "Failed to purge image.");
                            btn.disabled = false;
                        }
                    } catch (e) {
                        alert("Network error.");
                        btn.disabled = false;
                    }
                });
            });

            document.querySelectorAll('.btn-restore-post').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const postId = btn.dataset.id;
                    const res = await fetch(`/api/admin/posts/${postId}/restore`, { method: 'POST' });
                    if (res.ok) {
                        loadDeletedPosts();
                        loadAuditLogs();
                    } else {
                        alert(await res.text());
                    }
                });
            });
        } catch (err) {
            deletedTbody.innerHTML = '<tr><td colspan="6" style="text-align: center; color: var(--error);">Failed to load deleted posts.</td></tr>';
        }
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

    if (refreshDeletedBtn) refreshDeletedBtn.addEventListener('click', loadDeletedPosts);
    loadDeletedPosts();

    function escapeHtml(str) {
        return str.replace(/[&<>'"]/g, t => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[t] || t));
    }
});