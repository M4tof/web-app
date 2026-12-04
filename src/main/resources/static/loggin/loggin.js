document.addEventListener('DOMContentLoaded', async () => {

    try {
        // Automatically sends the HttpOnly SESSIONID cookie
        const checkSession = await fetch('/api/me');
        if (checkSession.ok) {
            // Already authenticated! Skip login and go straight to dashboard
            window.location.replace('/dashboard/dashboard.html');
            return;
        }
    } catch (err) {
        // Network error or unauthenticated -> proceed with normal login page
    }

    const form = document.getElementById('login-form');
    const output = document.getElementById('output');
    const emailInput = document.getElementById('emailInput');
    const passwordInput = document.getElementById('passwordInput');
    const toggleBtns = document.querySelectorAll('.toggle-btn');
    const submitBtn = document.getElementById('loginBtn');

    // Email pattern check
    const emailRegex = /^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$/;

    // 1. Password Visibility Toggle (Show / Hide)
    toggleBtns.forEach(btn => {
        btn.addEventListener('click', () => {
            const target = document.getElementById(btn.dataset.target);
            const isPassword = target.type === 'password';
            target.type = isPassword ? 'text' : 'password';
            btn.textContent = isPassword ? 'Hide' : 'Show';
        });
    });

    // 2. Submit Handler
    form.addEventListener('submit', async (e) => {
        e.preventDefault();

        const email = emailInput.value.trim();
        const password = passwordInput.value;

        // Reset output style
        output.style.borderColor = 'var(--border)';
        output.style.color = 'var(--muted-color)';

        // --- Client-Side Validation (Step 5 in Diagram) ---
        if (!email) {
            showError("Email field cannot be empty.");
            return;
        }

        if (!emailRegex.test(email)) {
            showError("Please enter a valid email address (e.g. name@domain.com).");
            return;
        }

        if (!password) {
            showError("Password field cannot be empty.");
            return;
        }

        output.textContent = "Verifying credentials...";

        try {
            // --- POST /api/login (Step 6 in Diagram) ---
            const res = await fetch('/api/login', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ email, password })
            });

            const text = await res.text();

            // --- Step 7 & 8: Rate Limit Exceeded (HTTP 429) ---
            if (res.status === 429) {
                const retryAfter = res.headers.get('Retry-After') || '300';
                showError(`Too many attempts. Rate limit exceeded! Please wait ${retryAfter} seconds.`);

                // Temporarily disable submit button during cooldown
                submitBtn.disabled = true;
                submitBtn.style.opacity = '0.5';
                setTimeout(() => {
                    submitBtn.disabled = false;
                    submitBtn.style.opacity = '1';
                }, 5000); // Re-enable click after 5s so they can retry later
                return;
            }

            if (res.ok) {
                output.style.borderColor = 'var(--success)';
                output.style.color = 'var(--success)';
                output.textContent = "Login successful! Redirecting...";

                // Redirect to dashboard (Cookie is automatically sent by browser)
                setTimeout(() => {
                    window.location.href = '../dashboard/dashboard.html';
                }, 800);
            } else {
                showError(text || `Error ${res.status}: Login failed.`);
            }

        } catch (err) {
            showError("Network error: Could not reach authentication server.");
        }
    });

    function showError(message) {
        output.textContent = message;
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