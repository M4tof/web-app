document.addEventListener('DOMContentLoaded', async () => {
    const emailSpan = document.getElementById('user-email');
    const createdSpan = document.getElementById('user-created');
    const logoutBtn = document.getElementById('logoutBtn');
    const changePasswordBtn = document.getElementById('changePasswordBtn');
    const statusText = document.getElementById('dashboard-status');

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
    }

    // 1. Change Password Action
    if (changePasswordBtn) {
        changePasswordBtn.addEventListener('click', async () => {
            changePasswordBtn.disabled = true;
            statusText.textContent = "Generating reset authorization...";
            statusText.style.color = "var(--primary)";

            try {
                const res = await fetch('/api/user/request-reset', { method: 'POST' });

                if (res.ok) {
                    const redirectUrl = await res.text();
                    statusText.textContent = "Redirecting to password reset...";
                    statusText.style.color = "var(--success)";

                    // Direct forwarding to the reset page with prefilled token!
                    setTimeout(() => {
                        window.location.href = redirectUrl;
                    }, 500);
                } else {
                    const err = await res.text();
                    statusText.textContent = err || "Failed to initiate password change.";
                    statusText.style.color = "var(--error)";
                    changePasswordBtn.disabled = false;
                }
            } catch (e) {
                statusText.textContent = "Network error communicating with server.";
                statusText.style.color = "var(--error)";
                changePasswordBtn.disabled = false;
            }
        });
    }

    // 2. Sign Out Action
    if (logoutBtn) {
        logoutBtn.addEventListener('click', async () => {
            logoutBtn.disabled = true;
            statusText.textContent = "Signing out...";

            try {
                await fetch('/api/logout', { method: 'POST' });
            } catch (err) {}

            window.location.href = '/loggin/loggin.html';
        });
    }

    // Switches between Happy (: ) ) and Sad (: ( )
    function setMood(isHappy) {
        const logo = document.querySelector('.brand-logo');
        if (logo) {
            logo.src = isHappy ? '/favicon.ico' : '/sad.ico';
        }
    }
});