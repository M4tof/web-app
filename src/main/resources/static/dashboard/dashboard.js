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

    let currentCaptchaId = null;
    let is2faActive = false;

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
            window.location.href = '/loggin/loggin.html';
            return;
        }

        const data = await res.json();
        if (emailSpan) emailSpan.textContent = data.email;
        if (createdSpan) createdSpan.textContent = new Date(data.createdAt).toLocaleString();

        is2faActive = Boolean(data.is2faEnabled);
        update2faUI(is2faActive, data.remainingRecoveryCodes);

    } catch (err) {
        window.location.href = '/loggin/loggin.html';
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

    // 3. Enable / Disable 2FA Handler
    if (setup2faBtn) {
        setup2faBtn.addEventListener('click', async () => {
            setup2faBtn.disabled = true;

            if (is2faActive) {
                if (confirm("Are you sure you want to disable 2FA?")) {
                    const res = await fetch('/api/user/2fa/disable', { method: 'POST' });
                    if (res.ok) {
                        is2faActive = false;
                        update2faUI(false);
                    }
                }
                setup2faBtn.disabled = false;
            } else {
                setup2faBtn.textContent = "Generating...";
                try {
                    const res = await fetch('/api/user/2fa/enable', { method: 'POST' });
                    if (res.ok) {
                        const result = await res.json();
                        is2faActive = true;
                        currentPlainRecoveryCodes = result.recoveryCodes;
                        update2faUI(true, result.recoveryCodes.length);

                        // Render the 8 recovery codes
                        recoveryCodeList.innerHTML = '';
                        result.recoveryCodes.forEach(code => {
                            const span = document.createElement('span');
                            span.textContent = code;
                            recoveryCodeList.appendChild(span);
                        });

                        recoveryModal.classList.remove('hidden');
                    } else {
                        alert("Failed to enable 2FA.");
                        update2faUI(false);
                    }
                } catch (e) {
                    alert("Network error enabling 2FA.");
                    update2faUI(false);
                }
                setup2faBtn.disabled = false;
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

    loadSessions();
    if (refreshSessionsBtn) refreshSessionsBtn.addEventListener('click', loadSessions);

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
        });
    }

    if (captchaReloadBtn) {
        captchaReloadBtn.addEventListener('click', loadModalCaptcha);
    }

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

            try {
                const res = await fetch('/api/user/request-reset', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({
                        currentPassword: currentPassword,
                        captchaId: currentCaptchaId,
                        captchaAnswer: captchaAnswer
                    })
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
            window.location.href = '/loggin/loggin.html';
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
                window.location.replace('/loggin/loggin.html');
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
});