document.addEventListener('DOMContentLoaded', async () => {
    const emailSpan = document.getElementById('user-email');
    const createdSpan = document.getElementById('user-created');
    const logoutBtn = document.getElementById('logoutBtn');
    const changePasswordBtn = document.getElementById('changePasswordBtn');
    const sessionListContainer = document.getElementById('session-list');
    const refreshSessionsBtn = document.getElementById('refreshSessionsBtn');

    // Modal elements
    const verifyModal = document.getElementById('verify-modal');
    const verifyForm = document.getElementById('verify-form');
    const currentPasswordInput = document.getElementById('currentPasswordInput');
    const captchaImg = document.getElementById('captcha-img');
    const captchaInput = document.getElementById('captcha-input');
    const captchaReloadBtn = document.getElementById('captcha-reload-btn');
    const modalCancelBtn = document.getElementById('modal-cancel-btn');
    const modalError = document.getElementById('modal-error');
    const toggleBtns = document.querySelectorAll('.toggle-btn');

    let currentCaptchaId = null;

    // Password Visibility Toggle
    toggleBtns.forEach(btn => {
        btn.addEventListener('click', () => {
            const target = document.getElementById(btn.dataset.target);
            const isPassword = target.type === 'password';
            target.type = isPassword ? 'text' : 'password';
            btn.textContent = isPassword ? 'Hide' : 'Show';
        });
    });

    // 1. Fetch User Profile
    try {
        const res = await fetch('/api/me');
        if (!res.ok) {
            window.location.href = '/loggin/loggin.html';
            return;
        }
        const data = await res.json();
        if (emailSpan) emailSpan.textContent = data.email;
        if (createdSpan) createdSpan.textContent = new Date(data.createdAt).toLocaleString();
    } catch (err) {
        window.location.href = '/loggin/loggin.html';
        return;
    }

    // 2. Fetch Sessions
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

    // 3. Captcha Loader for Modal
    async function loadModalCaptcha() {
        captchaInput.value = '';
        captchaImg.style.opacity = '0.3';
        modalError.textContent = '';

        try {
            const res = await fetch('/api/captcha');
            const data = await res.json();
            currentCaptchaId = data.captchaId;
            captchaImg.src = data.imageBase64;
            captchaImg.style.opacity = '1';
        } catch (e) {
            modalError.textContent = "Failed to load captcha challenge.";
        }
    }

    // 4. Change Password button -> Opens Modal
    if (changePasswordBtn) {
        changePasswordBtn.addEventListener('click', () => {
            currentPasswordInput.value = '';
            modalError.textContent = '';
            verifyModal.classList.remove('hidden');
            loadModalCaptcha();
            currentPasswordInput.focus();
        });
    }

    modalCancelBtn.addEventListener('click', () => {
        verifyModal.classList.add('hidden');
    });

    if (captchaReloadBtn) {
        captchaReloadBtn.addEventListener('click', loadModalCaptcha);
    }

    // 5. Submit Verification in Modal
    verifyForm.addEventListener('submit', async (e) => {
        e.preventDefault();

        const currentPassword = currentPasswordInput.value;
        const captchaAnswer = captchaInput.value.trim();

        if (!currentPassword) {
            modalError.textContent = "Please enter your current password.";
            return;
        }

        if (!captchaAnswer) {
            modalError.textContent = "Please solve the captcha count.";
            return;
        }

        modalError.textContent = "Verifying credentials...";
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

                setTimeout(() => {
                    window.location.href = redirectUrl;
                }, 500);
            } else {
                const err = await res.text();
                modalError.style.color = "var(--error)";
                modalError.textContent = err || "Verification failed.";
                // Reload captcha on failure
                loadModalCaptcha();
            }
        } catch (err) {
            modalError.style.color = "var(--error)";
            modalError.textContent = "Network error. Try again.";
            loadModalCaptcha();
        }
    });

    // 6. Logout
    if (logoutBtn) {
        logoutBtn.addEventListener('click', async () => {
            logoutBtn.disabled = true;
            try {
                await fetch('/api/logout', { method: 'POST' });
            } catch (err) {}
            window.location.href = '/loggin/loggin.html';
        });
    }

    function escapeHtml(str) {
        return str.replace(/[&<>'"]/g, tag => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[tag] || tag));
    }

    let isTerminated = false;
    async function verifySessionAlive() {
        if (isTerminated) return;

        try {
            const res = await fetch('/api/session/status');

            if (res.status === 401) {
                isTerminated = true;
                clearInterval(heartbeatInterval);

                // Disable UI and inform user
                document.body.style.pointerEvents = 'none';
                document.body.style.opacity = '0.6';

                alert("Your session was terminated from another device (or has expired).");
                window.location.replace('/loggin/loggin.html');
            }
        } catch (err) {
            // Network dropped; do not kick immediately on transient offline glitch
        }
    }

    const heartbeatInterval = setInterval(verifySessionAlive, 4000);

    window.addEventListener('focus', verifySessionAlive);
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'visible') {
            verifySessionAlive();
        }
    });


});