document.addEventListener('DOMContentLoaded', async () => {
    const emailSpan = document.getElementById('user-email');
    const createdSpan = document.getElementById('user-created');
    const status2fa = document.getElementById('user-2fa-status');
    const setup2faBtn = document.getElementById('setup2faBtn');
    const logoutBtn = document.getElementById('logoutBtn');
    const changePasswordBtn = document.getElementById('changePasswordBtn');
    const sessionListContainer = document.getElementById('session-list');
    const refreshSessionsBtn = document.getElementById('refreshSessionsBtn');

    // Modals
    const recoveryModal = document.getElementById('recovery-modal');
    const recoveryCodeList = document.getElementById('recovery-code-list');
    const closeRecoveryModalBtn = document.getElementById('closeRecoveryModalBtn');

    const verifyModal = document.getElementById('verify-modal');
    const verifyForm = document.getElementById('verify-form');
    const currentPasswordInput = document.getElementById('currentPasswordInput');
    const captchaImg = document.getElementById('captcha-img');
    const captchaInput = document.getElementById('captcha-input');
    const captchaReloadBtn = document.getElementById('captcha-reload-btn');
    const modalCancelBtn = document.getElementById('modal-cancel-btn');
    const modalError = document.getElementById('modal-error');

    const codesLeftBadge = document.getElementById('codes-left-badge');
    const copyRecoveryCodesBtn = document.getElementById('copyRecoveryCodesBtn');
    let currentPlainRecoveryCodes = [];

    const totpSetupModal = document.getElementById('totp-setup-modal');
    const totpQrImg = document.getElementById('totp-qr-img');
    const totpSecretText = document.getElementById('totp-secret-text');
    const totpConfirmForm = document.getElementById('totp-confirm-form');
    const totpConfirmCodeInput = document.getElementById('totpConfirmCodeInput');
    const totpConfirmError = document.getElementById('totp-confirm-error');
    const cancelTotpSetupBtn = document.getElementById('cancelTotpSetupBtn');

    const myPostsContainer = document.getElementById('my-posts-list');

    let currentCaptchaId = null;
    let is2faActive = false;
    let pendingAction = null; // 'change-password', 'setup-2fa', or 'disable-2fa'

    // 1. Password Visibility Toggle
    document.querySelectorAll('.toggle-btn').forEach(btn => {
        btn.addEventListener('click', () => {
            const target = document.getElementById(btn.dataset.target);
            const isPassword = target.type === 'password';
            target.type = isPassword ? 'text' : 'password';
            btn.textContent = isPassword ? 'Hide' : 'Show';
        });
    });

    // 2. Fetch User Profile
    try {
        const res = await fetch('/api/me');
        if (!res.ok) {
            window.location.href = '/login';
            return;
        }

        const data = await res.json();
        if (emailSpan) emailSpan.textContent = data.email;
        if (createdSpan) createdSpan.textContent = new Date(data.createdAt).toLocaleString();

        is2faActive = Boolean(data.is2faEnabled);
        update2faUI(is2faActive, data.remainingRecoveryCodes);

    } catch (err) {
        window.location.href = '/login';
        return;
    }

    function update2faUI(active, remainingCount) {
        if (!status2fa || !setup2faBtn) return;
        if (active) {
            status2fa.textContent = "Active";
            status2fa.style.color = "var(--success)";
            codesLeftBadge.textContent = `(${remainingCount} codes left)`;
            setup2faBtn.textContent = "Disable 2FA";
            setup2faBtn.style.color = "var(--error)";
        } else {
            status2fa.textContent = "Disabled";
            status2fa.style.color = "var(--error)";
            codesLeftBadge.textContent = "";
            setup2faBtn.textContent = "Enable 2FA";
            setup2faBtn.style.color = "var(--text-color)";
        }
    }

    // 3. Open Verification Modal for 2FA Setup/Disable
    if (setup2faBtn) {
        setup2faBtn.addEventListener('click', () => {
            pendingAction = is2faActive ? 'disable-2fa' : 'setup-2fa';

            currentPasswordInput.value = '';
            modalError.textContent = '';
            verifyModal.classList.remove('hidden');
            loadModalCaptcha();
            currentPasswordInput.focus();
        });
    }

    if (cancelTotpSetupBtn) {
        cancelTotpSetupBtn.addEventListener('click', () => {
            totpSetupModal.classList.add('hidden');
        });
    }

    // Step 2: Confirm the 6-digit code from phone
    if (totpConfirmForm) {
        totpConfirmForm.addEventListener('submit', async (e) => {
            e.preventDefault();
            const code = totpConfirmCodeInput.value.trim();

            if (!code || code.length !== 6) {
                totpConfirmError.textContent = "Please enter the complete 6-digit code.";
                return;
            }

            totpConfirmError.style.color = "var(--primary)";
            totpConfirmError.textContent = "Verifying code...";

            try {
                const res = await fetch('/api/user/2fa/confirm', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ code })
                });

                if (res.ok) {
                    const result = await res.json();
                    is2faActive = true;
                    update2faUI(true, result.recoveryCodes.length);

                    // Close QR modal & open Recovery Codes modal!
                    totpSetupModal.classList.add('hidden');
                    recoveryCodeList.innerHTML = '';
                    currentPlainRecoveryCodes = result.recoveryCodes;
                    result.recoveryCodes.forEach(c => {
                        const span = document.createElement('span');
                        span.textContent = c;
                        recoveryCodeList.appendChild(span);
                    });
                    recoveryModal.classList.remove('hidden');

                } else {
                    const err = await res.text();
                    totpConfirmError.style.color = "var(--error)";
                    totpConfirmError.textContent = err || "Invalid code.";
                }
            } catch (err) {
                totpConfirmError.style.color = "var(--error)";
                totpConfirmError.textContent = "Network error verifying code.";
            }
        });
    }

    if (closeRecoveryModalBtn) {
        closeRecoveryModalBtn.addEventListener('click', () => {
            recoveryModal.classList.add('hidden');
        });
    }

    // 4. Load Active Sessions
    async function loadSessions() {
        try {
            const res = await fetch('/api/user/sessions');
            if (!res.ok) return;
            const sessions = await res.json();
            sessionListContainer.innerHTML = '';

            if (sessions.length === 0) {
                sessionListContainer.innerHTML = '<p style="color: var(--muted-color); font-size: 0.85rem;">No active sessions.</p>';
                return;
            }

            sessions.forEach(s => {
                const item = document.createElement('div');
                item.className = 'session-item';
                const formattedTime = new Date(s.lastAccessedAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });

                item.innerHTML = `
                    <div class="session-info">
                        <div class="session-device">
                            ${escapeHtml(s.deviceName)}
                            ${s.isCurrent ? '<span class="badge-current">This device</span>' : ''}
                        </div>
                        <div class="session-meta">
                            IP: ${escapeHtml(s.ipAddress || 'unknown')} • Last active: ${formattedTime}
                        </div>
                    </div>
                    <div>
                        <button type="button" class="btn-revoke" data-id="${s.id}">
                            ${s.isCurrent ? 'Sign out' : 'Revoke'}
                        </button>
                    </div>
                `;
                sessionListContainer.appendChild(item);
            });

            document.querySelectorAll('.btn-revoke').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const sessionId = btn.dataset.id;
                    btn.disabled = true;
                    btn.textContent = 'Revoking...';
                    try {
                        const revokeRes = await fetch(`/api/user/sessions/${sessionId}`, { method: 'DELETE' });
                        if (revokeRes.ok) {
                            loadSessions();
                            loadMyPosts();
                        } else {
                            alert("Failed to revoke session.");
                        }
                    } catch (e) {
                        alert("Network error revoking session.");
                    }
                });
            });
        } catch (e) {
            sessionListContainer.innerHTML = '<p style="color: var(--error); font-size: 0.85rem;">Failed to load sessions.</p>';
        }
    }

    loadMyPosts();
    loadSessions();
    if (refreshSessionsBtn) {
        refreshSessionsBtn.addEventListener('click', () => {
            loadSessions();
            loadMyPosts();
        });
    }

    // 5. Change Password Modal & Captcha
    async function loadModalCaptcha() {
        captchaInput.value = '';
        captchaImg.style.opacity = '0.3';
        modalError.textContent = '';
        try {
            const res = await fetch('/api/captcha');
            const cdata = await res.json();
            currentCaptchaId = cdata.captchaId;
            captchaImg.src = cdata.imageBase64;
            captchaImg.style.opacity = '1';
        } catch (e) {
            modalError.textContent = "Failed to load captcha challenge.";
        }
    }

    if (changePasswordBtn) {
        changePasswordBtn.addEventListener('click', () => {
            pendingAction = 'change-password';
            currentPasswordInput.value = '';
            modalError.textContent = '';
            verifyModal.classList.remove('hidden');
            loadModalCaptcha();
            currentPasswordInput.focus();
        });
    }

    if (modalCancelBtn) {
        modalCancelBtn.addEventListener('click', () => {
            verifyModal.classList.add('hidden');
            pendingAction = null;
        });
    }

    if (captchaReloadBtn) {
        captchaReloadBtn.addEventListener('click', loadModalCaptcha);
    }

    // Handles Verification for all actions (Password Change, 2FA Setup, 2FA Disable)
    if (verifyForm) {
        verifyForm.addEventListener('submit', async (e) => {
            e.preventDefault();
            const currentPassword = currentPasswordInput.value;
            const captchaAnswer = captchaInput.value.trim();

            if (!currentPassword || !captchaAnswer) {
                modalError.textContent = "Please fill all fields.";
                return;
            }

            modalError.textContent = "Verifying...";
            modalError.style.color = "var(--muted-color)";

            const payload = {
                currentPassword: currentPassword,
                captchaId: currentCaptchaId,
                captchaAnswer: captchaAnswer
            };

            try {
                // Action 1: Change Password
                if (pendingAction === 'change-password') {
                    const res = await fetch('/api/user/request-reset', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(payload)
                    });

                    if (res.ok) {
                        const redirectUrl = await res.text();
                        modalError.style.color = "var(--success)";
                        modalError.textContent = "Identity confirmed! Redirecting...";
                        setTimeout(() => { window.location.href = redirectUrl; }, 500);
                    } else {
                        const err = await res.text();
                        modalError.style.color = "var(--error)";
                        modalError.textContent = err || "Verification failed.";
                        loadModalCaptcha();
                    }
                }
                // Action 2: Setup 2FA
                else if (pendingAction === 'setup-2fa') {
                    const res = await fetch('/api/user/2fa/setup', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(payload)
                    });

                    if (res.ok) {
                        const data = await res.json();

                        // Hide verification modal, show QR modal
                        verifyModal.classList.add('hidden');
                        totpQrImg.src = data.qrCodeImage;
                        totpSecretText.textContent = data.secret;
                        totpConfirmCodeInput.value = '';
                        totpConfirmError.textContent = '';
                        totpSetupModal.classList.remove('hidden');
                        totpConfirmCodeInput.focus();
                    } else {
                        const err = await res.text();
                        modalError.style.color = "var(--error)";
                        modalError.textContent = err || "Failed to initiate 2FA setup.";
                        loadModalCaptcha();
                    }
                }
                // Action 3: Disable 2FA
                else if (pendingAction === 'disable-2fa') {
                    const res = await fetch('/api/user/2fa/disable', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify(payload)
                    });

                    if (res.ok) {
                        verifyModal.classList.add('hidden');
                        is2faActive = false;
                        update2faUI(false, 0);
                        alert("2FA has been successfully disabled.");
                    } else {
                        const err = await res.text();
                        modalError.style.color = "var(--error)";
                        modalError.textContent = err || "Failed to disable 2FA.";
                        loadModalCaptcha();
                    }
                }
            } catch (err) {
                modalError.style.color = "var(--error)";
                modalError.textContent = "Network error.";
                loadModalCaptcha();
            }
        });
    }

    // 6. Sign Out Button
    if (logoutBtn) {
        logoutBtn.addEventListener('click', async () => {
            logoutBtn.disabled = true;
            try {
                await fetch('/api/logout', { method: 'POST' });
            } catch (err) {}
            window.location.href = '/login';
        });
    }

    // 7. Session Heartbeat Watchdog
    let isTerminated = false;
    async function verifySessionAlive() {
        if (isTerminated) return;
        try {
            const res = await fetch('/api/session/status');
            if (res.status === 401) {
                isTerminated = true;
                clearInterval(heartbeatInterval);
                document.body.style.pointerEvents = 'none';
                document.body.style.opacity = '0.6';
                alert("Your session was terminated from another device (or has expired).");
                window.location.replace('/login');
            }
        } catch (err) {}
    }

    const heartbeatInterval = setInterval(verifySessionAlive, 4000);
    window.addEventListener('focus', verifySessionAlive);
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'visible') verifySessionAlive();
    });

    function escapeHtml(str) {
        return str.replace(/[&<>'"]/g, tag => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[tag] || tag));
    }

    if (copyRecoveryCodesBtn) {
        copyRecoveryCodesBtn.addEventListener('click', async () => {
            if (currentPlainRecoveryCodes.length === 0) return;
            // Clean format: one code per line
            const formatted = currentPlainRecoveryCodes.join('\n');
            await navigator.clipboard.writeText(formatted);

            copyRecoveryCodesBtn.textContent = "Copied! ✓";
            setTimeout(() => {
                copyRecoveryCodesBtn.textContent = "Copy Codes";
            }, 1500);
        });
    }

    async function loadMyPosts() {
        if (!myPostsContainer) return;

        try {
            const res = await fetch('/api/user/posts');
            if (!res.ok) return;

            const posts = await res.json();
            myPostsContainer.innerHTML = '';

            if (posts.length === 0) {
                myPostsContainer.innerHTML = `
                    <p style="color: var(--muted-color); font-size: 0.85rem;">You haven't posted any memes yet. 
                        <a href="/create" style="color: var(--primary);">Post your first meme!</a>
                    </p>`;
                return;
            }

            posts.forEach(p => {
                const item = document.createElement('div');
                item.className = 'session-item';

                const statusBadge = p.isPromoted
                    ? '<span class="provenance-badge badge-main" style="margin-left: 0.5rem;">Main</span>'
                    : '<span class="provenance-badge badge-waiting" style="margin-left: 0.5rem;">Waiting Queue</span>';

                const dateStr = new Date(p.createdAt).toLocaleDateString([], { month: 'short', day: 'numeric' });

                item.innerHTML = `
                    <div class="session-info">
                        <div class="session-device">
                            <a href="/posts/${p.id}" style="color: var(--text-color); text-decoration: none; font-weight: 700;">
                                ${escapeHtml(p.title)}
                            </a>
                            ${statusBadge}
                        </div>
                        <div class="session-meta">
                            Score: <strong>${p.score}</strong> • Published ${dateStr}
                        </div>
                    </div>
                    <div style="display: flex; gap: 0.5rem; align-items: center;">
                        <a href="/posts/${p.id}" class="btn-share" style="text-decoration: none; padding: 0.35rem 0.65rem;">
                            View
                        </a>
                        <button type="button" class="btn-revoke btn-delete-post" data-id="${p.id}" title="Soft-delete post">
                            Delete
                        </button>
                    </div>
                `;
                myPostsContainer.appendChild(item);
            });

            // Wire Delete Buttons with confirmation
            document.querySelectorAll('.btn-delete-post').forEach(btn => {
                btn.addEventListener('click', async () => {
                    const postId = btn.dataset.id;
                    if (!confirm("Are you sure you want to delete this post? It will be removed from all feeds.")) {
                        return;
                    }

                    btn.disabled = true;
                    btn.textContent = "Deleting...";

                    try {
                        const delRes = await fetch(`/api/posts/${postId}`, { method: 'DELETE' });
                        if (delRes.ok) {
                            loadMyPosts(); // Refresh list
                        } else {
                            const err = await delRes.text();
                            alert(err || "Failed to delete post.");
                            btn.disabled = false;
                            btn.textContent = "Delete";
                        }
                    } catch (e) {
                        alert("Network error.");
                        btn.disabled = false;
                        btn.textContent = "Delete";
                    }
                });
            });

        } catch (err) {
            myPostsContainer.innerHTML = '<p style="color: var(--error); font-size: 0.85rem;">Failed to load your posts.</p>';
        }
    }

});