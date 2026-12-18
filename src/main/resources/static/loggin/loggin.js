document.addEventListener('DOMContentLoaded', async () => {

    // 0. Auto-redirect if already logged in
    try {
        const checkSession = await fetch('/api/me');
        if (checkSession.ok) {
            window.location.replace('/index.html');
            return;
        }
    } catch (err) {}

    const stepLogin = document.getElementById('step-login');
    const step2fa = document.getElementById('step-2fa');
    const loginForm = document.getElementById('login-form');
    const form2fa = document.getElementById('form-2fa');
    const output = document.getElementById('output');
    const emailInput = document.getElementById('emailInput');
    const passwordInput = document.getElementById('passwordInput');
    const code2faInput = document.getElementById('code2faInput');
    const toggleRecoveryLink = document.getElementById('toggleRecoveryLink');
    const backToLoginLink = document.getElementById('backToLoginLink');
    const codeLabel = document.getElementById('code-label');

    let isRecoveryMode = false;
    let tempAuthToken = null;

    // Password Visibility Toggle
    document.querySelectorAll('.toggle-btn').forEach(btn => {
        btn.addEventListener('click', () => {
            const target = document.getElementById(btn.dataset.target);
            const isPassword = target.type === 'password';
            target.type = isPassword ? 'text' : 'password';
            btn.textContent = isPassword ? 'Hide' : 'Show';
        });
    });

    // 1. Submit Login (Step 1)
    loginForm.addEventListener('submit', async (e) => {
        e.preventDefault();

        const email = emailInput.value.trim();
        const password = passwordInput.value;

        output.style.borderColor = 'var(--border)';
        output.style.color = 'var(--muted-color)';

        if (!email || !password) {
            showError("Email and password are required.");
            return;
        }

        output.textContent = "Verifying credentials...";

        try {
            const res = await fetch('/api/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ email, password })
            });

            // FIXED: Read body once
            if (res.ok) {
                const data = await res.json();

                if (data.requires2fa) {
                    tempAuthToken = data.tempToken;
                    output.style.borderColor = 'var(--primary)';
                    output.style.color = 'var(--primary)';
                    output.textContent = "Two-factor authentication required.";

                    // Switch visible card
                    stepLogin.classList.add('hidden');
                    step2fa.classList.remove('hidden');
                    code2faInput.focus();
                    return;
                }

                output.style.borderColor = 'var(--success)';
                output.style.color = 'var(--success)';
                output.textContent = "Login successful! Redirecting...";
                setTimeout(() => { window.location.href = '/index.html'; }, 600);

            } else {
                const errorText = await res.text();
                showError(errorText || `Error ${res.status}: Login failed.`);
            }

        } catch (err) {
            showError("Network error: Could not reach authentication server.");
        }
    });

    // 2. Submit 2FA Code (Step 2)
    form2fa.addEventListener('submit', async (e) => {
        e.preventDefault();

        const code = code2faInput.value.trim();
        if (!code) {
            showError("Please enter your security code.");
            return;
        }

        output.textContent = "Verifying 2FA code...";
        output.style.borderColor = 'var(--border)';
        output.style.color = 'var(--muted-color)';

        try {
            const res = await fetch('/api/login/2fa', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    tempToken: tempAuthToken,
                    code: code,
                    isRecoveryCode: isRecoveryMode
                })
            });

            if (res.ok) {
                output.style.borderColor = 'var(--success)';
                output.style.color = 'var(--success)';
                output.textContent = "2FA verified! Redirecting to main...";
                output.textContent = "2FA verified! Redirecting to main...";
                setTimeout(() => { window.location.href = '/index.html'; }, 600);
            } else {
                const errText = await res.text();
                showError(errText || "Invalid 2FA code.");
            }
        } catch (err) {
            showError("Network error during 2FA verification.");
        }
    });

    // Toggle Recovery Code mode
    toggleRecoveryLink.addEventListener('click', (e) => {
        e.preventDefault();
        isRecoveryMode = !isRecoveryMode;
        if (isRecoveryMode) {
            codeLabel.textContent = "Emergency Recovery Code";
            code2faInput.placeholder = "XXXX-XXXX";
            code2faInput.removeAttribute("maxlength");
            toggleRecoveryLink.textContent = "Use 6-digit authenticator code";
        } else {
            codeLabel.textContent = "6-Digit Code";
            code2faInput.placeholder = "123456";
            code2faInput.setAttribute("maxlength", "6");
            toggleRecoveryLink.textContent = "Use recovery code";
        }
        code2faInput.value = '';
        code2faInput.focus();
    });

    // Back to password form
    backToLoginLink.addEventListener('click', (e) => {
        e.preventDefault();
        step2fa.classList.add('hidden');
        stepLogin.classList.remove('hidden');
        passwordInput.focus();
    });

    function showError(message) {
        output.textContent = message;
        output.style.borderColor = 'var(--error)';
        output.style.color = 'var(--error)';
        setMood(false);
    }

    function setMood(isHappy) {
        const logo = document.querySelector('.brand-logo');
        if (logo) logo.src = isHappy ? '/favicon.ico' : '/sad.ico';
    }
});