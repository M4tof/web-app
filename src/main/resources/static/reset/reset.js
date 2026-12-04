document.addEventListener('DOMContentLoaded', () => {
    const form = document.getElementById('reset-form');
    const output = document.getElementById('output');
    const emailDisplay = document.getElementById('emailDisplay');
    const pwdInput = document.getElementById('passwordInput');
    const repeatInput = document.getElementById('repeatPassword');
    const toggleBtns = document.querySelectorAll('.toggle-btn');
    const actionSlot = document.getElementById('action-slot');

    // Extract query parameters
    const params = new URLSearchParams(window.location.search);
    const token = params.get('token');
    const email = params.get('email');

    if (!token || !email) {
        showError("Invalid or missing reset token parameters.");
        form.style.display = 'none';
        return;
    }

    emailDisplay.value = email;

    // Password criteria elements
    const rules = {
        len: document.getElementById('rule-len'),
        upper: document.getElementById('rule-upper'),
        lower: document.getElementById('rule-lower'),
        num: document.getElementById('rule-num'),
        special: document.getElementById('rule-special')
    };

    // 1. Password Visibility Toggle
    toggleBtns.forEach(btn => {
        btn.addEventListener('click', () => {
            const target = document.getElementById(btn.dataset.target);
            const isPassword = target.type === 'password';
            target.type = isPassword ? 'text' : 'password';
            btn.textContent = isPassword ? 'Hide' : 'Show';
        });
    });

    // 2. Real-Time Password Validation
    function validatePassword(val) {
        const checks = {
            len: val.length >= 8 && val.length <= 64,
            upper: /[A-Z]/.test(val),
            lower: /[a-z]/.test(val),
            num: /[0-9]/.test(val),
            special: /[@$!%*?&#^()_+\-=\[\]{}|;:,.<>]/.test(val)
        };

        for (const [key, passed] of Object.entries(checks)) {
            rules[key].classList.toggle('valid', passed);
        }

        return Object.values(checks).every(Boolean);
    }

    pwdInput.addEventListener('input', () => validatePassword(pwdInput.value));

    // 3. Form Submission
    form.addEventListener('submit', async (e) => {
        e.preventDefault();

        const newPassword = pwdInput.value;
        const repeatPassword = repeatInput.value;

        if (!validatePassword(newPassword)) {
            showError("Password does not meet all security requirements.");
            return;
        }

        if (newPassword !== repeatPassword) {
            showError("Passwords do not match.");
            return;
        }

        output.textContent = "Updating password...";
        output.style.borderColor = 'var(--border)';
        output.style.color = 'var(--muted-color)';

        try {
            const res = await fetch('/api/password-reset/complete', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    token: token,
                    email: email,
                    newPassword: newPassword
                })
            });

            const text = await res.text();

            if (res.status === 200) {
                // Success!
                output.style.borderColor = 'var(--success)';
                output.style.color = 'var(--success)';
                output.textContent = text;
                form.style.display = 'none';

                actionSlot.innerHTML = `
                    <a href="/loggin/loggin.html" class="btn-primary" style="display: inline-block; padding: 0.65rem 1.5rem; text-decoration: none; border-radius: 6px; font-weight: 600;">
                        Proceed to Sign In
                    </a>`;
            } else if (res.status === 410) {
                // Expired
                showError("Your reset link has expired (15-minute limit exceeded).");
                actionSlot.innerHTML = `
                    <a href="/reset/forgot.html" style="color: var(--primary); text-decoration: none; font-size: 0.9rem;">
                        Request a new reset link
                    </a>`;
            } else {
                showError(text || "Failed to update password.");
            }

        } catch (err) {
            showError("Network error: Could not contact server.");
        }
    });

    function showError(msg) {
        output.textContent = msg;
        output.style.borderColor = 'var(--error)';
        output.style.color = 'var(--error)';
        setMood(false);
        const logo = document.querySelector('.brand-logo');
        if (logo) {
            logo.src = '/sad.ico';
            logo.classList.add('sad-shake');
            setTimeout(() => logo.classList.remove('sad-shake'), 400);
        }
    }

    // Switches between Happy (: ) ) and Sad (: ( )
    function setMood(isHappy) {
        const logo = document.querySelector('.brand-logo');
        if (logo) {
            logo.src = isHappy ? '/favicon.ico' : '/sad.ico';
        }
    }
});